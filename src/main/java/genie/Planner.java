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
        String normalized=s.replaceAll("\\b(no|without|avoid|bina) (chicken|fish|egg|prawns?|mutton)\\b","").replace("biryanis","biryani").replace("dosas","dosa").replace("prawns","prawn");
        String q="";
        for(var d:catalog.dishes().values()){
            var dish=d.get("name").toString().toLowerCase().split(" \\(")[0];
            if(normalized.contains(dish)&&dish.length()>q.length())q=dish;
        }
        if(q.isEmpty())for(String term:List.of("chicken biryani","fried rice","paneer","chicken","biryani","dosa","prawn","salad","noodles","thali","idli","brownie","rice","fish","roll","chaat","mutton","pizza","burger","pasta"))
            if(normalized.contains(term)){q=term;break;}
        if(!q.isEmpty())a.put("query",q);
        for(var r:catalog.restaurants().values()){
            if(Pattern.compile("\\b"+Pattern.quote(r.get("name").toString().toLowerCase())+"\\b").matcher(s).find())
                a.put("restaurant_id",r.get("id").toString());
        }
        return a;
    }

    // Optional OpenAI-compatible function calling for language outside the local grammar.
    static ObjectNode suggest(String message){
        var empty=JSON.createObjectNode();
        String key=System.getenv("GENIE_API_KEY");
        if(key==null||key.isBlank())return empty;
        try{
            var def=Schemas.tools.get("search_restaurants");
            var fn=Map.of("name","search_restaurants","description","Find food matching the user's words. Never invent IDs.",
                "parameters",def.get("inputSchema"));
            var body=Map.of("model",System.getenv().getOrDefault("GENIE_MODEL","gpt-4o-mini"),
                "messages",List.of(Map.of("role","system","content","Translate food requests into one search. Use plain English dish keywords. For unclear requests return a question."),
                Map.of("role","user","content",message)),"tools",List.of(Map.of("type","function","function",fn)));
            URI uri=URI.create(System.getenv().getOrDefault("GENIE_URL","https://api.openai.com/v1/chat/completions"));
            if(!"https".equals(uri.getScheme()))return empty;
            var req=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).header("Authorization","Bearer "+key)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json(body))).build();
            try(var client=HttpClient.newHttpClient()){
                var response=client.send(req,HttpResponse.BodyHandlers.ofString());
                var suggestion=parse(response.body()).at("/choices/0/message/tool_calls/0/function");
                if("search_restaurants".equals(text(suggestion,"name"))){
                    var args=parse(text(suggestion,"arguments"));
                    Schemas.validate("search_restaurants",args);
                    return (ObjectNode)args;
                }
            }
        }catch(Exception ignored){ /* Fail closed and clarify. */ }
        return empty;
    }
}
