package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.*;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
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
    @Transactional(rollbackFor=Exception.class,isolation=Isolation.READ_COMMITTED)
    public void run(ApplicationArguments args) throws Exception {
        if(incompleteSeed()){
            // Serialize PostgreSQL seeders across JVMs before checking again. The
            // lock is released by the transaction, including on startup failure.
            if(Boolean.TRUE.equals(db.execute((ConnectionCallback<Boolean>) c->
                "PostgreSQL".equals(c.getMetaData().getDatabaseProductName()))))
                db.execute("lock table restaurants in share row exclusive mode");
            if(incompleteSeed())seedMissing();
        }
        for(var r:db.queryForList("select * from restaurants order by id"))restaurants.put((String)r.get("id"),r);
        for(var d:db.queryForList("select * from dishes order by id")){
            d.put("allergens",split(d.get("allergens")));
            dishes.put((String)d.get("id"),d);
        }
        check(restaurants.size()==120 && dishes.size()==3000,"Incomplete seed data.");
    }
    private boolean incompleteSeed(){
        return db.queryForObject("select count(*) from restaurants",Integer.class)!=120
            || db.queryForObject("select count(*) from dishes",Integer.class)!=3000;
    }
    private void seedMissing() throws Exception {
            var dir=Path.of("data/twiggy_genie_v1");
            List<Object[]> batch=new ArrayList<>();
            var existingRestaurants=new HashSet<>(db.queryForList("select id from restaurants",String.class));
            for(var r:JSON.readTree(dir.resolve("restaurants.json").toFile())){
                if(existingRestaurants.contains(text(r,"id")))continue;
                // Only import structured fields. Free-form descriptions never reach tools.
                batch.add(new Object[]{text(r,"id"),text(r,"name"),text(r,"city"),text(r,"cuisine"),
                    r.get("lat").asDouble(),r.get("lng").asDouble(),r.get("rating").asDouble(),
                    text(r,"open_hours"),r.get("is_open").asBoolean(),r.get("price_band").asInt()});
            }
            if(!batch.isEmpty())db.batchUpdate("insert into restaurants values(?,?,?,?,?,?,?,?,?,?)",batch);
            batch.clear();
            var existingDishes=new HashSet<>(db.queryForList("select id from dishes",String.class));
            for(var d:JSON.readTree(dir.resolve("dishes.json").toFile())){
                if(existingDishes.contains(text(d,"id")))continue;
                batch.add(new Object[]{text(d,"id"),text(d,"restaurant_id"),text(d,"name"),text(d,"veg_type"),
                    d.get("jain_friendly").asBoolean(),d.get("spice_level").asInt(),String.join(",",allergies(d.get("allergens"))),
                    d.get("price").asInt(),d.get("prep_minutes").asInt(),d.get("rating").asDouble()});
            }
            if(!batch.isEmpty())db.batchUpdate("insert into dishes values(?,?,?,?,?,?,?,?,?,?)",batch);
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
    static double distanceKm(Map<String,Object> p,Map<String,Object> r){
        double a=Math.toRadians(decimal(p,"lat")),b=Math.toRadians(decimal(r,"lat"));
        double dl=Math.toRadians(decimal(p,"lng")-decimal(r,"lng"));
        double h=Math.pow(Math.sin((a-b)/2),2)+Math.cos(a)*Math.cos(b)*Math.pow(Math.sin(dl/2),2);
        return 2*6371*Math.asin(Math.min(1,Math.sqrt(h)));
    }
    static int travel(Map<String,Object> p,Map<String,Object> r){return (int)Math.ceil(distanceKm(p,r)*60/25);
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
        result.put("cuisine",r.get("cuisine"));
        result.put("eta_minutes",num(d,"prep_minutes")+travel(p,r));
        return result;
    }
    static String searchText(String text){
        return text.toLowerCase(Locale.ROOT).strip().replaceAll("\\bdossas?\\b","dosa")
            .replaceAll("\\bdosas\\b","dosa").replaceAll("\\b(?:idlys?|idlis|idlies|idliy)\\b","idli")
            .replaceAll("\\b(?:biriyanis?|briyanis?|biryanis)\\b","biryani")
            .replaceAll("\\beggs\\b","egg").replaceAll("\\s+"," ");
    }
    String noMatch(Map<String,Object> p,JsonNode a,String q,boolean foodQuery){
        if(q.isBlank()&&!text(a,"cuisine").isBlank()){q=searchText(text(a,"cuisine"));foodQuery=false;}
        
        Set<String> causes=new LinkedHashSet<>();
        boolean local=false, elsewhere=false, dietCompatible=false; Set<String> availableCities=new TreeSet<>();
        for(var d:dishes.values()){
            var r=restaurants.get(d.get("restaurant_id"));
            if(!searchText(d.get("name").toString()).contains(q) && (foodQuery||!searchText(r.get("name").toString()).contains(q)&&!searchText(r.get("cuisine").toString()).contains(q)))continue;
            elsewhere=true;availableCities.add(r.get("city").toString());
            if(!p.get("city").equals(r.get("city")))continue;
            local=true;
            if(!text(a,"restaurant_id").isBlank()&&!text(a,"restaurant_id").equals(r.get("id"))){causes.add("selected restaurant");continue;}
            Set<String> avoid=allergies(a.path("allergens"));avoid.addAll(split(p.get("allergens")));
            Set<String> conflicts=new TreeSet<>(avoid);conflicts.retainAll((Collection<?>)d.get("allergens"));
            if("egg".equals(d.get("veg_type"))&&avoid.contains("egg"))conflicts.add("egg");
            if(!conflicts.isEmpty())causes.add("allergen restriction ("+String.join(", ",conflicts)+")");
            if(!diet((String)p.get("diet"),d)||!diet(text(a,"diet"),d)||a.path("veg").asBoolean()&&!diet("veg",d))causes.add("dietary preference");else dietCompatible=true;
            if(!Boolean.TRUE.equals(r.get("is_open")))causes.add("restaurant closed");
            if(num(d,"price")>Math.min(num(p,"budget"),a.path("max_price").asInt(Integer.MAX_VALUE)))causes.add("price limit");
            if(num(d,"prep_minutes")+travel(p,r)>a.path("max_eta").asInt(999))causes.add("delivery time limit");
            if(num(d,"spice_level")<a.path("min_spice").asInt()||num(d,"spice_level")>a.path("max_spice").asInt(5))causes.add("spice preference");
            if(decimal(r,"rating")<a.path("min_rating").asDouble())causes.add("rating filter");
            if(!r.get("cuisine").toString().toLowerCase().contains(text(a,"cuisine").toLowerCase()))causes.add("cuisine filter");
        }
        if(!local)return elsewhere?"Not listed in "+p.get("city")+". The supplied catalogue lists it in "+String.join(", ",availableCities)+" (not deliverable to your current city).":"Not listed in the supplied catalogue.";
        String dietExplanation=!dietCompatible&&causes.contains("dietary preference")?" Your saved diet is "+switch((String)p.get("diet")){case "veg"->"vegetarian";case "jain"->"Jain";case "eggetarian"->"eggetarian";default->"non-vegetarian";}+"; I cannot change it automatically.":"";
        return causes.isEmpty()?"No dishes match the selected filters.":"Catalogue matches are excluded by: "+String.join("; ",causes)+"."+dietExplanation;
    }
    static int dishRank(String title,String q){
        String base=title.replaceFirst("\\s*\\([^)]*\\)$","").strip();
        return base.equals(q)?0:base.startsWith(q+" ")?1:2;
    }
    Map<String,Object> find(Map<String,Object> p,JsonNode a,boolean menu){
        String rid=text(a,"restaurant_id"),q=searchText(text(a,"query"));
        // A known dish name always searches dish titles, even when the same word appears in a restaurant name.
        boolean foodQuery=!q.isBlank()&&dishes.values().stream().anyMatch(d->searchText(d.get("name").toString()).contains(q));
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
                    || !(q.isEmpty() || searchText(d.get("name").toString()).contains(q)
                        || !foodQuery && (searchText(r.get("name").toString()).contains(q)
                            || searchText(r.get("cuisine").toString()).contains(q))))continue;
                try{
                    var dish=item((String)d.get("id"),p,a);
                    if(num(dish,"eta_minutes")<=a.path("max_eta").asInt(999))matches.add(dish);
                }catch(IllegalArgumentException ignored){ /* incompatible dish */ }
            }
        }
        matches.sort(Comparator.<Map<String,Object>>comparingInt(d->foodQuery?dishRank(searchText(d.get("name").toString()),q):0).thenComparingDouble(d->-decimal(d,"rating")).thenComparingInt(d->num(d,"price")));
        List<Map<String,Object>> found=new ArrayList<>();
        Set<Object> seen=new HashSet<>();
        for(var d:matches)if(seen.add(d.get("restaurant_id"))){
            var r=new LinkedHashMap<>(restaurants.get(d.get("restaurant_id")));
            r.put("restaurant_id",r.get("id"));
            r.put("eta_minutes",d.get("eta_minutes"));
            r.put("best_match",d);
            r.put("partner_offer",Commerce.partner(r));
            r.put("value_offer",Commerce.restaurantPromotion("VALUE40",r));
            r.put("top_offer",Commerce.restaurantPromotion("TOP80",r));
            r.put("min_price",matches.stream().filter(item->r.get("id").equals(item.get("restaurant_id"))).mapToInt(item->num(item,"price")).min().orElse(num(d,"price")));
            found.add(r);
        }
        return Map.of("restaurants",found,"dishes",matches.stream().limit(a.path("limit").asInt(menu?25:30)).toList(),
            "no_match_reason",matches.isEmpty()?noMatch(p,a,q,foodQuery):"");
    }
}
