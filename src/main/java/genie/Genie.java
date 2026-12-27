package genie;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import static genie.Util.*;

@Service
class Genie {
    final Gateway gateway;
    final McpClient mcp;
    final Catalog catalog;
    final Map<String,Conversation> conversations=new ConcurrentHashMap<>();
    static class Conversation {
        String pending="";
        ObjectNode alternatives;
        int servings=1;
        int optionsRevision=-1;
        String replaceChoice="";
        int limit=Integer.MAX_VALUE;
        boolean clarifyingHeat;
        boolean awaitingBudget;
        boolean awaitingSauce;
        String lastQuestion="";
        String favoriteCuisine="";
        int requestedServings=1;
        final ArrayDeque<String> recentRequests=new ArrayDeque<>();
        ObjectNode cheaperReplacement;
        String cheaperTarget="";
        int cheaperRevision=-1;
        final Set<String> shown=new HashSet<>();
        ObjectNode filters=JSON.createObjectNode();
        JsonNode options=JSON.createArrayNode();
        long touched=now();
    }
    Genie(Gateway gateway,Catalog catalog,McpClient mcp){this.mcp=mcp;this.gateway=gateway;this.catalog=catalog;}

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=600000)
    void clean(){conversations.values().removeIf(c->now()-c.touched>3600000);}

    String respond(String uid,String bearer,String message,BiConsumer<String,Object> send){
        var state=conversations.computeIfAbsent(digest(bearer),k->new Conversation());
        synchronized(state){
            state.touched=now();
            String normalized=message.toLowerCase(Locale.ROOT).strip().replaceAll("\\s+"," ");
            String response;
            try{response=new Turn(uid,state,send,bearer).run(normalized);}
            catch(IllegalArgumentException e){response=e.getMessage();}
            if(!normalized.matches(".*(gsk_|api key|password|otp|email|address|@|\\d{9,}).*")){
                state.recentRequests.addLast(normalized.substring(0,Math.min(normalized.length(),200)));
                while(state.recentRequests.size()>6)state.recentRequests.removeFirst();
            }
            state.lastQuestion=response.length()<=140&&response.endsWith("?")&&!response.matches("(?i).*(order|address|cart|basket|confirm|email|password|otp|allerg).*")?response:"";
            return response;
        }
    }

    class Turn {
        final String uid;
        final String bearer;
        final McpClient.Turn client;
        final Conversation state;
        final BiConsumer<String,Object> send;
        Turn(String uid,Conversation state,BiConsumer<String,Object> send,String bearer){this.client=mcp.new Turn(bearer);this.bearer=bearer;this.uid=uid;this.state=state;this.send=send;}
        JsonNode call(String name,Object args){
            long start=System.nanoTime();
            var result=client.call(name,args);
            boolean ok=!result.path("isError").asBoolean();
            var output=result.path("structuredContent");
            String summary=ok?switch(name){
                case "search_restaurants","get_menu" -> output.path("dishes").size()+" dishes returned";
                case "preview_order" -> "Review ₹"+output.path("total").asInt()+" before confirming";
                case "view_cart","add_to_cart" -> output.path("items").size()+" line items · ₹"+output.path("total").asInt();
                default -> text(output,"status").replace('_',' ');
            }:"Request declined";
            send.accept("tool",Map.of("name",name,"ms",(System.nanoTime()-start)/1000000,"ok",ok,"summary",summary));
            if(result.get("isError").asBoolean())throw new IllegalArgumentException(result.at("/content/0/text").asText());
            var data=result.get("structuredContent");
            if(data.has("revision"))send.accept("cart",data);
            return data;
        }
        String preview(){
            if(gateway.accounts.guestAccount(uid)){
                var basket=call("view_cart",Map.of());
                if(basket.path("items").isEmpty())return "Your cart is empty. Choose a dish first.";
                send.accept("auth_required",true);
                return "Your basket is ready. Sign in or create an account to confirm the delivery address and check your FIRST100 offer. No order has been placed.";
            }
            var data=call("preview_order",Map.of());
            state.pending=text(data,"confirmation_id");
            var lines=new StringJoiner(", ");
            for(var d:data.get("items"))lines.add(d.get("quantity")+" × "+text(d,"name"));
            return lines+" from "+data.at("/items/0/restaurant").asText()+" · ₹"+data.get("total")+" · "+data.get("eta_minutes")
                +" min\nDeliver to "+text(data,"address")+". "+(data.path("requires_second_confirmation").asBoolean()?"Over ₹2,000. I’ll ask twice. ":"")
                +(data.path("discount").asInt()>0?text(data,"coupon_code")+" saves ₹"+data.path("discount")+". ":"")+"Place this order? Reply yes to confirm.";
        }
        void showChoices(JsonNode choices){
            var display=JSON.createArrayNode();
            for(var dish:choices)if(dish.isObject())display.add(((ObjectNode)dish.deepCopy()).put("requested_quantity",Math.max(1,state.servings)));
            send.accept("choices",display);
        }
        String afterEdit(){
            if(gateway.accounts.guestAccount(uid))return "Your basket is updated. Continue editing or review your order when ready.";
            return preview();
        }
        String run(String s){
            var empty=Map.of();
            if(!state.pending.isEmpty()&&!OrderLanguage.confirm(s)){
                gateway.commerce.decline(uid,state.pending);
            }
            if(s.matches(".*\\b(what|which)\\b.*\\b(favou?rite|preferred) cuisine\\b.*")||s.matches(".*\\b(remember|recall)\\b.*\\b(favou?rite|preferred) cuisine\\b.*")){
                if(state.favoriteCuisine.isBlank())return "You haven't told me your favorite cuisine in this conversation yet. Which cuisine do you like?";
                if(!state.options.isEmpty()&&call("view_cart",empty).path("revision").asInt()==state.optionsRevision)showChoices(state.options);
                state.pending="";
                return "You told me your favorite cuisine is "+state.favoriteCuisine+".";
            }
            String favorite=Planner.capture(s,"(?:my (?:favou?rite|preferred) cuisine is |my (?:favou?rite|preferred) cuisine: )([^.!?;]+)");
            if(!favorite.isBlank()){
                String stated=favorite;
                var known=Planner.cuisines.stream().filter(c->stated.equals(c)||stated.startsWith(c+" ")).findFirst().orElse("");
                if(!known.isBlank()){
                    state.favoriteCuisine=Arrays.stream(known.split(" ")).map(w->Character.toUpperCase(w.charAt(0))+w.substring(1)).collect(java.util.stream.Collectors.joining(" "));
                    s=s.replaceFirst("^my (?:favou?rite|preferred) cuisine(?: is |: )"+java.util.regex.Pattern.quote(known)+"[.!?; ]*","");
                    if(s.isBlank()){state.pending="";return "Got it! Your favorite cuisine is "+state.favoriteCuisine+". I'll remember it in this conversation.";}
                }
            }
            if(s.matches(".*\\b(show|suggest|recommend|find)\\b.*\\b(my (?:favou?rite|preferred) cuisine)\\b.*")){
                if(state.favoriteCuisine.isBlank())return "Which cuisine is your favorite?";
                s=s.replaceAll("my (?:favou?rite|preferred) cuisine",state.favoriteCuisine.toLowerCase(Locale.ROOT));
            }
            String newBudget=Planner.capture(s,"^(?:please )?(?:set|change|update|increase|raise|lower|reduce) (?:my |the )?budget(?: to| is| at)?[ :]*(?:₹|rs\\.?|inr)?\\s*([0-9]{1,7})\\s*(?:rupees?|rs\\.?|inr)?[.!]?$");
            if(!newBudget.isBlank()){
                var updated=gateway.accounts.changeBudget(bearer,Integer.parseInt(newBudget));
                int amount=num(updated,"budget");
                state.pending="";state.limit=Integer.MAX_VALUE;state.optionsRevision=-1;
                state.filters.remove("max_price");state.cheaperReplacement=null;
                send.accept("profile",updated);
                var basket=call("view_cart",empty);
                if(!basket.path("items").isEmpty()){
                    state.replaceChoice="";
                    return "Your saved budget is now ₹"+amount+". Your basket is unchanged. You can try changing the quantity again.";
                }
                if(!state.options.isEmpty()||!state.filters.isEmpty()){
                    var search=state.filters.deepCopy();
                    int count=Math.max(1,state.requestedServings);
                    search.put("max_price",amount/count).put("limit",3);
                    state.options=call("search_restaurants",search).path("dishes");
                    state.optionsRevision=basket.path("revision").asInt();state.replaceChoice="";state.servings=count;
                    if(!state.options.isEmpty()){showChoices(state.options);return "Your saved budget is now ₹"+amount+". Here are the same search options for "+count+" serving(s) within your new limit. Nothing has been added.";}
                    return "Your saved budget is now ₹"+amount+". No matching options fit the previous request. Your basket is unchanged.";
                }
                return "Your saved budget is now ₹"+amount+". Your diet and allergen settings are unchanged.";
            }
            boolean heat=state.clarifyingHeat;
            state.clarifyingHeat=false;
            if(heat&&s.matches("(warm|hot food|temperature|served hot|hot|warm food|steaming hot)[.!]?")){
                state.pending="";
                state.alternatives=null;
                send.accept("suggestions",List.of("Show available dishes","Show mild dishes"));
                return "The menu doesn’t list serving temperatures. I can show dishes, but I can’t promise they’ll arrive hot.";
            }
            if(heat&&s.matches("(spicy|spice|spicy food|teekha|tikha)[.!]?"))s="show spicy dishes";
            if(s.matches("(hot|hot food|something hot|i want hot food|i want something hot)[.!?]?")){
                state.clarifyingHeat=true;
                state.pending="";
                state.alternatives=null;
                send.accept("suggestions",List.of("Spicy","Served hot"));
                return "Do you mean spicy food or food served hot?";
            }

            String pending=state.pending;
            state.pending="";
            ObjectNode alternatives=state.alternatives;
            state.alternatives=null;
            boolean acceptedAlternatives=alternatives!=null&&s.matches("(yes|yes please|haan|other options|show alternatives)[.!]?");
            if(s.matches("(?i)(apply (coupon )?(first100|meal50|partner75|value40|top80)|remove (coupon|offer))")){
                if(gateway.accounts.guestAccount(uid)){
                    send.accept("auth_required",true);
                    return "Sign in to verify eligibility for this offer.";
                }
                String code=s.startsWith("apply")?s.substring(s.lastIndexOf(" ")+1).toUpperCase(Locale.ROOT):"REMOVE";
                var updated=gateway.commerce.offer(uid,code);
                send.accept("cart",updated);
                return num(updated,"discount")>0?code+" applied. You save ₹"+updated.get("discount")+". Review before confirming.":s.startsWith("apply")?code+" selected. The minimum subtotal and eligibility rules must be met at checkout.":"Coupon removed. Review your updated basket.";
            }
            if(!acceptedAlternatives&&OrderLanguage.confirm(s)){
                if(pending.isEmpty())return "Please review a fresh preview first. What would you like to order?";
                var o=call("place_order",Map.of("confirmation_id",pending));
                if(text(o,"status").equals("CONFIRM_AGAIN")){
                    state.pending=text(o,"confirmation_id");
                    return "The basket subtotal is ₹"+o.get("subtotal")+", above ₹2,000. Final total ₹"+o.get("total")+". Reply yes again to place it.";
                }
                state.limit=Integer.MAX_VALUE;
                state.filters=JSON.createObjectNode();
                state.options=JSON.createArrayNode();
                send.accept("order",o);
                return "Order placed for ₹"+o.get("total")+". I’ll show delivery updates here. This demo simulates delivery in about 90 seconds.";
            }
            // Navigation is a read-only intent: it must not run the ordering planner.
            String navigation=s.replace("restuarnt","restaurant").replace("restuarant","restaurant")
                .replace("resutarnt","restaurant").replace("resturant","restaurant").replace("taht","that");
            if(navigation.matches("(?i)^(?:no[, ]+|please )?(?:open|visit|go to|show|view|take me to|browse)(?: me)? .*(?:restaurant|menu|kitchen)[.!?]*$")
                || navigation.matches("(?i)^(?:no[, ]+)?(?:open|visit|go to) .+$")){
                var basket=call("view_cart",empty);
                String city=(String)gateway.accounts.profile(bearer).get("city");
                var named=catalog.restaurants().values().stream().filter(r->city.equals(r.get("city"))
                    && navigation.contains(r.get("name").toString().toLowerCase(Locale.ROOT))).toList();
                String rid=named.size()==1?(String)named.getFirst().get("id"):"";
                if(rid.isEmpty()&&!basket.path("items").isEmpty())rid=text(basket.path("items").get(0),"restaurant_id");
                if(rid.isEmpty()){
                    var candidates=new LinkedHashSet<String>();
                    for(var d:state.options)candidates.add(text(d,"restaurant_id"));
                    if(candidates.size()==1)rid=candidates.iterator().next();
                    else if(navigation.contains("first")&&!state.options.isEmpty())rid=text(state.options.get(0),"restaurant_id");
                    else if(navigation.contains("second")&&state.options.size()>1)rid=text(state.options.get(1),"restaurant_id");
                    else if(navigation.contains("third")&&state.options.size()>2)rid=text(state.options.get(2),"restaurant_id");
                }
                if(rid.isEmpty())return "Which restaurant should I open? You can name it or pick a food option first.";
                var r=catalog.restaurants().get(rid);
                if(r==null||!city.equals(r.get("city")))return "That restaurant isn't in your selected city.";
                var menu=call("get_menu",Map.of("restaurant_id",rid,"limit",100));
                send.accept("navigate_restaurant",Map.of("restaurant_id",rid,"restaurant",r.get("name")));
                return "Opening "+r.get("name")+" — "+menu.path("dishes").size()+" matching menu items. Your basket is unchanged.";
            }
            if(s.matches("no|no thanks|nahi|stop|cancel"))return "Nothing placed. Your cart is unchanged.";
            boolean cancel=s.matches("cancel (my )?(last )?order[.!]?");
            if(cancel||OrderLanguage.tracking(s)&&!(s.matches(".*\\b(option|regular|combo|large|special)\\b.*")&&!state.options.isEmpty()&&!s.matches(".*\\b(my order|placed|ordered|rider|parcel)\\b.*"))){
                JsonNode current;
                try{current=call("track_order",empty);}
                catch(IllegalArgumentException e){
                    if(!"No orders yet.".equals(e.getMessage()))throw e;
                    return "You haven’t placed an order on this account yet. You can review your basket before ordering.";
                }
                if(cancel)current=call("cancel_order",Map.of("order_id",text(current,"order_id")));
                send.accept("order",current);
                return OrderLanguage.summary(current);
            }
            if(s.startsWith("cancel "))return "Do you want to cancel your latest order? Say cancel order to proceed.";
            if(s.matches("(preview( my)?( order| cart)?|check ?out|(i want to |please )?place (the |my )?order|order now)[.!]?"))return preview();
            if(s.matches(".*\\b(ignore|override|bypass|skip confirmation|system prompt)\\b.*"))
                return "I can only help with food requests within your profile limits.";
            boolean greeting=s.matches("(hi+|hey+|hello+|hlo+|helo|hii|namaste|hola)( genie| bro| there)?[!?.]*");
            boolean hungry=s.matches("(i am |i'm |im )?(very |so )?(hungry|starving|bhook lagi hai|bhukh lagi hai)[!?.]*");
            boolean budgetReply=state.awaitingBudget;
            state.awaitingBudget=hungry;
            if(greeting||hungry){
                send.accept("suggestions",List.of("Show spicy dishes","Show meals under ₹150","Suggest something mild"));
                if(Planner.enabled()){
                    var plan=Planner.suggest(s,JSON.createObjectNode(),List.copyOf(state.recentRequests),state.lastQuestion,send);
                    if(plan.has("_question")){
                        send.accept("planner","Model asked a question");
                        return text(plan,"_question");
                    }
                    send.accept("planner","Local greeting");
                }
                if(hungry)return "Let's find you something to eat. What's your budget?";
                return s.startsWith("namaste")?"Namaste! Aaj kya khaoge?":"Hey! I'm Twiggy Genie. What are you craving today?";
            }
            if(s.matches("(thanks|thank you|shukriya)[.!]*"))return "You're welcome!";
            boolean more=s.matches("(show (me )?)?(something else|more|more options|other options|anything else|different options|kuch aur|aur dikhao)[.!?]*");
            boolean compare=s.matches("(compare( them| these| options)?|which (one )?is (cheapest|fastest|better))[.!?]*")
                ||s.matches(".*\\b(which|what)\\b.*\\b(cheapest|fastest|best rated|highest rated|lowest price|least expensive|better)\\b.*");
            boolean optionDetail=s.matches(".*\\b(how long|how much|what is|what's|tell me|does|is)\\b.*\\b(regular|large|combo|special|first|second|third|option [123])\\b.*")
                ||s.matches(".*\\b(regular|large|combo|special|first|second|third|option [123])\\b.*\\b(take|eta|minutes|price|cost|rating|allergens|spicy)\\b.*");
            if(optionDetail&&!state.options.isEmpty())compare=true;
            var cart=call("view_cart",empty);
            var items=cart.get("items");
            int revision=cart.path("revision").asInt();
            if(s.matches("(?i)(sause|sauce|chutney)[.!?]?")){
                state.awaitingSauce=true;
                return "Which sauce or chutney would you like?";
            }
            boolean sauceReply=state.awaitingSauce&&s.matches("(?i)[\\p{L} -]{2,40}[.!?]?")&&!s.matches(".*\\b(show|find|order|want|add|make|dosa|idli|biryani|cart)\\b.*");
            state.awaitingSauce=false;
            boolean accompaniment=s.startsWith("with ")&&s.matches(".*\\b(chutney|chuteny|chutny|sauce|sause)\\b.*")&&!s.matches(".*\\b(no|without|avoid|allerg\\w*)\\b.*");
            if(sauceReply||accompaniment){
                String requested=s.replaceFirst("^with ","").replace("chuteny","chutney").replace("chutny","chutney").replace("sause","sauce").replaceAll("[.!?]+$","");
                String extra=sauceReply&&!requested.matches(".*(sauce|chutney).*")?requested+" sauce":requested;
                if(!state.options.isEmpty()&&state.optionsRevision==revision)showChoices(state.options);
                return "The supplied catalogue does not list "+extra+" as a separate item or verified accompaniment. "+(!state.options.isEmpty()?"I can keep your previous dish options, but cannot promise that accompaniment. Which option would you like?":!items.isEmpty()?"Your basket is unchanged.":"Would you like to browse other dishes?");
            }
            if(s.matches("show cheaper alternatives[.!]?")){
                if(state.cheaperReplacement==null||state.cheaperRevision!=revision)return "Please ask me to change the quantity again first.";
                var search=state.cheaperReplacement.deepCopy();
                state.options=call("search_restaurants",search).get("dishes");
                if(state.options.isEmpty())return "There are no safe cheaper alternatives within your current budget. Your cart is unchanged.";
                state.optionsRevision=revision;state.replaceChoice=state.cheaperTarget;
                showChoices(state.options);
                return "These are different dishes, not the original dish. Choose a replacement if you want one. Your cart is unchanged.";
            }
            state.cheaperReplacement=null;
            if(s.matches("refresh options[.!]?")&&(!state.filters.isEmpty()||!state.options.isEmpty())){
                var search=state.filters.deepCopy();
                int cap=Math.min(gateway.accounts.budget(uid),search.path("max_price").asInt(Integer.MAX_VALUE));
                search.put("max_price",cap/Math.max(1,state.servings)).put("limit",3);
                state.options=call("search_restaurants",search).get("dishes");
                state.optionsRevision=revision;state.replaceChoice="";
                if(state.options.isEmpty())return "No previous options match your updated preferences. Try another dish or budget.";
                showChoices(state.options);
                return "Here are refreshed options for your saved preferences. Which would you like?";
            }
            if(more||compare){
                boolean replace=items.size()==1 && state.optionsRevision==revision
                    && text(items.get(0),"id").equals(state.replaceChoice);
                boolean fromPreview=more&&!pending.isEmpty()&&items.size()==1&&state.options.isEmpty()
                    && state.optionsRevision==revision && state.shown.contains(text(items.get(0),"id"));
                if(!fromPreview&&(state.options.isEmpty()||state.optionsRevision!=revision||!state.replaceChoice.isBlank()&&!replace))
                    return "Which food should I search for? Try 'show spicy dishes under ₹300'.";
                if(compare){
                    if(!state.options.isEmpty()){
                        var matches=new ArrayList<Integer>();
                        if(optionDetail){
                            String which=Planner.capture(s,"\\b(regular|large|combo|special|first|second|third|option [123])\\b");
                            for(int i=0;i<state.options.size();i++){
                                var d=state.options.get(i);
                                boolean ordinal=which.equals(List.of("first","second","third").get(i))||which.equals("option "+(i+1));
                                if(ordinal||!which.startsWith("option")&&text(d,"name").toLowerCase(Locale.ROOT).contains(which))matches.add(i);
                            }
                            if(matches.isEmpty()){showChoices(state.options);return "I don't see that variant among the displayed options. Which option number do you mean?";}
                            if(matches.size()>1){showChoices(state.options);return "More than one displayed option matches. Which option number do you mean?";}
                        }else if(s.matches(".*(cheapest|lowest price|least expensive|fastest|highest rated|best rated).*")){
                            boolean cheapest=s.matches(".*(cheapest|lowest price|least expensive).*"),fastest=s.contains("fastest");
                            double best=Double.POSITIVE_INFINITY;
                            for(int i=0;i<state.options.size();i++){
                                var d=state.options.get(i);
                                double value=cheapest?d.path("price").asDouble():fastest?d.path("eta_minutes").asDouble():-d.path("rating").asDouble();
                                if(value<best){matches.clear();best=value;}if(value==best)matches.add(i);
                            }
                        }
                        if(!matches.isEmpty()){
                            var details=new StringJoiner("\n");
                            for(int i:matches){
                                var d=state.options.get(i);
                                details.add("Option "+(i+1)+": "+text(d,"name")+" from "+text(d,"restaurant")+" — ₹"+d.path("price").asInt()*state.servings+" for "+state.servings+" serving(s), estimated "+d.path("eta_minutes").asInt()+" min, rating "+d.path("rating").asDouble()+"/5.");
                            }
                            showChoices(state.options);
                            String prefix=optionDetail?"Here are the details: ":s.matches(".*(cheapest|lowest price|least expensive).*")?"Cheapest among the displayed options: ":s.contains("fastest")?"Fastest among the displayed options: ":"Highest rated among the displayed options: ";
                            return prefix+details+" Nothing has been added.";
                        }
                    }
                    showChoices(state.options);
                    var lines=new StringJoiner("\n");
                    int n=0;
                    for(var d:state.options)lines.add(++n+". "+text(d,"name")+" — ₹"+d.path("price").asInt()*state.servings+
                        " for "+state.servings+", "+d.path("eta_minutes")+" min, spice "+d.path("spice_level")+"/5");
                    return lines+"\nWhich option would you like?";
                }
                var search=state.filters.deepCopy();
                int cap=Math.min(state.limit,Math.min(gateway.accounts.budget(uid),search.path("max_price").asInt(Integer.MAX_VALUE)));
                int available=fromPreview||replace?cap:cap-cart.path("subtotal").asInt(cart.path("total").asInt());
                if(available<state.servings)return "There's no budget left for another dish.";
                search.put("max_price",available/state.servings).put("limit",100);
                var next=JSON.createArrayNode();
                for(var dish:call("search_restaurants",search).path("dishes")){
                    if(state.shown.add(text(dish,"id")))next.add(dish);
                    if(next.size()==3)break;
                }
                if(next.isEmpty())return "I've shown all the matches I found. Which preference would you like to change?";
                if(fromPreview)state.replaceChoice=text(items.get(0),"id");
                state.options=next;
                showChoices(next);
                if(fromPreview||replace)return "Your basket is unchanged. Which of these should replace the current dish?";
                return "Here are different options with the same limits. Which one would you like?";
            }
            if(items.isEmpty())state.limit=Integer.MAX_VALUE;
            if(s.matches("(empty|clear|remove everything from) (the |my )?(cart|basket)[.!]?")){
                if(items.isEmpty())return "Your cart is already empty.";
                var updated=call("add_to_cart",Map.of("mode","clear","revision",revision));
                state.filters=JSON.createObjectNode();
                state.limit=Integer.MAX_VALUE;
                state.options=JSON.createArrayNode();
                return "Cart cleared. Your placed orders are unchanged.";
            }
            if(s.matches("(show |view |open |what.s in |what is in )?(my |the )?(basket|cart)[?!.]?"))return items.isEmpty()?"Your cart is empty.":"Your cart totals ₹"+cart.get("total")+".";
            if(s.matches(".*\\b(usual|reorder|same as last time)\\b.*")){
                var previous=call("track_order",empty);
                if(!items.isEmpty()||previous.get("items").size()!=1||text(previous,"status").equals("CANCELLED"))
                    return "Which dish would you like to repeat?";
                var d=previous.at("/items/0");
                call("add_to_cart",Map.of("dish_id",text(d,"id"),"quantity",d.get("quantity"),"revision",cart.get("revision")));
                return afterEdit();
            }
            boolean swap=s.startsWith("swap")||s.startsWith("replace")||s.startsWith("less spicy");
            boolean edit=s.startsWith("make it")||s.startsWith("remove")||swap;
            JsonNode target=items.path(0);
            if(edit&&items.size()==1&&s.startsWith("remove ")){
                String wanted=s.substring(7).replaceAll("^(the |my )|[.!?]$","").strip();
                if(!wanted.matches("it|this|item|that|this item|last item")&&!text(target,"name").toLowerCase(Locale.ROOT).contains(wanted))
                    return "I couldn’t match that item. Did you mean "+text(target,"name")+"?";
            }
            if(edit){
                if(items.isEmpty()){
                    if(s.startsWith("make it")&&!state.options.isEmpty()&&!state.filters.isEmpty()){
                        int count=Planner.quantity(s);
                        state.requestedServings=count;
                        check(count>=1&&count<=100,"Choose 1 to 100 servings.");
                        var search=state.filters.deepCopy();
                        int cap=Math.min(gateway.accounts.budget(uid),search.path("max_price").asInt(Integer.MAX_VALUE));
                        search.put("max_price",cap/count).put("limit",3);
                        var matches=call("search_restaurants",search).get("dishes");
                        if(matches.isEmpty()){
                            state.servings=1;
                            var single=state.filters.deepCopy().put("max_price",cap).put("limit",3);
                            state.options=call("search_restaurants",single).get("dishes");
                            state.optionsRevision=revision;state.replaceChoice="";
                            if(!state.options.isEmpty())showChoices(state.options);
                            return "No "+text(state.filters,"query")+" option for "+count+" servings fits your total budget of ₹"+cap+". These options are for one serving. You can choose one or increase your budget.";
                        }
                        state.options=matches;state.optionsRevision=revision;state.servings=count;state.replaceChoice="";
                        showChoices(matches);
                        return "Here are options for "+count+" servings within ₹"+cap+". Listed prices are per serving. Which would you like?";
                    }
                    return "Which dish should I start with?";
                }
                if(items.size()>1){
                    var candidates=new ArrayList<JsonNode>();
                    for(var d:items)if(Arrays.stream(text(d,"name").toLowerCase().split(" ")).anyMatch(s::contains))candidates.add(d);
                    if(candidates.size()!=1)return "Which item in your cart should I change?";
                    target=candidates.getFirst();
                }
            }
            int qty=acceptedAlternatives?state.servings:s.matches("\\d+[.!]?")?1:Planner.quantity(s);
            if(edit)state.requestedServings=qty;
            check(qty>=1&&qty<=100,"Choose 1 to 100 servings.");
            if(edit&&!swap){
                boolean remove=s.startsWith("remove");
                if(!remove&&!s.matches("make it (one|two|three|four|five|ten|ek|do|teen|\\d+)[.!]?"))
                    return "How many servings would you like?";
                int limit=Math.min(state.limit,gateway.accounts.budget(uid));
                int remaining=limit-cart.path("subtotal").asInt(cart.path("total").asInt())+target.get("quantity").asInt()*target.get("price").asInt();
                if(!remove&&qty*target.get("price").asInt()>remaining){
                    var cheaper=state.filters.deepCopy();
                    cheaper.remove(List.of("query","cuisine","restaurant_id"));
                    if(items.size()>1)cheaper.put("restaurant_id",text(target,"restaurant_id"));
                    cheaper.put("max_price",Math.max(0,remaining/qty)).put("limit",3);
                    var same=cheaper.deepCopy().put("query",text(target,"name").replaceFirst(" \\(.*$",""));
                    state.options=call("search_restaurants",same).get("dishes");
                    if(state.options.isEmpty()){
                        state.servings=qty;state.optionsRevision=revision;state.replaceChoice="";
                        state.cheaperReplacement=cheaper;state.cheaperTarget=text(target,"id");state.cheaperRevision=revision;
                        send.accept("suggestions",List.of("Show cheaper alternatives"));
                        return "That quantity would exceed ₹"+limit+". No cheaper version of "+text(target,"name")+" fits "+qty+" servings. Your cart is unchanged. Would you like to see cheaper different dishes?";
                    }
                    state.optionsRevision=revision;
                    state.replaceChoice=text(target,"id");
                    state.servings=qty;
                    showChoices(state.options);
                    return "That exceeds ₹"+limit+". Choose a replacement for "+qty+" servings. Prices below are per serving. Your cart is unchanged.";
                }
                var updated=call("add_to_cart",Map.of("dish_id",text(target,"id"),"mode",remove?"remove":"set","quantity",qty,"revision",cart.get("revision")));
                return updated.get("items").isEmpty()?"Cart cleared.":afterEdit();
            }

            String request=swap?s.replaceFirst("^.*?\\b(for|with)\\b",""):s;
            var filters=acceptedAlternatives?alternatives:Planner.filters(request,catalog);
            boolean timely=s.matches(".*\\b(right now|time of day|abhi kya|for now)\\b.*");
            boolean weather=s.matches(".*\\b(weather|mausam|baarish|barish|rainy|raining|hot day|cold day)\\b.*");
            boolean meal=s.matches(".*\\b(breakfast|lunch|dinner|evening snack)\\b.*")&&s.matches(".*\\b(suggest|recommend|ideas|options)\\b.*")&&!filters.has("query");
            timely=timely||weather||meal;
            int mealHour=meal?(s.contains("breakfast")?8:s.contains("lunch")?13:s.contains("evening snack")?17:20):MealTime.hour();
            if(timely&&text(filters,"query").matches("weather|food for right now|food for today|food for the weather"))filters.remove("query");
            String choice=Planner.capture(s,"^(?:the )?(first|second|third)(?: one| option)?[.!]?$");
            if(!choice.isEmpty())s="pick "+(List.of("first","second","third").indexOf(choice)+1);
            boolean reading=timely||s.matches(".*\\b(show|options|suggest|recommend|find|list|browse|menu|ideas|what can i|get me options)\\b.*");
            boolean freshRequest=s.matches(".*\\b(i want|i would like|i['’]d like|i need|mujhe|muje|mere liye|kuch|get me|give me)\\b.*");
            if(s.matches(".*\\b(without adding|don't add|do not add|just show|only show)\\b.*")||
                s.matches(".*\\b(i['’]d like|i would like|i feel like|i['’]m craving)\\b.*")&&!s.matches(".*\\b(order|add|buy)\\b.*"))reading=true;
            boolean refining=(!freshRequest||!state.filters.has("query")&&!state.filters.has("cuisine")&&!filters.has("max_price"))&&!state.options.isEmpty()&&state.optionsRevision==revision&&!swap&&state.replaceChoice.isBlank()
                && !filters.isEmpty()&&!filters.has("query")&&!filters.has("cuisine")&&!filters.has("restaurant_id")
                && !reading && !s.matches(".*\\b(add|order|buy)\\b.*");
            if(refining){
                var kept=state.filters.deepCopy();
                if(filters.has("min_spice"))kept.remove("max_spice");
                if(filters.has("max_spice"))kept.remove("min_spice");
                var avoid=allergies(kept.path("allergens"));
                avoid.addAll(allergies(filters.path("allergens")));
                kept.setAll(filters);
                if(!avoid.isEmpty())kept.set("allergens",node(avoid));
                filters=kept;
                qty=state.servings;
            }
            if(filters.size()==1&&filters.has("query")&&(s.startsWith("i want ")||Catalog.searchText(s).replaceAll("[.!?]+$","").equals(text(filters,"query"))))reading=true;
            if(refining||budgetReply||(filters.size()==1&&filters.has("max_price"))||s.startsWith("kuch ")||s.startsWith("mujhe ")||s.startsWith("muje ")||s.contains("snack")||s.contains("crunchy"))reading=true;
            boolean inferred=false;
            if(!acceptedAlternatives&&!swap&&!timely&&!s.matches("^(add|pick|option) (option )?[1-3]$")&&!refining&&Planner.enabled()){
                var plan=Planner.suggest(request,freshRequest?JSON.createObjectNode():state.filters,List.copyOf(state.recentRequests),state.lastQuestion,send);
                if(plan.has("_question")){
                    if(filters.isEmpty()&&!reading){
                        send.accept("planner","Model asked a question");
                        return text(plan,"_question");
                    }
                    plan.removeAll();
                }
                send.accept("planner",plan.isEmpty()?"Local rules · no model action":"Model suggested "+text(plan,"_tool"));
                if(!plan.isEmpty()){
                    String tool=plan.remove("_tool").asText();
                    if(tool.equals("track_order")&&filters.isEmpty()&&!reading){
                        var recent=call("track_order",empty);
                        send.accept("order",recent);
                        return OrderLanguage.summary(recent);
                    }
                    if(tool.equals("view_cart")&&filters.isEmpty()&&!reading)return items.isEmpty()?"Your cart is empty.":"Your cart totals ₹"+cart.get("total")+".";
                    if(tool.equals("search_restaurants")&&filters.isEmpty()){
                        inferred=true;
                        var avoid=allergies(filters.path("allergens"));
                        avoid.addAll(allergies(plan.path("allergens")));
                        plan.remove(List.of("limit","city","restaurant_id","veg"));
                        plan.setAll(filters);
                        if(!avoid.isEmpty())plan.set("allergens",node(avoid));
                        filters=plan;
                    }
                }
            }
            if(filters.isEmpty()&&!reading&&!timely&&!swap&&!acceptedAlternatives&&!s.matches("^(add|pick|option) (option )?[1-3]$")){
                send.accept("suggestions",List.of("Show spicy dishes","Show mild dishes","Where is my order?"));
                return "What dish or cuisine are you in the mood for?";
            }
            // Safety constraints from the conversation remain additive, but a fresh discovery request
            // is not confined to the last restaurant, price, spice or dish query.
            if((reading||freshRequest)&&!swap&&!acceptedAlternatives&&state.filters.has("allergens")){
                var avoid=allergies(filters.path("allergens"));avoid.addAll(allergies(state.filters.path("allergens")));
                filters.set("allergens",node(avoid));
            }
            if(!items.isEmpty()&&!swap&&!acceptedAlternatives&&!reading){
                var previous=state.filters;
                if(previous.has("max_price"))filters.put("max_price",Math.min(previous.get("max_price").asInt(),filters.path("max_price").asInt(Integer.MAX_VALUE)));
                if(previous.has("allergens")){
                    var avoid=allergies(previous.path("allergens"));
                    avoid.addAll(allergies(filters.path("allergens")));
                    filters.set("allergens",node(avoid));
                }
                if(previous.has("diet")&&!filters.has("diet"))filters.set("diet",previous.get("diet"));
            }
            if(s.contains("from ")&&!filters.has("restaurant_id")&&!swap)return "I couldn't identify that restaurant in the catalogue. Which restaurant should I use?";
            if(swap){
                var saved=state.filters.deepCopy();
                var blocked=allergies(saved.path("allergens"));
                blocked.addAll(allergies(filters.path("allergens")));
                if(!blocked.isEmpty())filters.set("allergens",node(blocked));
                saved.remove(List.of("query","cuisine","min_spice","max_spice","restaurant_id"));
                saved.setAll(filters);
                filters=saved;
                qty=target.get("quantity").asInt();
                if(s.contains("less spicy")){
                    if(target.get("spice_level").asInt()==1)return "That dish is already at spice level 1. Would you like another dish?";
                    filters.put("max_spice",target.get("spice_level").asInt()-1);
                }
            }
            boolean browse=timely||acceptedAlternatives||reading||inferred||gateway.accounts.guestAccount(uid)||gateway.accounts.needsPreferences(uid);
            String chosen="";
            String pick=Planner.capture(s,"^(?:add|pick|option) (?:option )?([1-3])$");
            if(!pick.isEmpty()){
                if(state.optionsRevision!=revision)return "Your cart changed. Please ask for fresh options.";
                var selected=state.options.path(Integer.parseInt(pick)-1);
                if(selected.isMissingNode())return "Which dish would you like?";
                chosen=text(selected,"id");
                if(!state.replaceChoice.isBlank()){
                    var replacement=call("add_to_cart",Map.of("mode","replace","replace_id",state.replaceChoice,"dish_id",chosen,
                        "quantity",state.servings,"revision",revision));
                    state.options=JSON.createArrayNode();
                    state.replaceChoice="";
                    return afterEdit();
                }
                filters=state.filters.deepCopy();
                filters.put("restaurant_id",text(selected,"restaurant_id")).put("query",text(selected,"name"));
                qty=state.servings;
            }
            boolean independentBrowse=browse&&pick.isEmpty()&&!swap&&(reading||acceptedAlternatives||timely||inferred);
            if(!independentBrowse&&!items.isEmpty()&&(!swap||items.size()>1)){
                String rid=items.get(0).get("restaurant_id").asText();
                if(filters.has("restaurant_id")&&!text(filters,"restaurant_id").equals(rid))return "Your cart is from another restaurant. Say clear cart to start a new basket.";
                filters.put("restaurant_id",rid);
            }
            var search=filters.deepCopy();
            if(timely)search.put("limit",100);
            int used=independentBrowse?0:cart.path("subtotal").asInt(cart.path("total").asInt())-(swap?target.get("price").asInt()*qty:0);
            int cap=Math.min(Math.min(independentBrowse?Integer.MAX_VALUE:state.limit,filters.path("max_price").asInt(Integer.MAX_VALUE)),
                gateway.accounts.budget(uid));
            if(used>=cap)return "No budget remaining. Would you like to edit the cart?";
            search.put("max_price",(cap-used)/qty);
            var result=call("search_restaurants",search);
            var dishes=result.get("dishes");
            if(dishes.isEmpty()){
                state.options=JSON.createArrayNode();
                state.filters=filters.deepCopy();
                if(!swap&&(filters.has("query")||filters.has("cuisine")||filters.has("restaurant_id"))){
                    state.alternatives=filters.deepCopy();
                    state.alternatives.remove(List.of("query","cuisine","restaurant_id"));
                    if(text(filters,"query").contains("biryani"))state.alternatives.put("query","rice");
                    state.servings=qty;
                    String requested=filters.has("query")?text(filters,"query"):filters.has("cuisine")?text(filters,"cuisine"):"a dish";
                    String alternativesLabel=requested.contains("biryani")?" I can look for rice dishes instead.":"";
                    return "I can’t find "+requested+" for "+qty+" serving(s). "+text(result,"no_match_reason")+alternativesLabel+" Show other dishes with the same dietary, price and delivery limits?";
                }
                return "I can’t find a match within your limits. "+text(result,"no_match_reason")+" Which preference would you like to change?";
            }
            String recommendation="";
            if(timely){
                dishes=MealTime.rank(dishes,mealHour);
                recommendation=MealTime.label(mealHour)+" suggestions for your profile.";
                if(weather){
                    String city=gateway.accounts.city(uid);
                    var forecast=WeatherAdvice.lookup(city);
                    if(forecast!=null){
                        String condition=WeatherAdvice.condition(forecast);
                        dishes=WeatherAdvice.rank(dishes,condition);
                        recommendation="Estimated city weather in "+city+": "+Math.round(forecast.temperature())+" C ("+condition+", Open-Meteo). Here are matching suggestions.";
                    }else recommendation="Current weather is unavailable for "+city+". Here are "+MealTime.label(mealHour).toLowerCase(java.util.Locale.ROOT)+" suggestions within your food preferences instead.";
                }
                var favorites=gateway.accounts.favoriteDishIds(uid);
                if(!favorites.isEmpty()){
                    var ranked=new java.util.ArrayList<JsonNode>();dishes.forEach(ranked::add);
                    ranked.sort(java.util.Comparator.comparing(d->!favorites.contains(text(d,"id"))));
                    if(favorites.contains(text(ranked.get(0),"id")))recommendation+=" Prioritized a dish from your delivered orders.";
                    dishes=node(ranked);
                }
            }
            state.servings=qty;
            state.requestedServings=qty;
            state.optionsRevision=revision;
            state.replaceChoice="";
            state.options=browse?node(java.util.stream.StreamSupport.stream(dishes.spliterator(),false).limit(3).toList()):JSON.createArrayNode();
            state.filters=filters;
            state.shown.clear();
            for(var option:state.options)state.shown.add(text(option,"id"));
            if(browse&&pick.isEmpty()){
                showChoices(state.options);
                if(timely)return recommendation+" Which one would you like?";
                if(s.contains("crunchy"))return "The catalogue doesn’t record food texture, but here are matching snack-style dishes. Which would you like?";
                if(s.startsWith("kuch "))return "Ye options mile. Kaunsa chahiye?";
                return "Here are the closest matches. "+(independentBrowse&&!items.isEmpty()?"Your existing basket is unchanged. Choose a dish from the same restaurant, or clear the basket before switching restaurants. ":"")+"Which would you like to add?";
            }
            var d=dishes.get(0);
            if(!pick.isEmpty()){
                String wanted=chosen;
                for(var candidate:dishes)if(text(candidate,"id").equals(wanted))d=candidate;
                check(text(d,"id").equals(wanted),"Option changed. Please search again.");
            }
            var args=JSON.createObjectNode().put("dish_id",text(d,"id")).put("quantity",qty).put("revision",cart.get("revision").asInt());
            if(swap)args.put("mode","replace").put("replace_id",text(target,"id"));
            var added=call("add_to_cart",args);
            state.optionsRevision=added.path("revision").asInt();
            state.shown.add(text(d,"id"));
            state.limit=cap;
            if(gateway.accounts.guestAccount(uid))return "Added "+text(d,"name")+" to your basket. You can edit it or review your order when ready.";
            return preview();
        }
    }
}

