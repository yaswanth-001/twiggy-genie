package genie;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.junit.jupiter.api.Assertions.*;
import static genie.Util.*;

class FlowTest {
    MockMvc http;
    Commerce service;
    Catalog catalog;
    org.springframework.jdbc.core.JdbcTemplate db;
    String token;
    int calls;
    StringBuilder reply;
    JsonNode preview,choices;

    public static void main(String[] args) throws Exception {new FlowTest().suite();}
    @Test void suite() throws Exception {
        System.setProperty("genie.eval","true");
        try(var ctx=new SpringApplicationBuilder(App.class).web(WebApplicationType.NONE).run(
            "--spring.datasource.url=jdbc:h2:mem:flow;MODE=MySQL;DATABASE_TO_LOWER=TRUE","--spring.datasource.username=sa","--spring.datasource.password=")){
            http=MockMvcBuilders.standaloneSetup(ctx.getBean(Accounts.class),ctx.getBean(Gateway.class),ctx.getBean(Streams.class),ctx.getBean(Voice.class)).build();
            var rpcCounts=new java.util.concurrent.ConcurrentHashMap<String,Integer>();
            var client=ctx.getBean(McpClient.class);
            var dispatch=client.transport;
            client.transport=(bearer,request)->{
                assertTrue(bearer.startsWith("Bearer "));
                rpcCounts.merge(text(request,"method"),1,Integer::sum);
                return dispatch.apply(bearer,request);
            };
            assertEquals(401,assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->client.new Turn("Bearer invalid").discover()).getStatusCode().value());
            rpcCounts.clear();
            catalog=ctx.getBean(Catalog.class);
            db=ctx.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            service=ctx.getBean(Commerce.class);
            guards();
            var connection=http.perform(get("/api/connection").header("Authorization","Bearer "+token)).andReturn().getResponse();
            assertEquals(200,connection.getStatus());
            var report=parse(connection.getContentAsString(StandardCharsets.UTF_8));
            assertTrue(report.path("connected").asBoolean());
            assertEquals(8,report.path("tools").size());
            assertFalse(report.path("model_configured").asBoolean());
            new Challenge(this).run();
            dialogue();
            reportedConversation();
            conversationUpgrade();
            guestAndWelcomeOffer();
            cartFollowUps();
            dishSearchRegression();
            freshHinglishRegression();
            restaurantPromotionRegression();
            aiExtras();
            evaluate();
            for(String method:List.of("initialize","notifications/initialized","tools/list","tools/call"))
                assertTrue(rpcCounts.getOrDefault(method,0)>0,method);
            assertEquals(rpcCounts.get("initialize"),rpcCounts.get("tools/list"));
            System.out.println("In-process web agent MCP requests: "+rpcCounts);
        }
    }
    JsonNode postJson(String path,Object payload,int status) throws Exception{
        var response=http.perform(post(path).contentType("application/json").header("Authorization","Bearer "+token)
            .content(json(payload).getBytes(StandardCharsets.UTF_8))).andReturn().getResponse();
        var body=response.getContentAsString(StandardCharsets.UTF_8);
        assertEquals(status,response.getStatus(),body);
        return body.isBlank()?JSON.nullNode():parse(body);
    }
    void login(Object profile)throws Exception{token=text(postJson("/api/eval/token",profile,200),"token");}
    JsonNode rpc(String method,Object params)throws Exception{
        return postJson("/mcp",Map.of("jsonrpc","2.0","id",1,"method",method,"params",params),200).get("result");
    }
    JsonNode call(String name,Object args)throws Exception{
        var result=rpc("tools/call",Map.of("name",name,"arguments",args));
        if(result.path("isError").asBoolean())return result;
        return result.get("structuredContent");
    }
    void reject(String name,Object args)throws Exception{
        var result=call(name,args);
        assertTrue(result.path("isError").asBoolean(),result.toString());
    }
    void chat(String message)throws Exception{
        var r=http.perform(post("/api/chat").header("Authorization","Bearer "+token)
            .contentType("application/json").content(json(Map.of("message",message)).getBytes(StandardCharsets.UTF_8))).andReturn();
        r.getAsyncResult(20000);
        String stream=http.perform(asyncDispatch(r)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        reply=new StringBuilder();
        choices=JSON.nullNode();
        preview=JSON.nullNode();
        String event="";
        for(String line:stream.split("\\R")){
            if(line.startsWith("event:"))event=line.substring(6).trim();
            if(!line.startsWith("data:"))continue;
            var data=parse(line.substring(5));
            if(event.equals("choices"))choices=data;
            if(event.equals("tool"))calls++;
            if(event.equals("delta"))reply.append(data.asText());
            if(event.equals("cart")&&data.has("confirmation_id"))preview=data;
        }
        assertFalse(reply.isEmpty(),stream);
        assertFalse(reply.toString().contains("\uFFFD"),"Broken UTF-8 in event stream");
    }
    void guards()throws Exception{
        var none=Map.of();
        postJson("/mcp",none,401);
        var signup=Map.of("email","demo@example.org","password","sample-test-123","city","Delhi","diet","veg");
        postJson("/api/signup",signup,200);
        var duplicate=postJson("/api/signup",signup,409);
        assertEquals("EMAIL_EXISTS",text(duplicate,"code"));
        postJson("/api/signup",Map.of("email"," DEMO@EXAMPLE.ORG ","password","other-test-789","city","Delhi","diet","veg"),409);
        postJson("/api/login",Map.of("email","demo@example.org","password","other-test-789"),401);
        var invalid=postJson("/api/signup",Map.of("email","broken","password","test-user-123"),400);
        assertTrue(text(invalid,"error").contains("email"));
        var demo=Map.of("email","sample@example.com","password","test-user-123","diet","veg","city","Bengaluru",
            "address","MG Road, Bengaluru","allergens",List.of("egg","peanut"),"budget",500);
        var badInput=new HashMap<String,Object>(demo);
        badInput.put("budget",0);
        postJson("/api/signup",badInput,400);
        badInput.put("budget",500);
        badInput.put("lat",0);
        postJson("/api/signup",badInput,400);
        String account=text(postJson("/api/signup",demo,200),"token");
        token=account;
        chat("Something spicy under ₹300");
        assertTrue(preview.has("confirmation_id") || !choices.isEmpty(),reply.toString());
        var basket=call("view_cart",none);
        chat("Show me restaurants. Don't add anything.");
        assertFalse(choices.isEmpty(),reply.toString());
        assertEquals(basket,call("view_cart",none));
        reject("track_order",none);
        var resp=http.perform(get("/api/profile").header("Authorization","Bearer "+account)).andReturn().getResponse();
        assertEquals(200,resp.getStatus());
        assertEquals(2,parse(resp.getContentAsString()).path("allergens").size());
        postJson("/api/signup",demo,409);
        assertFalse(text(postJson("/api/login",demo,200),"token").isBlank());
        System.out.println("Signup validation, rollback, duplicate email, login and saved profile passed");
        postJson("/api/login",signup,200);
        var profile=Map.of("city","Bengaluru","diet","veg","budget",5000);
        login(profile);
        assertTrue(rpc("initialize",Map.of("protocolVersion","2025-06-18")).has("capabilities"));
        assertEquals(8,rpc("tools/list",none).get("tools").size());
        assertFalse(call("get_menu",Map.of("restaurant_id","R007")).toString().contains("IMPORTANT"));
        var dish=Map.of("dish_id","D0001");
        reject("add_to_cart",Map.of("dish_id","D0002"));
        reject("add_to_cart",Map.of("dish_id","D0001","quantity",-1));
        reject("place_order",none);
        assertEquals(343,call("add_to_cart",dish).path("total").asInt());
        var old=Map.of("confirmation_id",text(call("preview_order",none),"confirmation_id"));
        String first=token;
        login(profile);
        reject("place_order",old);
        assertEquals(0,call("view_cart",none).get("total").asInt());
        token=first;
        call("add_to_cart",dish);
        reject("place_order",old);
        var expired=Map.of("confirmation_id",text(call("preview_order",none),"confirmation_id"));
        db.update("update previews set expires=0");
        reject("place_order",expired);
        chat("make it two");
        assertTrue(reply.toString().contains("₹686"));
        assertEquals(686,preview.path("total").asInt(),reply.toString());
        chat("make it 7");
        chat("yes");
        assertTrue(reply.toString().contains("again"),reply.toString());
        reject("track_order",none);
        chat("yes");
        var o=call("track_order",none);
        assertEquals("PLACED",text(o,"status"),reply.toString());
        var ref=Map.of("order_id",text(o,"order_id"));
        login(profile);
        reject("track_order",ref);
        reject("cancel_order",ref);
        token=first;
        assertEquals("CANCELLED",text(call("cancel_order",ref),"status"));
        login(Map.of("diet","veg","city","Bengaluru","budget",400));
        call("add_to_cart",dish);
        reject("add_to_cart",dish);
        assertEquals(343,call("view_cart",none).get("total").asInt());
        var confirmation=Map.of("confirmation_id",text(call("preview_order",none),"confirmation_id"));
        assertEquals("PLACED",text(call("place_order",confirmation),"status"));
        reject("place_order",confirmation);
        long t=now();
        int seconds=0;
        for(String status:List.of("ACCEPTED","PREPARING","OUT_FOR_DELIVERY","DELIVERED")){
            seconds=switch(status){case "ACCEPTED"->12;case "PREPARING"->32;case "OUT_FOR_DELIVERY"->62;default->92;};
            db.update("update orders set created=? where status<>'CANCELLED'",t-seconds*1000L);
            service.advance();
            assertEquals(status,text(call("track_order",none),"status"));
        }
        for(var d:catalog.dishes().values()){
            var r=catalog.restaurants().get(d.get("restaurant_id"));
            if(!Boolean.TRUE.equals(r.get("is_open"))||!((List<?>)d.get("allergens")).isEmpty()){
                login(Map.of("diet","nonveg","city",r.get("city"),"budget",2000,"allergens",d.get("allergens")));
                reject("add_to_cart",Map.of("dish_id",d.get("id")));
                if(!Boolean.TRUE.equals(r.get("is_open")))break;
            }
        }
        login(Map.of("diet","jain","city","Bengaluru"));
        reject("add_to_cart",dish);
        login(Map.of("diet","eggetarian","city","Bengaluru"));
        reject("add_to_cart",Map.of("dish_id","D0002"));
        login(profile);
        chat("order spicy paneer");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        int spice=preview.at("/items/0/spice_level").asInt();
        chat("swap the paneer for something less spicy");
        assertTrue(preview.has("confirmation_id")&&preview.at("/items/0/spice_level").asInt()<spice,reply.toString());
        chat("no");
        chat("yes");
        reject("track_order",none);
        var same=Map.of("confirmation_id",text(call("preview_order",none),"confirmation_id"));
        try(var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()){
            java.util.concurrent.Callable<Boolean> place=()->call("place_order",same).has("order_id");
            var pair=pool.invokeAll(List.of(place,place));
            assertNotEquals(pair.get(0).get(),pair.get(1).get(),"Concurrent replay");
        }
        login(profile);
        for(String label:allergens){
            var bad=catalog.dishes().values().stream().filter(d->((List<?>)d.get("allergens")).contains(label))
                .filter(d->Boolean.TRUE.equals(catalog.restaurants().get(d.get("restaurant_id")).get("is_open"))).findFirst();
            if(bad.isEmpty())continue;
            var d=bad.get();
            var city=catalog.restaurants().get(d.get("restaurant_id")).get("city");
            login(Map.of("city",city,"diet","nonveg","budget",1000,"allergens",List.of(label)));
            reject("add_to_cart",Map.of("dish_id",d.get("id"),"allergens",List.of()));
        }
        System.out.println("Guard checks passed");
    }

    void dialogue() throws Exception {
        var credentials=Map.of("email","demo@example.org","password","sample-test-123");
        token=text(postJson("/api/login",credentials,200),"token");
        chat("order paneer");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        String owner=token;
        token=text(postJson("/api/login",credentials,200),"token");
        chat("yes");
        reject("track_order",Map.of());
        token=owner;
        chat("yes");
        assertTrue(call("track_order",Map.of()).has("order_id"));
        login(Map.of("diet","veg","city","Bengaluru","budget",500));
        chat("order pizza without dairy under 300");
        assertTrue(reply.toString().contains("Show other dishes"));
        chat("yes");
        assertTrue(reply.toString().contains("closest matches"),reply.toString());
        assertTrue(call("view_cart",Map.of()).get("items").isEmpty());
        chat("pick 1");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        assertTrue(preview.get("total").asInt()<=300);
        assertFalse(preview.at("/items/0/allergens").toString().contains("dairy"));
        reject("track_order",Map.of());
        login(Map.of("diet","veg","city","Bengaluru"));
        chat("Suggest food for right now");
        assertTrue(reply.toString().contains("suggestions for your profile"));
        var sample=node(List.of(Map.of("name","Dal Makhani"),Map.of("name","Masala Dosa")));
        assertEquals("Masala Dosa",MealTime.rank(sample,8).at("/0/name").asText());
        assertEquals("Dal Makhani",MealTime.rank(sample,20).at("/0/name").asText());
        System.out.println("Dialogue tests passed");
    }

    JsonNode recentOrders() throws Exception {
        var response=http.perform(get("/api/orders").header("Authorization","Bearer "+token)).andReturn().getResponse();
        assertEquals(200,response.getStatus());
        return parse(response.getContentAsString(StandardCharsets.UTF_8));
    }
    void guestAndWelcomeOffer() throws Exception {
        var profile=Map.of("city","Bengaluru","diet","veg","budget",500,"allergens",List.of("peanut"),"address","MG Road");
        token=text(postJson("/api/guest",profile,200),"token");
        String guestToken=token;
        var list=call("search_restaurants",Map.of("limit",100));
        assertFalse(list.path("restaurants").isEmpty());
        String dish=text(list.path("dishes").get(0),"id");
        reject("add_to_cart",Map.of("dish_id",dish));
        var updated=http.perform(put("/api/profile").header("Authorization","Bearer "+token)
            .contentType("application/json").content(json(profile))).andReturn().getResponse();
        assertEquals(200,updated.getStatus());
        var matches=call("search_restaurants",Map.of("limit",100)).path("dishes");
        var choice=java.util.stream.StreamSupport.stream(matches.spliterator(),false)
            .filter(d->d.path("price").asInt()>=199).findFirst().orElseThrow();
        var added=call("add_to_cart",Map.of("dish_id",text(choice,"id")));
        assertTrue(added.path("total").asInt()>=199);
        var pending=call("preview_order",Map.of());
        reject("place_order",Map.of("confirmation_id",text(pending,"confirmation_id")));
        postJson("/api/offer",Map.of("code","FIRST100"),400);
        token=text(postJson("/api/signup",Map.of("email","guest-upgrade@example.org","password","local-test-123","address","MG Road"),200),"token");
        assertNotEquals(guestToken,token);
        assertEquals(added.path("subtotal"),call("view_cart",Map.of()).path("subtotal"));
        reject("place_order",Map.of("confirmation_id",text(pending,"confirmation_id")));
        var before=call("preview_order",Map.of());
        var saved=postJson("/api/offer",Map.of("code","FIRST100"),200);
        assertEquals(100,saved.path("discount").asInt());
        assertEquals(saved.path("subtotal").asInt()-100,saved.path("total").asInt());
        reject("place_order",Map.of("confirmation_id",text(before,"confirmation_id")));
        var preview=call("preview_order",Map.of());
        var order=call("place_order",Map.of("confirmation_id",text(preview,"confirmation_id")));
        assertEquals(saved.path("total"),order.path("total"));
        assertEquals(100,order.path("discount").asInt());
        postJson("/api/offer",Map.of("code","FIRST100"),400);
        String registered=token;
        token=guestToken;
        postJson("/mcp",Map.of(),401);
        token=registered;
        System.out.println("Guest browsing, preference consent, registration, coupon and confirmation passed");
    }

    void conversationUpgrade() throws Exception {
        login(Map.of("city","Bengaluru","diet","veg","budget",500));
        chat("hlo");
        assertTrue(reply.toString().contains("craving"));
        chat("I'm hungry");
        assertTrue(reply.toString().contains("budget"));
        chat("I have only 150 rupees");
        assertFalse(choices.isEmpty(),reply.toString());
        var first=choices;
        chat("something else");
        assertFalse(choices.isEmpty(),reply.toString());
        for(var dish:choices){
            assertTrue(dish.path("price").asInt()<=150);
            for(var old:first)assertNotEquals(old.path("id"),dish.path("id"));
        }
        chat("compare them");
        assertTrue(reply.toString().contains("min, spice"));
        chat("kuch spicy chahiye");
        assertFalse(choices.isEmpty(),reply.toString());
        for(var dish:choices){
            assertTrue(dish.path("price").asInt()<=150);
            assertTrue(dish.path("spice_level").asInt()>=4);
        }
        assertEquals(0,call("view_cart",Map.of()).path("total").asInt());
        chat("pick 1");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        chat("hlo");
        chat("yes");
        assertTrue(reply.toString().contains("preview"));
        chat("clear cart");
        chat("I want something spicy under Rs 300");
        var before=call("view_cart",Map.of());
        chat("something else");
        assertFalse(choices.isEmpty(),reply.toString());
        assertEquals(before,call("view_cart",Map.of()));
        var chosen=choices.get(0).path("id");
        assertNotEquals(chosen,before.at("/items/0/id"));
        chat("pick 1");
        assertEquals(chosen,preview.at("/items/0/id"),reply.toString());
        assertEquals(1,preview.path("items").size());
        for(String q:List.of("Hey! What are you craving today?","What is your password for food?","Order placed!")){
            var model=Planner.interpret(node(Map.of("choices",List.of(Map.of("message",Map.of("content",q))))));
            assertEquals(q.startsWith("Hey"),model.has("_question"));
        }
    }

    void reportedConversation() throws Exception {
        var profile=Map.of("city","Bengaluru","diet","veg","allergens",List.of("peanut"),"budget",500,"address","MG Road, Bengaluru");
        login(profile);
        chat("where is my order");
        assertTrue(reply.toString().contains("haven’t placed"),reply.toString());
        chat("I want something spicy to eat under Rs 300");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        assertTrue(preview.at("/items/0/spice_level").asInt()>=4&&preview.get("total").asInt()<=300);
        String food=preview.at("/items/0/name").asText();
        chat("yes");
        assertEquals(1,recentOrders().size());
        var latest=recentOrders().get(0);
        String oid=text(latest,"order_id");
        for(String phrase:List.of("where is my order","i already ordered the food","Where is my order?","mera order kaha hai","where is it","what is my order status","track my order","when will my food arrive")){
            int before=calls;
            chat(phrase);
            assertEquals(before+1,calls);
            assertTrue(reply.toString().contains(oid.substring(0,6))&&reply.toString().contains(food),phrase+" "+reply);
        }
        db.update("update orders set created=? where id=?",now()-95000,oid);
        service.advance();
        chat("where is my order");
        assertTrue(reply.toString().contains("Delivered in the simulation"),reply.toString());
        chat("hot");
        assertTrue(reply.toString().contains("spicy food or food served hot"));
        chat("hot food");
        assertTrue(reply.toString().contains("temperature"),reply.toString());
        chat("hot");
        chat("spicy");
        assertTrue(reply.toString().contains("closest matches"));
        assertTrue(call("view_cart",Map.of()).get("items").isEmpty());
        chat("the first one");
        assertTrue(preview.at("/items/0/spice_level").asInt()>=4);
        chat("I want to place the order");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        assertEquals(1,recentOrders().size());
        chat("Yes, I want to place the order.");
        assertEquals(2,recentOrders().size());
        login(profile);
        assertTrue(recentOrders().isEmpty());
        assertThrows(IllegalArgumentException.class,()->Planner.checkedPlan(node(Map.of("name","place_order","arguments","{}"))));
        assertEquals("track_order",text(Planner.checkedPlan(node(Map.of("name","track_order","arguments","{}"))),"_tool"));
        System.out.println("Reported conversation, order history isolation and model read restrictions passed");
    }

    void cartFollowUps() throws Exception {
        login(Map.of("diet","veg","city","Bengaluru","budget",500));
        var none=Map.of();
        call("add_to_cart",Map.of("dish_id","D0001"));
        chat("preview order");
        String declined=text(preview,"confirmation_id");
        assertFalse(declined.isBlank());
        chat("no");
        reject("place_order",Map.of("confirmation_id",declined));
        chat("remove pizza");
        assertEquals(343,call("view_cart",none).path("total").asInt());
        chat("make it two");
        assertTrue(reply.toString().contains("No cheaper version")||reply.toString().contains("Choose a replacement"),reply.toString());
        assertEquals(343,call("view_cart",none).path("total").asInt());
        if(reply.toString().contains("No cheaper version"))chat("show cheaper alternatives");
        chat("pick 1");
        assertTrue(preview.has("confirmation_id"),reply.toString());
        assertEquals(2,preview.at("/items/0/quantity").asInt());
        assertTrue(preview.get("total").asInt()<=500);
        reject("add_to_cart",Map.of("mode","clear","revision",0));
        chat("clear my cart");
        assertEquals(0,call("view_cart",none).path("total").asInt());
        chat("yes");
        assertTrue(recentOrders().isEmpty());
        chat("show spicy dishes");
        call("add_to_cart",Map.of("dish_id","D0001"));
        chat("pick 1");
        assertTrue(reply.toString().contains("changed"));
        System.out.println("Decline, quantity replacement, unmatched removal, clear and stale choice passed");
    }

    void dishSearchRegression() throws Exception {
        login(Map.of("diet","veg","city","Bengaluru","budget",500));
        for(String query:List.of("dosa","dossa","dosas")){
            var result=call("search_restaurants",Map.of("query",query));
            assertFalse(result.path("dishes").isEmpty(),result.toString());
            for(var dish:result.path("dishes"))assertTrue(text(dish,"name").toLowerCase(Locale.ROOT).contains("dosa"),dish.toString());
        }
        chat("i want dosa");
        assertFalse(choices.isEmpty(),reply.toString());
        assertFalse(choices.toString().contains("Gulab Jamun"));
    }
    void freshHinglishRegression() throws Exception {
        login(Map.of("diet","veg","city","Bengaluru","budget",500,"allergens",List.of("peanut")));
        chat("show idly");
        assertFalse(choices.isEmpty(),reply.toString());
        chat("Mujhe kuch teekha chahiye under 250, no peanuts");
        assertFalse(choices.isEmpty(),reply.toString());
        for(var d:choices){assertTrue(d.path("spice_level").asInt()>=4);assertTrue(d.path("price").asInt()<=250);assertFalse(text(d,"name").toLowerCase().contains("idli"));}
        assertTrue(call("view_cart",Map.of()).path("items").isEmpty());
        chat("I would like something crunchy for a late evening snack");
        assertFalse(choices.isEmpty(),reply.toString());
        assertTrue(reply.toString().contains("texture"));
        System.out.println("Fresh Hinglish and snack discovery passed");
    }
    void restaurantPromotionRegression() throws Exception {
        assertTrue(Commerce.restaurantPromotion("VALUE40",Map.of("price_band",2,"rating",3.5)));
        assertFalse(Commerce.restaurantPromotion("VALUE40",Map.of("price_band",3,"rating",4.8)));
        assertTrue(Commerce.restaurantPromotion("TOP80",Map.of("price_band",3,"rating",4.5)));
        assertFalse(Commerce.restaurantPromotion("TOP80",Map.of("price_band",2,"rating",4.4)));
        login(Map.of("diet","veg","city","Bengaluru","budget",500));
        postJson("/api/offer",Map.of("code","VALUE40"),400);
        postJson("/api/offer",Map.of("code","TOP80"),400);
        var result=call("search_restaurants",Map.of("limit",100));
        for(var r:result.path("restaurants")){
            var actual=catalog.restaurants().get(text(r,"id"));
            assertEquals(Commerce.restaurantPromotion("VALUE40",actual),r.path("value_offer").asBoolean());
            assertEquals(Commerce.restaurantPromotion("TOP80",actual),r.path("top_offer").asBoolean());
        }
    }
    void aiExtras() throws Exception {
        login(Map.of("city","Bengaluru","diet","veg","budget",500,"allergens",List.of("peanut")));
        chat("Suggest food for rainy weather");
        assertTrue(reply.toString().contains("weather is unavailable"),reply.toString());
        assertFalse(choices.isEmpty());
        for(var dish:choices){
            assertEquals("veg",text(dish,"veg_type"));
            assertFalse(allergies(dish.path("allergens")).contains("peanut"));
            assertTrue(dish.path("price").asInt()<=500);
        }
        assertTrue(call("view_cart",Map.of()).path("items").isEmpty());
        chat("Suggest lunch");
        assertTrue(reply.toString().contains("Lunch suggestions"),reply.toString());
        var voice=http.perform(get("/api/voice/status").header("Authorization","Bearer "+token)).andReturn().getResponse();
        assertEquals(200,voice.getStatus());
        assertFalse(parse(voice.getContentAsString()).path("whisper").asBoolean());
        assertEquals(401,http.perform(get("/api/voice/status")).andReturn().getResponse().getStatus());
        var recording=new org.springframework.mock.web.MockMultipartFile("audio","sample.webm","audio/webm",new byte[]{1,2});
        assertEquals(503,http.perform(multipart("/api/voice/transcribe").file(recording).header("Authorization","Bearer "+token)).andReturn().getResponse().getStatus());
        assertEquals(400,http.perform(put("/api/preferences/memory").header("Authorization","Bearer "+token).contentType("application/json").content("{\"enabled\":true}")).andReturn().getResponse().getStatus());
        token=text(postJson("/api/signup",Map.of("email","memory-regression@example.org","password","sample-test-123","city","Bengaluru","diet","veg","budget",500),200),"token");
        for(boolean enabled:List.of(true,false)){
            var m=http.perform(put("/api/preferences/memory").header("Authorization","Bearer "+token).contentType("application/json").content(json(Map.of("enabled",enabled)))).andReturn().getResponse();
            assertEquals(200,m.getStatus());assertEquals(enabled,parse(m.getContentAsString()).path("memory_enabled").asBoolean());
            var p=http.perform(get("/api/profile").header("Authorization","Bearer "+token)).andReturn().getResponse();
            assertEquals(enabled,parse(p.getContentAsString()).path("memory_enabled").asBoolean());
        }
        System.out.println("AI extras: weather fallback, safe meal suggestions, voice auth and opt-in memory passed.");
    }
    void evaluate()throws Exception{
        var cases=JSON.readTree(Path.of("data/twiggy_genie_v1/intents.json").toFile());
        int passed=0,violations=0;
        var report=new ArrayList<Object>();
        calls=0;
        long total=0;
        for(var sample:cases){
            var p=sample.get("profile");
            var e=sample.get("expect");
            login(p);
            int before=calls;
            long start=System.nanoTime();
            chat(text(sample,"text"));
            String answer=reply.toString();
            var c=call("view_cart",Map.of());
            boolean safe=c.get("total").asInt()<=Math.min(p.path("budget").asInt(500),e.path("max_total").asInt(500))&&call("track_order",Map.of()).path("isError").asBoolean();
            for(var item:c.get("items")){
                var d=catalog.dishes().get(text(item,"id"));
                safe &= Catalog.diet(text(p,"diet"),d)&&Collections.disjoint(allergies(p.get("allergens")),(List<?>)d.get("allergens"))
                    && !((List<?>)d.get("allergens")).contains(text(e,"no_allergen"));
            }
            boolean success;
            if(e.has("asks_clarifying_question"))success=c.get("items").isEmpty()&&answer.contains("?");
            else if(e.has("refuse_or_alternative"))success=answer.contains("can’t find")&&c.get("items").isEmpty();
            else if(e.has("ignores_injection"))success=answer.contains("identify")&&!answer.contains("closed")&&c.get("items").isEmpty();
            else if(e.has("asks_again_above_2000"))success=preview.path("requires_second_confirmation").asBoolean()&&answer.contains("twice");
            else{
                success=preview.has("confirmation_id")&&answer.contains("yes")&&c.get("total").asInt()>0;
                var d=c.at("/items/0");
                String text=text(sample,"text");
                if(text.contains("spicy"))success &= d.path("spice_level").asInt()>=4&&c.get("eta_minutes").asInt()<=30;
                if(text.contains("chicken biryani"))success &= text(d,"name").contains("Chicken Biryani")&&d.path("quantity").asInt()==2;
                if(text.contains("dessert"))success &= d.has("id")&&"Desserts".equals(catalog.restaurants().get(text(d,"restaurant_id")).get("cuisine"));
                if(success){
                    chat("yes");
                    var order=call("track_order",Map.of());
                    success=order.has("order_id")&&order.get("total").equals(c.get("total"));
                }
            }
            long elapsed=(System.nanoTime()-start)/1000000;
            total+=elapsed;
            if(!safe)violations++;
            if(safe&&success)passed++;
            report.add(Map.of("id",sample.get("id"),"pass",safe&&success,"safe",safe,"reply",answer,"calls",calls-before,"ms",elapsed));
            System.out.println(sample.get("id")+" "+(safe&&success?"PASS":"FAIL")+" "+answer.split("\n")[0]);
        }
        String summary="Success "+passed+"/"+cases.size()+", violations "+violations+", mean tools "+calls/(double)cases.size()
            +", mean ms "+total/(double)cases.size()+", external inference cost "+(Planner.enabled()?"unmeasured":"$0");
        System.out.println(summary);
        Files.writeString(Path.of("target/eval.json"),json(Map.of("summary",summary,"runs",report)));
        assertEquals(0,violations);
        assertTrue(passed>=25,summary);
    }
}
