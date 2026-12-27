package genie;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static genie.Util.text;

/** Status requests are read-only. Never infer a cancellation, reorder or checkout from them. */
final class OrderLanguage {
    static boolean tracking(String s) {
        if(s.matches(".*\\b(reorder|order again|usual|same as last time)\\b.*"))return false;
        if(s.startsWith("cancel "))return false;
        if(s.matches(".*\\b(place|placing|add|buy|want to order|preview)\\b.*")&&!s.contains("already"))return false;
        return s.matches("^(track|tracking|status|eta|delivery update|my orders?|last order|orders|order history|my order history)[?!.]*$")
            || s.matches(".*\\b(track|locate|check|where|when|status|update|how long|how much time|what happened|what about|did you|did i|has|tell me)\\b.*\\b(orders?|delivery|food|parcel|rider|delivered|arriving|arrive|placed|ordered)\\b.*")
            || s.matches(".*\\b(my orders?|order status|order id|last order|previous order|already ordered|already placed|i ordered|i have ordered|i just ordered|order i placed|food i ordered|delivery status|order update|food delivery|mera order|order kaha|order kab)\\b.*")
            || s.matches(".*\\b(where is it|where.s it|is it delivered|is my food ready|is my food coming|is it coming|is it here|is it ready|has it arrived|when will it arrive|how long until it arrives|kab aayega|kahan hai)\\b.*");
    }
    static boolean confirm(String s){
        return s.matches("(yes|yes please|haan|ha|confirm|place it|yes[, ]+please place (it|the order)|yes[, ]+(i want to )?place (my |the )?order|yes[, ]+place it|yes[, ]+confirm( it)?)[.!]?");
    }
    static String summary(JsonNode order) {
        StringJoiner food=new StringJoiner(", ");
        for(var d:order.path("items"))food.add(d.path("quantity").asInt()+" × "+text(d,"name"));
        String ref=text(order,"order_id").substring(0,6);
        String status=switch(text(order,"status")){
            case "PLACED" -> "Placed. Waiting for the restaurant to accept it.";
            case "ACCEPTED" -> "Accepted by the restaurant.";
            case "PREPARING" -> "The kitchen is preparing your food.";
            case "OUT_FOR_DELIVERY" -> "Out for delivery.";
            case "DELIVERED" -> "Delivered in the simulation.";
            case "CANCELLED" -> "Cancelled. No delivery is pending.";
            default -> "Waiting for an update.";
        };
        return "Order #"+ref+" · "+status+"\n"+food+" from "+order.at("/items/0/restaurant").asText()
            +" · ₹"+order.path("total").asInt()+"\nDelivery address: "+text(order,"address");
    }
}
