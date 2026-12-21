package genie;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import java.security.*;
import java.nio.charset.StandardCharsets;

class Util {
    static final ObjectMapper JSON = new ObjectMapper();
    static String json(Object o) {
        try {return JSON.writeValueAsString(o);} catch(Exception e){throw new IllegalStateException(e);}
    }
    static JsonNode node(Object o){return JSON.valueToTree(o);}
    static JsonNode parse(String s){
        try{return JSON.readTree(s);}catch(Exception e){throw new IllegalArgumentException("Invalid JSON");}
    }
    static String id(){return UUID.randomUUID().toString();}
    static long now(){return System.currentTimeMillis();}
    static String digest(String s){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    static void check(boolean ok,String message){if(!ok)throw new IllegalArgumentException(message);}
    static String text(JsonNode n,String key){return n.path(key).asText("").strip();}
    static final Set<String> allergens=Set.of("peanut","tree_nut","dairy","egg","soy","gluten","shellfish");
    static Set<String> allergies(JsonNode a){
        Set<String> result=new TreeSet<>();
        if(a.isMissingNode())return result;
        check(a.isArray(),"Use an array for allergens.");
        for(var x:a){
            String v=x.asText().trim().toLowerCase().replaceAll("[ -]","_").replaceFirst("s$","");
            switch(v){
                case "nut" -> result.addAll(List.of("tree_nut","peanut"));
                case "milk","lactose" -> result.add("dairy");
                case "wheat" -> result.add("gluten");
                case "soya" -> result.add("soy");
                case "cashew","almond","walnut","treenut" -> result.add("tree_nut");
                default -> {check(allergens.contains(v),"Unsupported allergen. Check the seven catalogue labels.");result.add(v);}
            }
        }
        return result;
    }
    static List<String> split(Object s){return s.toString().isBlank()?List.of():List.of(s.toString().split(","));}
    static int num(Map<String,Object> m,String k){return ((Number)m.get(k)).intValue();}
    static double decimal(Map<String,Object> m,String k){return ((Number)m.get(k)).doubleValue();}
}
