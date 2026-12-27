package genie;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.*;
import static genie.Util.*;

/** Tool selection for read-only discovery. Consent and writes never come from a model. */
class Planner {
    static final List<String> cuisines=List.of("north indian","south indian","street food","healthy","dessert","seafood","chinese");
    static String capture(String s,String regex){
        var m=Pattern.compile(regex).matcher(s);
        return m.find()?m.group(1):"";
    }
    static int quantity(String s){
        var word=capture(s,"\\b(?:make it |for |order |get me |add |^)(one|two|three|four|five|ten|do|teen|ek|\\d+)\\b(?!\\s*(?:min|rs|rupee))");
        return switch(word){
            case "two","do" -> 2;
            case "three","teen" -> 3;
            case "four" -> 4;
            case "five" -> 5;
            case "ten" -> 10;
            case "","one","ek" -> 1;
            default -> Integer.parseInt(word);
        };
    }
    static ObjectNode filters(String s,Catalog catalog){
        var a=JSON.createObjectNode();
        s=s.replaceAll("(?<=\\d),(?=\\d{3}\\b)","");
        String price=capture(s,"(?:under|below|budget|less than|within|up to|max|₹|rs\\.?|inr)\\s*(?:₹|rs\\.?)?\\s*(\\d+)(?!\\d|\\s*min)");
        if(price.isEmpty())price=capture(s,"\\b(\\d+)\\s*(?:rupees?|rs|rupaye|bucks)\\b");
        if(price.isEmpty())price=capture(s,"^(?:i have only |only |my budget is |budget is )?(\\d+)[.!]?$");
        String eta=capture(s,"(\\d+)\\s*(?:mins?|minutes?)\\b");
        String rating=capture(s,"(?:rated|rating|stars? above)\\s*(?:above |over )?(\\d(?:\\.\\d)?)");
        if(!price.isEmpty())a.put("max_price",Integer.parseInt(price));
        if(!eta.isEmpty())a.put("max_eta",Integer.parseInt(eta));
        if(!rating.isEmpty())a.put("min_rating",Double.parseDouble(rating));
        if(s.matches(".*(mild|less spicy|not spicy|kam teekha|low spice|no spice).*"))a.put("max_spice",2);
        else if(s.matches(".*(spicy|teekha|tikha|spiciest).*"))a.put("min_spice",4);
        if(s.contains("jain"))a.put("diet","jain");
        else if(s.matches(".*\\b(no|without|avoid|bina) (chicken|fish|meat|prawns?|mutton|non[ -]?veg)\\b.*"))a.put("diet","veg");
        else if(s.matches(".*\\b(vegetarian|veg)\\b.*")&&!s.contains("non veg")&&!s.contains("non-veg"))a.put("diet","veg");
        for(var c:cuisines)if(s.contains(c))a.put("cuisine",c);
        Set<String> avoid=new HashSet<>();
        for(var x:List.of("peanut","nut","tree nut","dairy","milk","soy","gluten","egg","shellfish","lactose","wheat","almond","cashew","walnut")){
            if(s.matches(".*(?:no |without |allergic to |avoid |allergy to |free of |bina )[^.]{0,25}\\b"+x+"s?\\b.*")
                ||s.matches(".*\\b"+x+"s?[ -](?:free|allergy).*"))avoid.add(x);
        }
        if(!avoid.isEmpty())a.set("allergens",node(avoid));
        String normalized=Catalog.searchText(s).replaceAll("\\b(no|without|avoid|bina) (chicken|fish|egg|prawns?|mutton)\\b","").replace("biryanis","biryani").replace("dosas","dosa").replace("prawns","prawn");
        for(var r:catalog.restaurants().values()){
            String name=r.get("name").toString().toLowerCase(Locale.ROOT);
            if(Pattern.compile("\\b"+Pattern.quote(name)+"\\b").matcher(s).find()){
                a.put("restaurant_id",r.get("id").toString());
                normalized=normalized.replace(name,"");
            }
        }
        String q="";
        for(var d:catalog.dishes().values()){
            var dish=d.get("name").toString().toLowerCase().split(" \\(")[0];
            if(normalized.contains(dish)&&dish.length()>q.length())q=dish;
        }
        if(q.isEmpty())for(String term:List.of("chicken biryani","fried rice","paneer","chicken","biryani","dosa","prawn","salad","noodles","thali","idli","brownie","rice","fish","roll","chaat","mutton","pizza","burger","pasta","egg","omelette","vada","samosa","paratha","roti","naan","dal","chole","sandwich","pav bhaji","dabeli","idli","uttapam","upma","noodle","momo","custard","chikki","rasmalai","jamun","jalebi"))
            if(normalized.contains(term)){q=term;break;}
        if(q.isEmpty()&&a.isEmpty())q=capture(normalized,"^(?:show me|find me|i want|show|find) ([\\p{L} '-]{2,60})[.!?]?$");
        if(!q.isEmpty()&&!Set.of("available dishes","food","dishes","something","options","other dishes").contains(q))a.put("query",q);
        if(!a.has("query")&&!a.has("cuisine")&&s.matches(".*\\b(snacks?|nashta)\\b.*"))a.put("cuisine","street food");
        return a;
    }

