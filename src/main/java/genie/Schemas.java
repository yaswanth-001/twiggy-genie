package genie;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static genie.Util.*;

class Schemas {
    static final Map<String,JsonNode> tools=new LinkedHashMap<>();
    static Map<String,Object> type(String name){return Map.of("type",name);}
    static Map<String,Object> fields(String spec){
        Map<String,Object> properties=new LinkedHashMap<>();
        if(spec.isBlank())return properties;
        for(String key:spec.split(" ")){
            Object value=switch(key){
                case "quantity","limit" -> Map.of("type","integer","minimum",1,"maximum",100);
                case "min_spice","max_spice" -> Map.of("type","integer","minimum",1,"maximum",5);
                case "min_rating","rating" -> Map.of("type","number","minimum",0,"maximum",5);
                case "delivery_fee","subtotal","discount","total","max_eta","max_price","price","min_price","eta_minutes","revision","expires_at","created","spice_level","prep_minutes" -> Map.of("type","integer","minimum",0);
                case "free_delivery_eligible","veg","jain_friendly","is_open","requires_second_confirmation","welcome_eligible","coupon_applied","partner_eligible","registered","partner_offer","value_offer","top_offer","value_eligible","top_eligible" -> type("boolean");
                case "diet" -> Map.of("type","string","enum",List.of("veg","jain","eggetarian","nonveg"));
                case "mode" -> Map.of("type","string","enum",List.of("add","set","remove","replace","clear"));
                case "allergens" -> Map.of("type","array","items",type("string"));
                case "items","dishes" -> Map.of("type","array","items",Map.of("type","object","properties",fields("dish_id name restaurant_id restaurant cuisine price quantity allergens veg_type jain_friendly spice_level prep_minutes rating eta_minutes")));
                case "restaurants" -> Map.of("type","array","items",Map.of("type","object","properties",fields("restaurant_id name city cuisine rating is_open eta_minutes min_price partner_offer value_offer top_offer")));
                default -> type("string");
            };
            properties.put(key,value);
        }
        return properties;
    }
    static void tool(String name,String description,String input,String required,String output){
        tools.put(name,node(Map.of("name",name,"description",description,
            "inputSchema",Map.of("type","object","additionalProperties",false,"properties",fields(input),
                "required",required.isEmpty()?List.of():List.of(required)),
            "outputSchema",Map.of("type","object","properties",fields(output)))));
    }
    static {
        String filters="restaurant_id city query cuisine diet veg allergens max_price min_rating max_eta min_spice max_spice limit";
        String cart="items delivery_fee free_delivery_eligible subtotal discount coupon_code welcome_eligible coupon_applied partner_eligible value_eligible top_eligible registered total eta_minutes address revision";
        String preview=cart+" confirmation_id expires_at requires_second_confirmation";
        String order="order_id status created subtotal discount coupon_code total address items";
        tool("search_restaurants","Open local restaurants and matching dishes. Price in INR, ETA in minutes, spice 1–5. Profile limits always apply.",filters,"","restaurants dishes no_match_reason");
        tool("get_menu","Eligible menu at the given restaurant.",filters,"restaurant_id","restaurants dishes no_match_reason");
        tool("add_to_cart","Add servings, set quantity, remove or replace using replace_id. Clear requires current revision. All other modes require dish_id.","dish_id restaurant_id quantity mode replace_id revision allergens diet","",cart);
        tool("view_cart","Read the current basket and revision.","","",cart);
        tool("preview_order","Show the full preview to the user and wait for explicit consent. Expires in five minutes.","","",preview);
        tool("place_order","Only after explicit consent. CONFIRM_AGAIN requires another yes and the new ID.","confirmation_id","confirmation_id",preview+" order_id status created");
        tool("track_order","Read an order or the latest one.","order_id","",order);
        tool("cancel_order","Cancel a placed or accepted order.","order_id","order_id",order);
    }
    static void validate(String name,JsonNode args){
        check(tools.containsKey(name)&&args.isObject(),"Unknown tool or invalid arguments.");
        var schema=tools.get(name).get("inputSchema");
        for(var k:schema.get("required"))check(!text(args,k.asText()).isBlank(),"Missing "+k.asText());
        args.fields().forEachRemaining(entry->{
            var s=schema.get("properties").path(entry.getKey());
            var v=entry.getValue();
            boolean ok=switch(text(s,"type")){
                case "integer" -> v.isIntegralNumber()&&v.canConvertToInt();
                case "number" -> v.isNumber();
                case "boolean" -> v.isBoolean();
                case "array" -> v.isArray() && v.size()<=24 && java.util.stream.StreamSupport.stream(v.spliterator(),false).allMatch(JsonNode::isTextual);
                case "string" -> v.isTextual()&&v.asText().length()<=180;
                default -> false;
            };
            if(s.has("minimum"))ok &= v.asDouble()>=s.get("minimum").asDouble()&&v.asDouble()<=s.path("maximum").asDouble(Integer.MAX_VALUE);
            if(s.has("enum"))ok &= JSON.convertValue(s.get("enum"),List.class).contains(v.asText());
            check(ok,"Invalid argument: "+entry.getKey());
        });
        if(name.equals("add_to_cart")){
            if(text(args,"mode").equals("clear")){
                check(args.has("revision")&&args.size()==2,"Clear requires only mode and the current revision.");
            }else check(!text(args,"dish_id").isBlank(),"Missing dish_id");
        }
        allergies(args.path("allergens"));
    }
}
