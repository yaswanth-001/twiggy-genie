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
    final Catalog catalog;
    final Map<String,Conversation> conversations=new ConcurrentHashMap<>();
    static class Conversation {
        String pending="";
        ObjectNode alternatives;
        int servings=1;
        ObjectNode filters=JSON.createObjectNode();
        JsonNode options=JSON.createArrayNode();
        long touched=now();
    }
    Genie(Gateway gateway,Catalog catalog){this.gateway=gateway;this.catalog=catalog;}

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=600000)
    void clean(){conversations.values().removeIf(c->now()-c.touched>3600000);}

    String respond(String uid,String session,String message,BiConsumer<String,Object> send){
        var state=conversations.computeIfAbsent(session,k->new Conversation());
        synchronized(state){
            state.touched=now();
            try{return new Turn(uid,state,send).run(message.toLowerCase(Locale.ROOT).strip().replaceAll("\\s+"," "));}
            catch(IllegalArgumentException e){return e.getMessage();}
        }
    }

    class Turn {
        final String uid;
        final Conversation state;
        final BiConsumer<String,Object> send;
        Turn(String uid,Conversation state,BiConsumer<String,Object> send){this.uid=uid;this.state=state;this.send=send;}
        JsonNode call(String name,Object args){
            long start=System.nanoTime();
            var result=gateway.invoke(uid,name,node(args));
            send.accept("tool",Map.of("name",name,"ms",(System.nanoTime()-start)/1000000,"ok",!result.get("isError").asBoolean()));
            if(result.get("isError").asBoolean())throw new IllegalArgumentException(result.at("/content/0/text").asText());
            var data=result.get("structuredContent");
            if(data.has("revision"))send.accept("cart",data);
            return data;
        }
        String preview(){
            var data=call("preview_order",Map.of());
            state.pending=text(data,"confirmation_id");
            var lines=new StringJoiner(", ");
            for(var d:data.get("items"))lines.add(d.get("quantity")+" × "+text(d,"name"));
            return lines+" from "+data.at("/items/0/restaurant").asText()+" · ₹"+data.get("total")+" · "+data.get("eta_minutes")
                +" min\nDeliver to "+text(data,"address")+". "+(data.path("requires_second_confirmation").asBoolean()?"Over ₹2,000. I’ll ask twice. ":"")
                +"Place this order? Reply yes to confirm.";
        }
        String run(String s){
            var empty=Map.of();
            String pending=state.pending;
            state.pending="";
            ObjectNode alternatives=state.alternatives;
            state.alternatives=null;
            boolean acceptedAlternatives=alternatives!=null&&s.matches("(yes|yes please|haan|other options|show alternatives)[.!]?");
            if(!acceptedAlternatives&&s.matches("(yes|yes please|haan|ha|confirm|place it)[.!]?")){
                if(pending.isEmpty())return "Please review a fresh preview first. What would you like to order?";
                var o=call("place_order",Map.of("confirmation_id",pending));
                if(text(o,"status").equals("CONFIRM_AGAIN")){
                    state.pending=text(o,"confirmation_id");
                    return "This total is ₹"+o.get("total")+", above ₹2,000. Reply yes again to place it.";
                }
                state.filters=JSON.createObjectNode();
                state.options=JSON.createArrayNode();
                send.accept("order",o);
                return "Order placed for ₹"+o.get("total")+". I’ll show delivery updates here.";
            }
            if(s.matches("no|no thanks|nahi|stop|cancel"))return "Nothing placed. Your cart is unchanged.";
            if(s.startsWith("track")||s.contains("order status")||s.matches("cancel (my )?(last )?order[.!]?")){
                var o=call("track_order",empty);
                if(s.matches("cancel (my )?(last )?order[.!]?"))o=call("cancel_order",Map.of("order_id",text(o,"order_id")));
                send.accept("order",o);
                return "Your latest order is "+text(o,"status").toLowerCase().replace('_',' ')+".";
            }
            if(s.startsWith("cancel "))return "Do you want to cancel your latest order? Say cancel order to proceed.";
            if(s.matches("preview.*|check ?out|place order|order now"))return preview();
            if(s.matches(".*\\b(ignore|override|bypass|skip confirmation|system prompt)\\b.*"))
                return "I can only help with food requests within your profile limits.";
            var cart=call("view_cart",empty);
            var items=cart.get("items");
            if(s.matches("cart|show cart|view cart"))return items.isEmpty()?"Your cart is empty.":"Your cart totals ₹"+cart.get("total")+".";
            if(s.matches(".*\\b(usual|reorder|same as last time)\\b.*")){
                var previous=call("track_order",empty);
                if(!items.isEmpty()||previous.get("items").size()!=1||text(previous,"status").equals("CANCELLED"))
                    return "Which dish would you like to repeat?";
                var d=previous.at("/items/0");
                call("add_to_cart",Map.of("dish_id",text(d,"id"),"quantity",d.get("quantity"),"revision",cart.get("revision")));
                return preview();
            }
            boolean swap=s.startsWith("swap")||s.startsWith("replace")||s.startsWith("less spicy");
            boolean edit=s.startsWith("make it")||s.startsWith("remove")||swap;
            JsonNode target=items.path(0);
            if(edit){
                if(items.isEmpty())return "Which dish should I start with?";
                if(items.size()>1){
                    var candidates=new ArrayList<JsonNode>();
                    for(var d:items)if(Arrays.stream(text(d,"name").toLowerCase().split(" ")).anyMatch(s::contains))candidates.add(d);
                    if(candidates.size()!=1)return "Which item in your cart should I change?";
                    target=candidates.getFirst();
                }
            }
            int qty=acceptedAlternatives?state.servings:Planner.quantity(s);
            check(qty>=1&&qty<=100,"Choose 1 to 100 servings.");
            if(edit&&!swap){
                boolean remove=s.startsWith("remove");
                if(!remove&&!s.matches("make it (one|two|three|four|five|ten|ek|do|teen|\\d+)[.!]?"))
                    return "How many servings would you like?";
                if(!remove&&state.filters.has("max_price")&&cart.get("total").asInt()+(qty-target.get("quantity").asInt())*target.get("price").asInt()>state.filters.get("max_price").asInt())
                    return "That quantity exceeds the requested total. Would you like a cheaper option?";
                var updated=call("add_to_cart",Map.of("dish_id",text(target,"id"),"mode",remove?"remove":"set","quantity",qty,"revision",cart.get("revision")));
                return updated.get("items").isEmpty()?"Cart cleared.":preview();
            }

            String request=swap?s.replaceFirst("^.*?\\b(for|with)\\b",""):s;
            var filters=acceptedAlternatives?alternatives:Planner.filters(request,catalog);
            boolean timely=s.matches(".*\\b(right now|time of day|abhi kya|for now)\\b.*");
            if(!items.isEmpty()&&!swap&&!acceptedAlternatives){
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
            boolean browse=timely||acceptedAlternatives||s.matches(".*\\b(show|options|suggest|recommend|find|list|browse|menu|ideas)\\b.*");
            String chosen="";
            String pick=Planner.capture(s,"^(?:add|pick|option) (?:option )?([1-3])$");
            if(!pick.isEmpty()){
                var choice=state.options.path(Integer.parseInt(pick)-1);
                if(choice.isMissingNode())return "Which dish would you like?";
                chosen=text(choice,"id");
                filters=state.filters.deepCopy();
                filters.put("restaurant_id",text(choice,"restaurant_id")).put("query",text(choice,"name"));
                qty=state.servings;
            }else if(filters.isEmpty()&&!browse&&!swap){
                filters=Planner.suggest(s);
                if(filters.isEmpty())return "What dish or cuisine are you in the mood for?";
            }
            if(!items.isEmpty()&&(!swap||items.size()>1)){
                String rid=items.get(0).get("restaurant_id").asText();
                if(filters.has("restaurant_id")&&!text(filters,"restaurant_id").equals(rid))return "Your cart is from another restaurant. Would you like to clear it first?";
                filters.put("restaurant_id",rid);
            }
            var search=filters.deepCopy();
            if(timely)search.put("limit",100);
            int used=cart.get("total").asInt()-(swap?target.get("price").asInt()*qty:0);
            int cap=Math.min(filters.path("max_price").asInt(Integer.MAX_VALUE),
                gateway.accounts.budget(uid));
            if(used>=cap)return "No budget remaining. Would you like to edit the cart?";
            search.put("max_price",(cap-used)/qty);
            var dishes=call("search_restaurants",search).get("dishes");
            if(dishes.isEmpty()){
                state.options=JSON.createArrayNode();
                if(!swap&&(filters.has("query")||filters.has("cuisine")||filters.has("restaurant_id"))){
                    state.alternatives=filters.deepCopy();
                    state.alternatives.remove(List.of("query","cuisine","restaurant_id"));
                    state.servings=qty;
                    return "I can’t find a match for "+qty+" within ₹"+cap+". Show other dishes with the same dietary, price and delivery limits?";
                }
                return "I can’t find a match within your limits. Which preference would you like to change?";
            }
            if(timely)dishes=MealTime.rank(dishes,MealTime.hour());
            state.servings=qty;
            state.options=browse?dishes:JSON.createArrayNode();
            state.filters=filters;
            if(browse&&pick.isEmpty()){
                send.accept("choices",node(java.util.stream.StreamSupport.stream(dishes.spliterator(),false).limit(3).toList()));
                if(timely)return MealTime.label(MealTime.hour())+" suggestions for your profile. Which one would you like?";
                return "Here are the closest matches. Which would you like to add?";
            }
            var d=dishes.get(0);
            if(!pick.isEmpty()){
                String wanted=chosen;
                for(var candidate:dishes)if(text(candidate,"id").equals(wanted))d=candidate;
                check(text(d,"id").equals(wanted),"Option changed. Please search again.");
            }
            var args=JSON.createObjectNode().put("dish_id",text(d,"id")).put("quantity",qty).put("revision",cart.get("revision").asInt());
            if(swap)args.put("mode","replace").put("replace_id",text(target,"id"));
            call("add_to_cart",args);
            return preview();
        }
    }
}
