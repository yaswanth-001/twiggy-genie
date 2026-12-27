package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DuplicateKeyException;
import java.util.*;
import static genie.Util.*;

@RestController
@RequestMapping("/api")
class Accounts {
    final JdbcTemplate db;
    final Catalog catalog;
    private final BCryptPasswordEncoder bcrypt=new BCryptPasswordEncoder(11);
    Accounts(JdbcTemplate db,Catalog catalog){this.db=db;this.catalog=catalog;}
    static final Map<String,double[]> cities=Map.of(
        "Bengaluru",new double[]{12.9716,77.5946},"Mumbai",new double[]{19.076,72.8777},
        "Chennai",new double[]{13.0827,80.2707},"Delhi",new double[]{28.6139,77.209},
        "Pune",new double[]{18.5204,73.8567},"Hyderabad",new double[]{17.385,78.4867});

    int budget(String uid){return db.queryForObject("select budget from accounts where id=?",Integer.class,uid);}
    String city(String uid){return db.queryForObject("select city from accounts where id=?",String.class,uid);}
    String user(String header){
        if(header!=null && header.startsWith("Bearer ")){
            var ids=db.queryForList("select uid from sessions where digest=? and expires>?",String.class,digest(header.substring(7)),now());
            if(ids.size()==1)return ids.getFirst();
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
    Map<String,String> session(String uid){
        String token=id()+id();
        db.update("insert into sessions values(?,?,?)",digest(token),uid,now()+86400000L);
        return Map.of("token",token);
    }
    @PostMapping("/eval/token") @Transactional
    public Map<String,String> test(@RequestBody JsonNode p){return create(p,null,null);}
    @PostMapping("/guest") @Transactional
    public Map<String,String> guest(@RequestBody JsonNode p){
        var result=create(p,null,null);
        db.update("insert into guests(uid,confirmed) values(?,false)",user("Bearer "+result.get("token")));
        return result;
    }
    boolean guestAccount(String uid){
        return db.queryForObject("select count(*) from guests where uid=?",Integer.class,uid)>0;
    }
    boolean needsPreferences(String uid){
        return db.queryForObject("select count(*) from guests where uid=? and confirmed=false",Integer.class,uid)>0 ||
            db.queryForObject("select count(*) from pending_food_preferences where uid=?",Integer.class,uid)>0;
    }
    String guestFrom(String header){
        if(header==null)return "";
        try{String uid=user(header);return guestAccount(uid)?uid:"";}catch(ResponseStatusException e){return "";}
    }
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<Map<String,String>> duplicate(){
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
            "code","EMAIL_EXISTS","error","This email is already registered. Enter your existing password to sign in."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String,String>> invalidProfile(IllegalArgumentException ex){
        return ResponseEntity.badRequest().body(Map.of("code","INVALID_PROFILE","error",ex.getMessage()));
    }

    @PostMapping("/signup") @Transactional
    public Map<String,String> signup(@RequestBody JsonNode p,@RequestHeader(value="Authorization",required=false) String h){
        String email=text(p,"email").toLowerCase(), password=p.path("password").asText();
        check(email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") && email.length()<=180,"Enter a valid email.");
        check(password.length()>=8 && password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=72,"Use 8 to 72 bytes for the password.");
        String guest=guestFrom(h);
        if(guest.isEmpty())return create(p,email,bcrypt.encode(password));
        db.queryForMap("select id from accounts where id=? for update",guest);
        check(guestAccount(guest),"Guest session has changed. Sign in instead.");
        String address=text(p,"address");
        check(address.length()<=250,"Use an address of 250 characters or less.");
        if(!address.isBlank())db.update("update accounts set address=? where id=?",address,guest);
        db.update("update accounts set email=?,password_hash=?,revision=revision+1 where id=?",email,bcrypt.encode(password),guest);
        if(needsPreferences(guest))db.update("insert into pending_food_preferences values(?)",guest);
        db.update("delete from guests where uid=?",guest);
        db.update("delete from previews where uid=?",guest);
        db.update("delete from sessions where uid=?",guest);
        return session(guest);
    }
    Map<String,String> create(JsonNode p,String email,String hash){
        String uid=id();
        db.update("insert into accounts(id,email,password_hash,city,address,diet,allergens,budget) values(?,?,?,'','','veg','',500)",uid,email,hash);
        save(uid,p);
        return session(uid);
    }
    @PostMapping("/login") @Transactional
    public Map<String,String> login(@RequestBody JsonNode p,@RequestHeader(value="Authorization",required=false) String h){
        var rows=db.queryForList("select id,password_hash from accounts where email=?",text(p,"email").toLowerCase());
        if(rows.isEmpty() || !bcrypt.matches(p.path("password").asText(),(String)rows.getFirst().get("password_hash")))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Check email and password.");
        String uid=(String)rows.getFirst().get("id");
        String guest=guestFrom(h);
        var result=new LinkedHashMap<>(session(uid));
        if(!guest.isEmpty()){
            db.queryForMap("select id from accounts where id=? for update",guest);
            var target=db.queryForMap("select * from accounts where id=? for update",uid);
            var items=db.queryForList("select dish_id,qty from cart where uid=?",guest);
            if(!items.isEmpty()){
                boolean safe=db.queryForObject("select count(*) from cart where uid=?",Integer.class,uid)==0;
                int total=0;
                try{for(var row:items){
                    var dish=catalog.item(row.get("dish_id").toString(),target,JSON.createObjectNode());
                    total+=num(row,"qty")*num(dish,"price");
                }}catch(IllegalArgumentException e){safe=false;}
                // Existing account preferences are authoritative; never import a less restrictive cart.
                var source=db.queryForMap("select diet,allergens from accounts where id=?",guest);
                safe &= target.get("diet").equals(source.get("diet")) && split(target.get("allergens")).containsAll(split(source.get("allergens")));
                if(safe&&total<=num(target,"budget")){
                    db.update("insert into cart(uid,dish_id,qty) select ?,dish_id,qty from cart where uid=?",uid,guest);
                    db.update("update accounts set revision=revision+1 where id=?",uid);
                    db.update("delete from previews where uid=?",uid);
                    db.update("delete from cart where uid=?",guest);
                    result.put("notice","Your guest basket was transferred.");
                }else result.put("notice","Your saved account basket and preferences were kept. Guest items were not transferred because the baskets or restrictions differ.");
            }
        }
        return result;
    }
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay=3600000)
    void purgeExpired(){db.update("delete from sessions where expires<=?",now());}
    @PostMapping("/logout")
    void logout(@RequestHeader("Authorization") String h){
        user(h);
        db.update("delete from sessions where digest=?",digest(h.substring(7)));
    }
    @GetMapping("/profile")
    Map<String,Object> profile(@RequestHeader("Authorization") String h){
        var p=db.queryForMap("select email,city,address,lat,lng,diet,allergens,budget from accounts where id=?",user(h));
        p.put("allergens",split(p.get("allergens")));
        boolean guest=guestAccount(user(h));
        p.put("guest",guest);
        p.put("memory_enabled",memoryEnabled(user(h)));
        p.put("preferences_confirmed",!needsPreferences(user(h)));
        return p;
    }
    boolean memoryEnabled(String uid){
        return db.queryForObject("select count(*) from preference_memory where uid=?",Integer.class,uid)>0;
    }
    Set<String> favoriteDishIds(String uid){
        if(!memoryEnabled(uid))return Set.of();
        Map<String,Integer> counts=new HashMap<>();
        for(String snapshot:db.queryForList("select snapshot from orders where uid=? and status='DELIVERED' order by created desc limit 25",String.class,uid))
            for(var dish:parse(snapshot))counts.merge(text(dish,"id"),1,Integer::sum);
        return counts.keySet();
    }
    @PutMapping("/preferences/memory") @Transactional
    public Map<String,Object> memory(@RequestHeader("Authorization") String h,@RequestBody JsonNode p){
        String uid=user(h);
        var account=db.queryForMap("select email from accounts where id=? for update",uid);
        check(account.get("email")!=null,"Sign in to enable preference memory.");
        check(p.path("enabled").isBoolean(),"Provide enabled as a boolean.");
        db.update("delete from preference_memory where uid=?",uid);
        if(p.path("enabled").asBoolean())db.update("insert into preference_memory values(?)",uid);
        return Map.of("memory_enabled",memoryEnabled(uid));
    }
    @Transactional
    public Map<String,Object> changeBudget(String bearer,int budget){
        String uid=user(bearer);
        check(budget>=1&&budget<=100000,"Enter a budget from ₹1 to ₹100,000.");
        var account=db.queryForMap("select budget from accounts where id=? for update",uid);
        int subtotal=db.queryForObject("select coalesce(sum(c.qty*d.price),0) from cart c join dishes d on d.id=c.dish_id where c.uid=?",Integer.class,uid);
        check(subtotal<=budget,"Your basket subtotal is ₹"+subtotal+". Remove items before setting a lower budget. Your current budget is unchanged.");
        if(num(account,"budget")!=budget){
            db.update("update accounts set budget=?,revision=revision+1 where id=?",budget,uid);
            db.update("delete from previews where uid=?",uid);
        }
        return profile(bearer);
    }
    @PutMapping("/profile") @Transactional
    public Map<String,Object> update(@RequestHeader("Authorization") String h,@RequestBody JsonNode p){
        String uid=user(h);
        save(uid,p);
        db.update("update guests set confirmed=true where uid=?",uid);
        db.update("delete from pending_food_preferences where uid=?",uid);
        db.update("delete from cart where uid=?",uid);
        db.update("delete from previews where uid=?",uid);
        return profile(h);
    }
    void save(String uid,JsonNode p){
        String city=cities.keySet().stream().filter(c->c.equalsIgnoreCase(text(p,"city"))||
            c.equals("Bengaluru")&&text(p,"city").equalsIgnoreCase("bangalore")).findFirst()
            .orElseThrow(()->new IllegalArgumentException("Select a supported city."));
        String diet=text(p,"diet").toLowerCase().replace("-","");
        check(Set.of("veg","nonveg","eggetarian","jain").contains(diet),"Select a supported diet.");
        String address=text(p,"address");
        if(address.isBlank())address=city+" centre";
        double[] centre=cities.get(city);
        check(p.hasNonNull("lat")==p.hasNonNull("lng"),"Enter both delivery coordinates or leave both blank.");
        if(p.hasNonNull("lat"))check(p.get("lat").isNumber()&&p.get("lng").isNumber(),"Delivery coordinates must be numbers.");
        double lat=p.path("lat").asDouble(centre[0]),lng=p.path("lng").asDouble(centre[1]);
        check(!p.has("budget")||p.get("budget").isIntegralNumber()&&p.get("budget").canConvertToInt(),"Budget must be a whole number.");
        int budget=p.path("budget").asInt(500);
        check(budget>0&&budget<=100000,"Enter a budget from ₹1 to ₹100,000.");
        check(address.length()<=250,"Use an address of 250 characters or less.");
        check(Math.abs(lat-centre[0])<1&&Math.abs(lng-centre[1])<1,"Check the coordinates for your chosen city or leave both blank.");
        db.update("update accounts set city=?,address=?,lat=?,lng=?,diet=?,allergens=?,budget=?,revision=revision+1 where id=?",
            city,address,lat,lng,diet,String.join(",",allergies(p.path("allergens"))),budget,uid);
    }
}
