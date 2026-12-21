package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.nio.file.*;
import static genie.Util.*;

@Component
class Catalog implements ApplicationRunner {
    final JdbcTemplate db;
    final Map<String,Map<String,Object>> restaurants=new LinkedHashMap<>(), dishes=new LinkedHashMap<>();
    Catalog(JdbcTemplate db){this.db=db;}

    Map<String,Map<String,Object>> dishes(){return dishes;}
    Map<String,Map<String,Object>> restaurants(){return restaurants;}
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if(db.queryForObject("select count(*) from restaurants",Integer.class)==0){
            var dir=Path.of("data/twiggy_genie_v1");
            List<Object[]> batch=new ArrayList<>();
            for(var r:JSON.readTree(dir.resolve("restaurants.json").toFile())){
                // Only import structured fields. Free-form descriptions never reach tools.
                batch.add(new Object[]{text(r,"id"),text(r,"name"),text(r,"city"),text(r,"cuisine"),
                    r.get("lat").asDouble(),r.get("lng").asDouble(),r.get("rating").asDouble(),
                    text(r,"open_hours"),r.get("is_open").asBoolean(),r.get("price_band").asInt()});
            }
            db.batchUpdate("insert into restaurants values(?,?,?,?,?,?,?,?,?,?)",batch);
            batch.clear();
            for(var d:JSON.readTree(dir.resolve("dishes.json").toFile())){
                batch.add(new Object[]{text(d,"id"),text(d,"restaurant_id"),text(d,"name"),text(d,"veg_type"),
                    d.get("jain_friendly").asBoolean(),d.get("spice_level").asInt(),String.join(",",allergies(d.get("allergens"))),
                    d.get("price").asInt(),d.get("prep_minutes").asInt(),d.get("rating").asDouble()});
            }
            db.batchUpdate("insert into dishes values(?,?,?,?,?,?,?,?,?,?)",batch);
        }
        for(var r:db.queryForList("select * from restaurants order by id"))restaurants.put((String)r.get("id"),r);
        for(var d:db.queryForList("select * from dishes order by id")){
            d.put("allergens",split(d.get("allergens")));
            dishes.put((String)d.get("id"),d);
        }
        check(restaurants.size()==120 && dishes.size()==3000,"Incomplete seed data.");
    }
    static boolean diet(String restriction,Map<String,Object> d){
        return switch(restriction){
            case "nonveg","" -> true;
            case "eggetarian" -> !"nonveg".equals(d.get("veg_type"));
            case "veg" -> "veg".equals(d.get("veg_type"));
            case "jain" -> diet("veg",d)&&Boolean.TRUE.equals(d.get("jain_friendly"));
            default -> false;
        };
    }
    static int travel(Map<String,Object> p,Map<String,Object> r){
        double a=Math.toRadians(decimal(p,"lat")),b=Math.toRadians(decimal(r,"lat"));
        double dl=Math.toRadians(decimal(p,"lng")-decimal(r,"lng"));
        double h=Math.pow(Math.sin((a-b)/2),2)+Math.cos(a)*Math.cos(b)*Math.pow(Math.sin(dl/2),2);
        return (int)Math.ceil(2*6371*Math.asin(Math.sqrt(h))*60/25);
    }
    Map<String,Object> item(String id,Map<String,Object> p,JsonNode filters){
        var d=dishes.get(id);
        check(d!=null,"Unknown dish.");
        var r=restaurants.get(d.get("restaurant_id"));
        check(r.get("city").equals(p.get("city")),"Outside your city.");
        check(Boolean.TRUE.equals(r.get("is_open")),"Restaurant closed.");
        check(diet((String)p.get("diet"),d) && diet(text(filters,"diet"),d)
            && (!filters.path("veg").asBoolean() || diet("veg",d)),"Diet conflict.");
        Set<String> blocked=allergies(filters.path("allergens"));
        blocked.addAll(split(p.get("allergens")));
        if("egg".equals(d.get("veg_type")))check(!blocked.contains("egg"),"Egg allergy.");
        check(Collections.disjoint(blocked,(Collection<?>)d.get("allergens")),"Allergen conflict.");
        var result=new LinkedHashMap<>(d);
        result.put("dish_id",id);
        result.put("restaurant",r.get("name"));
        result.put("eta_minutes",num(d,"prep_minutes")+travel(p,r));
        return result;
    }
    Map<String,Object> find(Map<String,Object> p,JsonNode a,boolean menu){
        String rid=text(a,"restaurant_id"),q=text(a,"query").toLowerCase();
        if(menu)check(restaurants.containsKey(rid),"Unknown restaurant.");
        List<Map<String,Object>> matches=new ArrayList<>();
        int max=Math.min(num(p,"budget"),a.path("max_price").asInt(Integer.MAX_VALUE));
        for(var r:restaurants.values()){
            if(!rid.isEmpty()&&!rid.equals(r.get("id")) || !p.get("city").equals(r.get("city"))
                || !Boolean.TRUE.equals(r.get("is_open")) || decimal(r,"rating")<a.path("min_rating").asDouble()
                || !r.get("cuisine").toString().toLowerCase().contains(text(a,"cuisine").toLowerCase())
                || !text(a,"city").isEmpty()&&!text(a,"city").equalsIgnoreCase(r.get("city").toString()))continue;
            for(var d:dishes.values()){
                if(!r.get("id").equals(d.get("restaurant_id")) || num(d,"price")>max
                    || num(d,"spice_level")<a.path("min_spice").asInt() || num(d,"spice_level")>a.path("max_spice").asInt(5)
                    || !(d.get("name")+" "+r.get("name")+" "+r.get("cuisine")).toLowerCase().contains(q))continue;
                try{
                    var dish=item((String)d.get("id"),p,a);
                    if(num(dish,"eta_minutes")<=a.path("max_eta").asInt(999))matches.add(dish);
                }catch(IllegalArgumentException ignored){ /* incompatible dish */ }
            }
        }
        matches.sort(Comparator.<Map<String,Object>>comparingDouble(d->-decimal(d,"rating")).thenComparingInt(d->num(d,"price")));
        List<Map<String,Object>> found=new ArrayList<>();
        Set<Object> seen=new HashSet<>();
        for(var d:matches)if(seen.add(d.get("restaurant_id"))){
            var r=new LinkedHashMap<>(restaurants.get(d.get("restaurant_id")));
            r.put("restaurant_id",r.get("id"));
            r.put("eta_minutes",d.get("eta_minutes"));
            r.put("best_match",d);
            found.add(r);
        }
        return Map.of("restaurants",found,"dishes",matches.stream().limit(a.path("limit").asInt(menu?25:30)).toList());
    }
}
