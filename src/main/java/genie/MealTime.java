package genie;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.*;
import java.util.*;
import static genie.Util.node;

/** Use time as a ranking preference only after applying hard filters. */
final class MealTime {
    static int hour(){return ZonedDateTime.now(ZoneId.of("Asia/Kolkata")).getHour();}
    static String label(int hour){
        if(hour<5 || hour>=23)return "Late-night";
        if(hour<11)return "Breakfast";
        if(hour<16)return "Lunch";
        if(hour<19)return "Evening snack";
        return "Dinner";
    }
    static JsonNode rank(JsonNode eligible,int hour){
        String pattern=switch(label(hour)){
            case "Breakfast" -> "dosa|upma|idli|paratha|vada";
            case "Lunch" -> "thali|biryani|rice|khichdi|bowl";
            case "Evening snack" -> "chaat|puri|pav|roll|brownie|dabeli";
            case "Dinner" -> "paneer|curry|dal |biryani|thali|noodles";
            default -> "salad|soup|khichdi|idli|roll";
        };
        List<JsonNode> dishes=new ArrayList<>();
        eligible.forEach(dishes::add);
        dishes.sort(Comparator.comparing(d->!d.path("name").asText().toLowerCase(Locale.ROOT).matches(".*("+pattern+").*")));
        return node(dishes);
    }
}
