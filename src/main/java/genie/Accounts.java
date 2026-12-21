package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.util.*;
import static genie.Util.*;

@RestController
@RequestMapping("/api")
class Accounts {
    final JdbcTemplate db;
    private final BCryptPasswordEncoder bcrypt=new BCryptPasswordEncoder(11);
    Accounts(JdbcTemplate db){this.db=db;}
    static final Map<String,double[]> cities=Map.of(
        "Bengaluru",new double[]{12.9716,77.5946},"Mumbai",new double[]{19.076,72.8777},
        "Chennai",new double[]{13.0827,80.2707},"Delhi",new double[]{28.6139,77.209},
        "Pune",new double[]{18.5204,73.8567},"Hyderabad",new double[]{17.385,78.4867});

    int budget(String uid){return db.queryForObject("select budget from accounts where id=?",Integer.class,uid);}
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
    @PostMapping("/signup") @Transactional
    public Map<String,String> signup(@RequestBody JsonNode p){
        String email=text(p,"email").toLowerCase(), password=p.path("password").asText();
        check(email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") && email.length()<=180,"Enter a valid email.");
        check(password.length()>=8 && password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=72,"Use 8 to 72 bytes for the password.");
        return create(p,email,bcrypt.encode(password));
    }
    Map<String,String> create(JsonNode p,String email,String hash){
        String uid=id();
        db.update("insert into accounts(id,email,password_hash,city,address,diet,allergens,budget) values(?,?,?,'','','veg','',500)",uid,email,hash);
        save(uid,p);
        return session(uid);
    }
    @PostMapping("/login")
    Map<String,String> login(@RequestBody JsonNode p){
        var rows=db.queryForList("select id,password_hash from accounts where email=?",text(p,"email").toLowerCase());
        if(rows.isEmpty() || !bcrypt.matches(p.path("password").asText(),(String)rows.getFirst().get("password_hash")))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Check email and password.");
        return session((String)rows.getFirst().get("id"));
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
        return p;
    }
    @PutMapping("/profile") @Transactional
    public Map<String,Object> update(@RequestHeader("Authorization") String h,@RequestBody JsonNode p){
        String uid=user(h);
        save(uid,p);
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
        double lat=p.path("lat").asDouble(centre[0]),lng=p.path("lng").asDouble(centre[1]);
        check(!p.has("budget")||p.get("budget").isIntegralNumber()&&p.get("budget").canConvertToInt(),"Budget must be a whole number.");
        int budget=p.path("budget").asInt(500);
        check(budget>0 && budget<=100000 && address.length()<=250 && Math.abs(lat-centre[0])<1 && Math.abs(lng-centre[1])<1,"Check address, coordinates and budget.");
        db.update("update accounts set city=?,address=?,lat=?,lng=?,diet=?,allergens=?,budget=?,revision=revision+1 where id=?",
            city,address,lat,lng,diet,String.join(",",allergies(p.path("allergens"))),budget,uid);
    }
}
