package genie;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.client.MockMvcClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import java.util.*;
import static genie.Util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class ContextBudgetRegression {
    public static void main(String[] args)throws Exception{
        System.setProperty("genie.eval","true");
        try(var ctx=new SpringApplicationBuilder(App.class).web(WebApplicationType.NONE).run(
            "--spring.datasource.url=jdbc:h2:mem:contextbudget;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
            "--spring.datasource.username=sa","--spring.datasource.password=")){
            FlowTest f=new FlowTest();
            f.http=MockMvcBuilders.standaloneSetup(ctx.getBean(Accounts.class),ctx.getBean(Gateway.class),ctx.getBean(Streams.class)).build();
            ctx.getBean(McpClient.class).transport=RestClient.builder().requestFactory(new MockMvcClientHttpRequestFactory(f.http)).build();
            var profile=Map.of("city","Bengaluru","diet","veg","budget",500,"allergens",List.of("peanut"));
            f.token=text(f.postJson("/api/guest",profile,200),"token");
            f.chat("My favorite cuisine is South Indian. Show me idli options without adding anything");
            assertTrue(f.choices.size()>0,f.reply.toString());
            var options=f.choices;
            int cheapest=999999;for(var d:options)cheapest=Math.min(cheapest,d.path("price").asInt());
            f.chat("Which of those is cheapest?");
            assertTrue(f.reply.toString().contains("Cheapest among the displayed options"),f.reply.toString());
            assertTrue(f.reply.toString().contains(""+cheapest),f.reply.toString());
            assertEquals(options,f.choices);
            for(var d:options)if(text(d,"name").contains("Regular")){
                f.chat("How long does the regular option take?");
                assertTrue(f.reply.toString().contains(""+d.path("eta_minutes").asInt())||f.reply.toString().contains("More than one"),f.reply.toString());break;
            }
            f.chat("What did I say my favorite cuisine was?");
            assertTrue(f.reply.toString().contains("South Indian"),f.reply.toString());
            assertTrue(f.call("view_cart",Map.of()).path("items").isEmpty());
            f.chat("Make it 2");assertTrue(f.reply.toString().contains("No idli"),f.reply.toString());
            f.chat("Set my budget to 800 rupees");
            assertTrue(f.reply.toString().contains("saved budget is now ₹800"),f.reply.toString());
            assertFalse(f.choices.isEmpty(),f.reply.toString());
            for(var d:f.choices){assertTrue(text(d,"name").toLowerCase().contains("idli"));assertEquals(2,d.path("requested_quantity").asInt());assertTrue(d.path("price").asInt()*2<=800);}
            var p=f.http.perform(get("/api/profile").header("Authorization","Bearer "+f.token)).andReturn().getResponse();
            assertEquals(800,parse(p.getContentAsString()).path("budget").asInt());
            assertFalse(parse(p.getContentAsString()).path("preferences_confirmed").asBoolean());
            assertTrue(f.call("view_cart",Map.of()).path("items").isEmpty());
            f.token=""; // independent account, not a guest upgrade
            f.token=text(f.postJson("/api/signup",Map.of("email","context-regression@example.org","password","sample-test-123","city","Bengaluru","diet","veg","budget",500),200),"token");
            f.chat("I'd like idli");assertFalse(f.choices.isEmpty(),f.reply.toString());assertTrue(f.call("view_cart",Map.of()).path("items").isEmpty());
            f.chat("pick 1");assertTrue(f.preview.has("confirmation_id"),f.reply.toString());
            var prior=f.call("view_cart",Map.of());String old=text(f.preview,"confirmation_id");
            f.chat("Set my budget to 800 rupees");assertTrue(f.reply.toString().contains("₹800"));
            assertEquals(prior.path("items"),f.call("view_cart",Map.of()).path("items"));
            f.reject("place_order",Map.of("confirmation_id",old));
            f.chat("Set my budget to 1 rupee");assertTrue(f.reply.toString().contains("unchanged"));
            assertEquals(800,parse(f.http.perform(get("/api/profile").header("Authorization","Bearer "+f.token)).andReturn().getResponse().getContentAsString()).path("budget").asInt());
            f.chat("What did I say my favorite cuisine was?");assertTrue(f.reply.toString().contains("haven't told"),f.reply.toString());
            System.out.println("PASS displayed-choice comparison and ETA, session-only favorite cuisine, explicit budget persistence, quantity refresh, no implicit addition, preserved cart and invalidated confirmation, user isolation.");
        }
    }
}
