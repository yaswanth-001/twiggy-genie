package genie;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static genie.Util.*;

final class WeatherAdvice {
    record Forecast(double temperature,int code,long fetched){}
    private static final Map<String,Forecast> cache=new ConcurrentHashMap<>();
    static Forecast lookup(String city){
        if(Boolean.getBoolean("genie.eval"))return null;
        var point=Accounts.cities.get(city);
        if(point==null)return null;
        var prior=cache.get(city);
        if(prior!=null&&now()-prior.fetched()<900000)return prior;
        try{
            var uri=URI.create("https://api.open-meteo.com/v1/forecast?latitude="+point[0]+"&longitude="+point[1]+"&current=temperature_2m,weather_code");
            var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3)).GET().build();
            var response=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build().send(request,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()!=200)return null;
            var current=parse(response.body()).path("current");
            if(!current.path("temperature_2m").isNumber()||!current.path("weather_code").isIntegralNumber())return null;
            var forecast=new Forecast(current.path("temperature_2m").asDouble(),current.path("weather_code").asInt(),now());
            cache.put(city,forecast);return forecast;
        }catch(Exception e){return null;}
    }
    static String condition(Forecast f){
        if(f.code()>=51)return "rainy or wintry";
        if(f.temperature()>=30)return "hot";
        if(f.temperature()<=19)return "cool";
        return "mild";
    }
    static JsonNode rank(JsonNode eligible,String condition){
        String pattern=switch(condition){
            case "rainy or wintry","cool" -> "soup|dal|khichdi|chai|pakora|sambar|curry";
            case "hot" -> "salad|custard|fruit|lassi|lemon|curd";
            default -> "";
        };
        if(pattern.isEmpty())return eligible;
        var list=new ArrayList<JsonNode>();eligible.forEach(list::add);
        list.sort(Comparator.comparing(d->!text(d,"name").toLowerCase(Locale.ROOT).matches(".*("+pattern+").*")));
        return node(list);
    }
}