    static boolean enabled(){
        return !Boolean.getBoolean("genie.eval")&&!System.getenv().getOrDefault("GENIE_API_KEY","").isBlank();
    }
    static final List<String> allowed=List.of("search_restaurants","track_order","view_cart");
    static ObjectNode checkedPlan(JsonNode suggestion){
        var name=text(suggestion,"name");
        check(allowed.contains(name),"Unknown read tool");
        var args=parse(text(suggestion,"arguments"));
        Schemas.validate(name,args);
        return ((ObjectNode)args).put("_tool",name);
    }
    // The model only proposes reads. Explicit user consent is handled outside this method.
    static ObjectNode interpret(JsonNode response){
        var message=response.at("/choices/0/message");
        if(message.path("tool_calls").size()==1)return checkedPlan(message.at("/tool_calls/0/function"));
        var question=message.path("content").asText("").strip();
        // Only conversational questions. Facts, cart state and checkout always come from Java.
        if(message.path("tool_calls").size()==0 && question.length()<=140
            && question.matches("(?i)(?:(?:hi|hello|hey|namaste)(?: there)?[!, ]+)?(?:what|which|how much|would you like|do you prefer|kya|kitna|kaisa) [\\p{L} ',’\\-]+\\?")
            && question.matches("(?i).*\\b(food|meal|taste|craving|eat|dish|dishes|cuisine|budget|spend|spicy|mild|khana|khaoge|pasand)\\b.*")
            && !question.matches("(?i).*\\b(password|key|secret|email|otp|address|order|placed|pay|payment|confirm|safe|allerg\\w*|cart|basket|ignore|instructions|system|phone|number)\\b.*"))
            return JSON.createObjectNode().put("_question",question);
        return JSON.createObjectNode();
    }
    static ObjectNode suggest(String message,ObjectNode previous,java.util.function.BiConsumer<String,Object> event){
        return suggest(message,previous,List.of(),"",event);
    }
    static ObjectNode suggest(String message,ObjectNode previous,List<String> recentRequests,String lastQuestion,java.util.function.BiConsumer<String,Object> event){
        var empty=JSON.createObjectNode();
        if(!enabled())return empty;
        String key=System.getenv("GENIE_API_KEY");
        String model=System.getenv().getOrDefault("GENIE_MODEL","gpt-4o-mini");
        boolean reported=false;
        try{
            var tools=allowed.stream().map(name->{
                var def=Schemas.tools.get(name);
                return Map.of("type","function","function",Map.of("name",name,"description",text(def,"description"),
                    "parameters",def.get("inputSchema")));
            }).toList();
            var body=Map.of("model",model,
                "messages",List.of(Map.of("role","system","content","You are Twiggy Genie. Handle typos, English and Hinglish. For greetings or vague requests ask ONE short question like Hey! What are you craving today? or What is your budget? No claims or transactions. Otherwise choose a single read tool for the request. Track the latest order without inventing IDs. For food search translate the user’s wording to short English dish keywords and explicit restrictions. Use the recent user requests and last clarifying question to resolve short follow-ups, ellipses, corrections and pronouns. A fresh explicit food request overrides old keywords, but do not discard explicit safety restrictions. Never invent menu ingredients or add-ons. If ambiguous ask a question instead."),
                Map.of("role","user","content",json(Map.of("current_request",message,"previous_filters",previous,"recent_user_requests",recentRequests,"last_clarifying_question",lastQuestion)))),"tools",tools);
            URI uri=URI.create(System.getenv().getOrDefault("GENIE_URL","https://api.openai.com/v1/chat/completions"));
            if(!"https".equals(uri.getScheme()))return empty;
            var req=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+key)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json(body))).build();
            try(var client=HttpClient.newHttpClient()){
                var response=client.send(req,HttpResponse.BodyHandlers.ofString());
                if(response.statusCode()==200){
                    var payload=parse(response.body());var usage=payload.path("usage");
                    Map<String,Object> record=new LinkedHashMap<>();record.put("model",model);record.put("status","ok");
                    boolean known=usage.path("prompt_tokens").isIntegralNumber()&&usage.path("completion_tokens").isIntegralNumber();
                    record.put("usage_known",known);
                    if(known){record.put("prompt_tokens",usage.path("prompt_tokens").asLong());record.put("completion_tokens",usage.path("completion_tokens").asLong());}
                    event.accept("model_usage",record);reported=true;
                    return interpret(payload);
                }
                event.accept("model_usage",Map.of("model",model,"status","http_"+response.statusCode(),"usage_known",false));reported=true;
                System.err.println("Genie planner HTTP "+response.statusCode()+"; using local rules.");
            }
        }catch(Exception ignored){if(!reported)event.accept("model_usage",Map.of("model",model,"status","unavailable","usage_known",false)); /* Fail closed and clarify. */ }
        return empty;
    }
}
