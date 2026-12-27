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
        var p=db.queryForMap("select id,email,city,address,lat,lng,diet,allergens,budget,revision from accounts where id=? for update",uid);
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
    boolean welcomeEligible(String uid,Map<String,Object> p){
        return p.get("email")!=null && db.queryForObject("select count(*) from orders where uid=?",Integer.class,uid)==0;
    }
    static final Set<String> PROMOTION_CODES=Set.of("FIRST100","MEAL50","PARTNER75","VALUE40","TOP80","REMOVE");
    static boolean partner(Map<String,Object> restaurant){
        return restaurant!=null&&num(restaurant,"price_band")<=2&&decimal(restaurant,"rating")>=4.0;
    }
    static boolean restaurantPromotion(String code,Map<String,Object> restaurant){
        if(restaurant==null)return false;
        return switch(code){
            case "PARTNER75" -> partner(restaurant);
            case "VALUE40" -> num(restaurant,"price_band")<=2;
            case "TOP80" -> decimal(restaurant,"rating")>=4.5;
            default -> false;
        };
    }
    String activePromotion(String uid){
        var codes=db.queryForList("select code from active_promotions where uid=?",String.class,uid);
        if(!codes.isEmpty())return codes.getFirst();
        return db.queryForObject("select count(*) from welcome_coupons where uid=?",Integer.class,uid)>0?"FIRST100":"";
    }
    @Transactional
    public Map<String,Object> offer(String uid,String code){
        check(PROMOTION_CODES.contains(code),"Choose a listed promotion code or REMOVE.");
        var p=db.queryForMap("select * from accounts where id=? for update",uid);
        if(!code.equals("REMOVE")){
            check(p.get("email")!=null,"Register or sign in to redeem offers.");
            if(code.equals("FIRST100"))check(welcomeEligible(uid,p),"FIRST100 is available before your first order.");
            if(Set.of("PARTNER75","VALUE40","TOP80").contains(code)){
                var ids=db.queryForList("select d.restaurant_id from cart c join dishes d on c.dish_id=d.id where c.uid=?",String.class,uid);
                check(!ids.isEmpty()&&restaurantPromotion(code,catalog.restaurants().get(ids.getFirst())),"Choose food from a participating restaurant first.");
            }
        }
        db.update("delete from welcome_coupons where uid=?",uid);
        db.update("delete from active_promotions where uid=?",uid);
        if(!code.equals("REMOVE"))db.update("insert into active_promotions values(?,?)",uid,code);
        invalidate(uid);
        p.put("revision",num(p,"revision")+1);
        return cart(uid,p);
    }
    public List<Map<String,Object>> promotionReport(){
        return db.queryForList("""
            select coalesce(pc.code,'FIRST100') as code,count(*) as redemptions,
            sum(d.amount) as savings,sum(o.total) as net_total
            from order_discounts d join orders o on o.id=d.order_id
            left join order_promotion_codes pc on pc.order_id=o.id
            where o.status<>'CANCELLED' group by coalesce(pc.code,'FIRST100')
            """);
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
        boolean eligible=welcomeEligible(uid,p);
        boolean registered=p.get("email")!=null;
        boolean partnerEligible=registered&&partner(catalog.restaurants().get(restaurant));
        boolean valueEligible=registered&&restaurantPromotion("VALUE40",catalog.restaurants().get(restaurant));
        boolean topEligible=registered&&restaurantPromotion("TOP80",catalog.restaurants().get(restaurant));
        String code=activePromotion(uid);
        boolean applied=switch(code){case "FIRST100" -> eligible;case "MEAL50" -> registered;case "PARTNER75" -> partnerEligible;case "VALUE40" -> valueEligible;case "TOP80" -> topEligible;default -> false;};
        int discount=!applied?0:switch(code){case "FIRST100" -> total>=199?100:0;case "MEAL50" -> total>=349?50:0;case "PARTNER75" -> total>=399?75:0;case "VALUE40" -> total>=249?40:0;case "TOP80" -> total>=449?80:0;default -> 0;};
        result.put("coupon_code",code);
        result.put("partner_eligible",partnerEligible);
        result.put("value_eligible",valueEligible);
        result.put("top_eligible",topEligible);
        result.put("registered",registered);
        result.put("subtotal",total);
        double distance=items.isEmpty()?0:Catalog.distanceKm(p,catalog.restaurants().get(restaurant));
        result.put("delivery_fee",0);
        result.put("free_delivery_eligible",!items.isEmpty()&&(num(result,"subtotal")>=300||distance<15.0));
        result.put("discount",discount);
        result.put("welcome_eligible",eligible);
        result.put("coupon_applied",applied);
        result.put("total",total-discount);
        result.put("eta_minutes",eta);
        result.put("address",p.get("address"));
        result.put("revision",p.get("revision"));
        return result;
    }
    private Map<String,Object> edit(String uid,Map<String,Object> p,JsonNode a){
        String dish=text(a,"dish_id"),mode=a.path("mode").asText("add");
        int qty=a.path("quantity").asInt(1);
        if(a.has("revision"))check(a.get("revision").asInt()==num(p,"revision"),"Cart changed. Review it first.");
        if(mode.equals("clear")){
            db.update("delete from cart where uid=?",uid);
            invalidate(uid);
            p.put("revision",num(p,"revision")+1);
            return cart(uid,p);
        }
        if(!mode.equals("remove")){
            check(db.queryForObject("select count(*) from guests where uid=? and confirmed=false",Integer.class,uid)==0 && db.queryForObject("select count(*) from pending_food_preferences where uid=?",Integer.class,uid)==0,
                "Confirm your dietary preferences and allergens in chat before adding food.");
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
        try{return cart(uid,p);}catch(IllegalArgumentException e){
            if(e.getMessage().startsWith("Cart exceeds"))throw new IllegalArgumentException("That attempted cart update would exceed your ₹"+p.get("budget")+" budget. Your cart is unchanged. Reduce the quantity or choose a less expensive dish.");
            throw e;
        } // Exceptions roll back the entire edit, including replacements.
    }
    public void decline(String uid,String nonce){
        db.update("delete from previews where uid=? and nonce=?",uid,nonce);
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
        c.put("requires_second_confirmation",num(c,"subtotal")>2000);
        return c;
    }
    private Map<String,Object> place(String uid,Map<String,Object> p,JsonNode a){
        check(db.queryForObject("select count(*) from guests where uid=?",Integer.class,uid)==0,"Sign in or register before placing an order. Review a new preview afterward.");
        var rows=db.queryForList("select * from previews where uid=? and nonce=? and revision=? and expires>?",
            uid,text(a,"confirmation_id"),p.get("revision"),now());
        check(rows.size()==1,"Confirmation missing, changed or expired. Preview again.");
        var v=rows.getFirst();
        var c=cart(uid,p);
        String snapshot=json(c.get("items"));
        check(num(v,"total")==num(c,"total")&&snapshot.equals(v.get("snapshot")),"Cart changed. Preview again.");
        if(num(c,"subtotal")>2000 && num(v,"phase")==1){
            String next=id();
            db.update("update previews set phase=2,nonce=? where uid=?",next,uid);
            c.put("confirmation_id",next);
            c.put("requires_second_confirmation",true);
            c.put("status","CONFIRM_AGAIN");
            return c;
        }
        String oid=id();
        db.update("insert into orders values(?,?,?,'PLACED',?,?,?)",oid,uid,now(),c.get("total"),p.get("address"),snapshot);
        if(num(c,"discount")>0){
            db.update("insert into order_discounts values(?,?)",oid,c.get("discount"));
            db.update("insert into order_promotion_codes values(?,?)",oid,c.get("coupon_code"));
        }
        db.update("delete from active_promotions where uid=?",uid);
        db.update("delete from welcome_coupons where uid=?",uid);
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
        addDiscount(result);
        return result;
    }
    public List<Map<String,Object>> history(String uid){
        var rows=db.queryForList("select id,created,status,total,address,snapshot from orders where uid=? order by created desc,id desc limit 25",uid);
        for(var row:rows){
            row.put("order_id",row.remove("id"));
            row.put("items",parse((String)row.remove("snapshot")));
            addDiscount(row);
        }
        return rows;
    }
    void addDiscount(Map<String,Object> order){
        int discount=db.queryForObject("select coalesce(sum(amount),0) from order_discounts where order_id=?",Integer.class,order.get("order_id"));
        order.put("discount",discount);
        var codes=db.queryForList("select code from order_promotion_codes where order_id=?",String.class,order.get("order_id"));
        order.put("coupon_code",discount==0?"":codes.isEmpty()?"FIRST100":codes.getFirst());
        order.put("subtotal",num(order,"total")+discount);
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
