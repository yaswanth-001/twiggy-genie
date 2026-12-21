package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;
import static genie.Util.*;

@Service
class Commerce {
    final JdbcTemplate db;
    final Catalog catalog;
    Commerce(JdbcTemplate db,Catalog catalog){this.db=db;this.catalog=catalog;}

    @Transactional
    public Map<String,Object> call(String uid,String tool,JsonNode a){
        Schemas.validate(tool,a);
        var p=db.queryForMap("select id,city,address,lat,lng,diet,allergens,budget,revision from accounts where id=? for update",uid);
        return switch(tool){
            case "search_restaurants","get_menu" -> catalog.find(p,a,tool.equals("get_menu"));
            case "view_cart" -> cart(uid,p);
            case "add_to_cart" -> edit(uid,p,a);
            case "preview_order" -> preview(uid,p);
            case "place_order" -> place(uid,p,a);
            case "track_order","cancel_order" -> order(uid,text(a,"order_id"),tool.equals("cancel_order"));
            default -> throw new IllegalArgumentException("Unknown tool.");
        };
    }
    private Map<String,Object> cart(String uid,Map<String,Object> p){
        List<Map<String,Object>> items=new ArrayList<>();
        int total=0,eta=0;
        String restaurant="";
        for(var row:db.queryForList("select dish_id,qty from cart where uid=? order by dish_id",uid)){
            var d=catalog.item((String)row.get("dish_id"),p,JSON.createObjectNode());
            check(restaurant.isEmpty() || restaurant.equals(d.get("restaurant_id")),"Choose one restaurant per order.");
            restaurant=(String)d.get("restaurant_id");
            int qty=num(row,"qty");
            d.put("quantity",qty);
            items.add(d);
            total+=qty*num(d,"price");
            eta=Math.max(eta,num(d,"eta_minutes"));
        }
        check(total<=num(p,"budget"),"Cart exceeds your ₹"+p.get("budget")+" budget. Reduce quantity or update your profile.");
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("items",items);
        result.put("total",total);
        result.put("eta_minutes",eta);
        result.put("address",p.get("address"));
        result.put("revision",p.get("revision"));
        return result;
    }
    private Map<String,Object> edit(String uid,Map<String,Object> p,JsonNode a){
        String dish=text(a,"dish_id"),mode=a.path("mode").asText("add");
        int qty=a.path("quantity").asInt(1);
        if(a.has("revision"))check(a.get("revision").asInt()==num(p,"revision"),"Cart changed. Review it first.");
        if(!mode.equals("remove")){
            var d=catalog.item(dish,p,a);
            check(!a.has("restaurant_id") || d.get("restaurant_id").equals(text(a,"restaurant_id")),"Restaurant mismatch.");
        }
        if(mode.equals("replace")){
            check(db.update("delete from cart where uid=? and dish_id=?",uid,text(a,"replace_id"))==1,"Original item missing.");
        }
        int old=db.queryForObject("select coalesce(sum(qty),0) from cart where uid=? and dish_id=?",Integer.class,uid,dish);
        if(mode.equals("remove"))check(old>0,"Item missing.");
        if(mode.equals("add")||mode.equals("replace"))qty+=old;
        check(qty<=100,"Maximum 100 servings.");
        db.update("delete from cart where uid=? and dish_id=?",uid,dish);
        if(!mode.equals("remove"))db.update("insert into cart values(?,?,?)",uid,dish,qty);
        invalidate(uid);
        p.put("revision",num(p,"revision")+1);
        return cart(uid,p); // Exceptions roll back the entire edit, including replacements.
    }
    void invalidate(String uid){
        db.update("update accounts set revision=revision+1 where id=?",uid);
        db.update("delete from previews where uid=?",uid);
    }
    private Map<String,Object> preview(String uid,Map<String,Object> p){
        var c=cart(uid,p);
        check(num(c,"total")>0,"Your cart is empty.");
        String nonce=id();
        long expires=now()+300000;
        db.update("delete from previews where uid=?",uid);
        db.update("insert into previews values(?,?,?,?,?,?,?)",uid,nonce,p.get("revision"),expires,1,c.get("total"),json(c.get("items")));
        c.put("confirmation_id",nonce);
        c.put("expires_at",expires);
        c.put("requires_second_confirmation",num(c,"total")>2000);
        return c;
    }
    private Map<String,Object> place(String uid,Map<String,Object> p,JsonNode a){
        var rows=db.queryForList("select * from previews where uid=? and nonce=? and revision=? and expires>?",
            uid,text(a,"confirmation_id"),p.get("revision"),now());
        check(rows.size()==1,"Confirmation missing, changed or expired. Preview again.");
        var v=rows.getFirst();
        var c=cart(uid,p);
        String snapshot=json(c.get("items"));
        check(num(v,"total")==num(c,"total")&&snapshot.equals(v.get("snapshot")),"Cart changed. Preview again.");
        if(num(c,"total")>2000 && num(v,"phase")==1){
            String next=id();
            db.update("update previews set phase=2,nonce=? where uid=?",next,uid);
            c.put("confirmation_id",next);
            c.put("requires_second_confirmation",true);
            c.put("status","CONFIRM_AGAIN");
            return c;
        }
        String oid=id();
        db.update("insert into orders values(?,?,?,'PLACED',?,?,?)",oid,uid,now(),c.get("total"),p.get("address"),snapshot);
        db.update("delete from cart where uid=?",uid);
        invalidate(uid);
        return order(uid,oid,false);
    }
    Map<String,Object> order(String uid,String oid,boolean cancel){
        if(oid.isBlank()){
            check(!cancel,"Provide the order ID.");
            var ids=db.queryForList("select id from orders where uid=? order by created desc limit 1",String.class,uid);
            check(!ids.isEmpty(),"No orders yet.");
            oid=ids.getFirst();
        }
        if(cancel)check(db.update("update orders set status='CANCELLED' where id=? and uid=? and status in ('PLACED','ACCEPTED')",oid,uid)==1,
            "Order unavailable for cancellation.");
        var rows=db.queryForList("select id,created,status,total,address,snapshot from orders where id=? and uid=?",oid,uid);
        check(!rows.isEmpty(),"Order unavailable.");
        var result=rows.getFirst();
        result.put("order_id",result.remove("id"));
        result.put("items",parse((String)result.remove("snapshot")));
        return result;
    }
    @Scheduled(fixedDelay=1000)
    void advance(){
        long t=now();
        db.update("""
            update orders set status=case
            when created<=? then 'DELIVERED'
            when created<=? then 'OUT_FOR_DELIVERY'
            when created<=? then 'PREPARING'
            when created<=? then 'ACCEPTED' else 'PLACED' end
            where status not in ('CANCELLED','DELIVERED') and created<=?
            """,t-90000,t-60000,t-30000,t-10000,t-10000);
    }
}
