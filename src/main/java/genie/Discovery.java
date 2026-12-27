package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;
import static genie.Util.*;

@RestController
@RequestMapping("/api/discovery")
class Discovery {
    final Accounts accounts;
    final Catalog catalog;
    final JdbcTemplate db;
    static final ZoneId INDIA=ZoneId.of("Asia/Kolkata");
    Discovery(Accounts a,Catalog c,JdbcTemplate db){accounts=a;catalog=c;this.db=db;}
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> invalid(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("error",e.getMessage()));}
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> duplicate(){return ResponseEntity.status(409).body(Map.of("error","This request has already been saved."));}
    Map<String,Object> profile(String uid){return db.queryForMap("select id,city,lat,lng,diet,allergens,budget,email from accounts where id=?",uid);}
    Map<String,Object> restaurant(String rid,Map<String,Object> p){
        var r=catalog.restaurants().get(rid);
        check(r!=null&&r.get("city").equals(p.get("city")),"Restaurant is not in your selected city.");
        return r;
    }
    List<Map<String,Object>> dishes(String rid){return catalog.dishes().values().stream().filter(d->rid.equals(d.get("restaurant_id"))).toList();}
    static double distance(Map<String,Object> p,Map<String,Object> r) {
        double a=Math.toRadians(decimal(p,"lat")),b=Math.toRadians(decimal(r,"lat"));
        double dl=Math.toRadians(decimal(p,"lng")-decimal(r,"lng"));
        double h=Math.pow(Math.sin((a-b)/2),2)+Math.cos(a)*Math.cos(b)*Math.pow(Math.sin(dl/2),2);
        return Math.round(2*6371*Math.asin(Math.min(1,Math.sqrt(h)))*10)/10.0;
    }
    Map<String,Object> card(Map<String,Object> p,Map<String,Object> r){
        String rid=(String)r.get("id");
        var menu=dishes(rid);
        var safe=menu.stream().filter(d->{try{return num(d,"price")<=num(p,"budget")&&catalog.item((String)d.get("id"),p,JSON.createObjectNode())!=null;}catch(IllegalArgumentException e){return false;}}).toList();
        var out=new LinkedHashMap<>(r);
        out.put("distance_km",distance(p,r));out.put("pure_veg",menu.stream().allMatch(d->"veg".equals(d.get("veg_type"))));
        out.put("dish_names",menu.stream().map(d->d.get("name")).toList());
        out.put("eligible_names",safe.stream().map(d->d.get("name")).toList());
        out.put("dish_count",menu.size());out.put("eligible_dishes",safe.size());
        out.put("min_price",menu.stream().mapToInt(d->num(d,"price")).min().orElse(0));
        out.put("max_price",menu.stream().mapToInt(d->num(d,"price")).max().orElse(0));
        out.put("eta_minutes",safe.stream().mapToInt(d->num(d,"prep_minutes")+Catalog.travel(p,r)).min().orElse(0));
        out.put("partner_offer",Commerce.partner(r));out.put("value_offer",Commerce.restaurantPromotion("VALUE40",r));out.put("top_offer",Commerce.restaurantPromotion("TOP80",r));
        return out;
    }
    @GetMapping("/directory")
    Map<String,Object> directory(@RequestHeader("Authorization") String h){
        var p=profile(accounts.user(h));List<Map<String,Object>> cards=new ArrayList<>();
        Set<String> names=new TreeSet<>();
        for(var r:catalog.restaurants().values())if(r.get("city").equals(p.get("city"))){
            cards.add(card(p,r));for(var d:dishes((String)r.get("id")))names.add(((String)d.get("name")).replaceFirst("\\s*\\([^)]*\\)$",""));
        }
        return Map.of("restaurants",cards,"dish_names",names);
    }
    @GetMapping("/restaurants/{rid}")
    Map<String,Object> details(@RequestHeader("Authorization") String h,@PathVariable String rid){
        String uid=accounts.user(h);var p=profile(uid);var r=restaurant(rid,p);
        var related=catalog.restaurants().values().stream().filter(x->!rid.equals(x.get("id"))&&r.get("cuisine").equals(x.get("cuisine"))&&p.get("city").equals(x.get("city"))).limit(4).map(x->Map.of("id",x.get("id"),"name",x.get("name"),"rating",x.get("rating"))).toList();
        var reviewRows=db.queryForList("select rating,body,created from restaurant_reviews where restaurant_id=? order by created desc limit 30",rid);
        var allowed=new ArrayList<Map<String,Object>>();
        for(var o:db.queryForList("select id,snapshot from orders where uid=? and status='DELIVERED' order by created desc limit 25",uid)){
            var item=parse((String)o.get("snapshot")).path(0);
            if(rid.equals(text(item,"restaurant_id"))&&db.queryForObject("select count(*) from restaurant_reviews where order_id=?",Integer.class,o.get("id"))==0)
                allowed.add(Map.of("id",o.get("id")));
        }
        return Map.of("restaurant",card(p,r),"similar",related,"reviews",reviewRows,"reviewable_orders",allowed);
    }
    @GetMapping("/favorites")
    List<String> favorites(@RequestHeader("Authorization") String h){return db.queryForList("select restaurant_id from restaurant_favorites where uid=? order by restaurant_id",String.class,accounts.user(h));}
    @PutMapping("/favorites/{rid}") @Transactional
    List<String> favorite(@RequestHeader("Authorization") String h,@PathVariable String rid,@RequestBody JsonNode body){
        String uid=accounts.user(h);db.queryForMap("select id from accounts where id=? for update",uid);
        restaurant(rid,profile(uid));check(body.path("saved").isBoolean(),"Choose save or remove.");
        db.update("delete from restaurant_favorites where uid=? and restaurant_id=?",uid,rid);
        if(body.path("saved").asBoolean())db.update("insert into restaurant_favorites values(?,?)",uid,rid);
        return favorites(h);
    }
    @PostMapping("/restaurants/{rid}/reviews") @Transactional
    Map<String,Object> review(@RequestHeader("Authorization") String h,@PathVariable String rid,@RequestBody JsonNode body){
        String uid=accounts.user(h);var p=profile(uid);restaurant(rid,p);
        check(p.get("email")!=null,"Sign in to write a review.");
        String oid=text(body,"order_id"),review=text(body,"body");
        check(body.path("rating").isIntegralNumber()&&body.path("rating").asInt()>=1&&body.path("rating").asInt()<=5,"Choose a rating from 1 to 5.");
        check(review.length()>=3&&review.length()<=500,"Write 3 to 500 characters.");
        var rows=db.queryForList("select snapshot from orders where id=? and uid=? and status='DELIVERED'",oid,uid);
        check(!rows.isEmpty()&&rid.equals(text(parse((String)rows.getFirst().get("snapshot")).path(0),"restaurant_id")),"A delivered order from this restaurant is required.");
        db.update("insert into restaurant_reviews values(?,?,?,?,?,?)",id(),rid,oid,body.path("rating").asInt(),review,now());
        return details(h,rid);
    }
    static LocalDate date(String value){
        try{var d=LocalDate.parse(value);var today=LocalDate.now(INDIA);check(!d.isBefore(today)&&!d.isAfter(today.plusDays(14)),"Choose a date in the next 14 days.");return d;}
        catch(java.time.format.DateTimeParseException e){throw new IllegalArgumentException("Choose a valid date.");}
    }
    static List<String> hours(String meal){return switch(meal){case "Lunch"->List.of("12:00","12:30","13:00","13:30","14:00");case "Dinner"->List.of("18:00","18:30","19:00","19:30","20:00","20:30");default->throw new IllegalArgumentException("Choose Lunch or Dinner.");};}
    static boolean withinHours(Map<String,Object> r,String slot){
        var a=r.get("open_hours").toString().split("-");
        if(a.length!=2)return false;
        try{var t=LocalTime.parse(slot);var open=LocalTime.parse(a[0]);var close=LocalTime.parse(a[1]);return !t.isBefore(open)&&t.isBefore(close);}catch(Exception e){return false;}
    }
    int seats(String rid,String day,String slot){return db.queryForObject("select coalesce(sum(party),0) from reservations where restaurant_id=? and day_text=? and slot_text=? and state='BOOKED'",Integer.class,rid,day,slot);}
    @GetMapping("/restaurants/{rid}/slots")
    Map<String,Object> slots(@RequestHeader("Authorization") String h,@PathVariable String rid,@RequestParam String day,@RequestParam int party,@RequestParam String meal){
        var p=profile(accounts.user(h));var r=restaurant(rid,p);var d=date(day);
        check(party>=1&&party<=8,"Choose 1 to 8 guests.");
        var rows=new ArrayList<Map<String,Object>>();
        for(String s:hours(meal)){
            boolean future=d.atTime(LocalTime.parse(s)).atZone(INDIA).isAfter(ZonedDateTime.now(INDIA));
            boolean available=future&&withinHours(r,s)&&Boolean.TRUE.equals(r.get("is_open"))&&seats(rid,day,s)+party<=12;
            rows.add(Map.of("time",s,"available",available));
        }
        return Map.of("slots",rows,"simulated",true);
    }
    @PostMapping("/restaurants/{rid}/reservations") @Transactional
    Map<String,Object> reserve(@RequestHeader("Authorization") String h,@PathVariable String rid,@RequestBody JsonNode body){
        String uid=accounts.user(h);var p=profile(uid);restaurant(rid,p);
        check(p.get("email")!=null,"Sign in to reserve a table.");
        check(body.path("party").isIntegralNumber()&&body.path("confirmed").asBoolean(false),"Confirm the simulated booking.");
        String day=text(body,"day"),meal=text(body,"meal"),slot=text(body,"time");int party=body.path("party").asInt();
        db.queryForMap("select id from restaurants where id=? for update",rid);
        var options=(List<?>)slots(h,rid,day,party,meal).get("slots");
        check(options.stream().anyMatch(o->o instanceof Map<?,?> m&&slot.equals(m.get("time"))&&Boolean.TRUE.equals(m.get("available"))),"That time is no longer available.");
        check(db.queryForObject("select count(*) from reservations where uid=? and restaurant_id=? and day_text=? and slot_text=? and state='BOOKED'",Integer.class,uid,rid,day,slot)==0,"You already have a booking for that slot.");
        String bid=id();db.update("insert into reservations values(?,?,?,?,?,?,?,?)",bid,uid,rid,day,slot,party,"BOOKED",now());
        return Map.of("id",bid,"simulated",true,"state","BOOKED");
    }
    @GetMapping("/reservations")
    List<Map<String,Object>> bookings(@RequestHeader("Authorization") String h){
        return db.queryForList("select b.id,b.day_text,b.slot_text,b.party,b.state,r.name from reservations b join restaurants r on r.id=b.restaurant_id where b.uid=? order by b.created desc limit 30",accounts.user(h));
    }
    @PostMapping("/reservations/{bid}/cancel") @Transactional
    Map<String,Object> cancel(@RequestHeader("Authorization") String h,@PathVariable String bid){
        String uid=accounts.user(h);
        check(db.update("update reservations set state='CANCELLED' where id=? and uid=? and state='BOOKED'",bid,uid)==1,"No active booking found.");
        return Map.of("id",bid,"state","CANCELLED","simulated",true);
    }
}
