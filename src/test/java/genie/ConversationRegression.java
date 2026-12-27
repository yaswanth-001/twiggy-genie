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

class ConversationRegression {
    public static void main(String[] args)throws Exception{
        System.setProperty("genie.eval","true");
        try(var ctx=new SpringApplicationBuilder(App.class).web(WebApplicationType.NONE).run(
            "--spring.datasource.url=jdbc:h2:mem:conversation;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
            "--spring.datasource.username=sa","--spring.datasource.password=")){
            FlowTest f=new FlowTest();
            f.http=MockMvcBuilders.standaloneSetup(ctx.getBean(Accounts.class),ctx.getBean(Gateway.class),ctx.getBean(Streams.class)).build();
            ctx.getBean(McpClient.class).transport=RestClient.builder().requestFactory(new MockMvcClientHttpRequestFactory(f.http)).build();
            var profile=Map.of("city","Bengaluru","diet","veg","budget",501,"allergens",List.of("peanut"));
            f.token=text(f.postJson("/api/guest",profile,200),"token");
            f.chat("sause");assertTrue(f.reply.toString().contains("Which sauce"),f.reply.toString());
            f.chat("tomato");assertTrue(f.reply.toString().contains("tomato sauce"),f.reply.toString());assertTrue(f.reply.toString().contains("does not list"));
            f.chat("idli");assertFalse(f.choices.isEmpty());f.chat("with tomato chuteny");
            assertTrue(f.reply.toString().contains("tomato chutney"),f.reply.toString());assertFalse(f.choices.isEmpty());
            for(var d:f.choices)assertTrue(text(d,"name").toLowerCase().contains("idli"));
            var updated=f.http.perform(put("/api/profile").header("Authorization","Bearer "+f.token).contentType("application/json").content(json(profile))).andReturn().getResponse();
            assertEquals(200,updated.getStatus());f.chat("refresh options");
            assertFalse(f.choices.isEmpty());f.chat("make it 2");
            assertTrue(f.reply.toString().contains("No idli"),f.reply.toString());assertFalse(f.choices.isEmpty());
            for(var d:f.choices){assertTrue(text(d,"name").toLowerCase().contains("idli"));assertEquals(1,d.path("requested_quantity").asInt());}
            f.chat("pick 1");assertTrue(f.reply.toString().contains("Added"),f.reply.toString());assertFalse(f.reply.toString().contains("Sign in"));
            var basket=f.call("view_cart",Map.of());assertEquals(1,basket.path("items").size());assertEquals(1,basket.at("/items/0/quantity").asInt());
            f.chat("make it 2");assertTrue(f.reply.toString().contains("No cheaper version"),f.reply.toString());assertEquals(1,f.call("view_cart",Map.of()).at("/items/0/quantity").asInt());
            f.chat("show cheaper alternatives");assertFalse(f.choices.isEmpty());f.chat("pick 1");assertTrue(f.reply.toString().contains("basket is updated"),f.reply.toString());assertFalse(f.reply.toString().contains("Sign in"));
            assertEquals(2,f.call("view_cart",Map.of()).at("/items/0/quantity").asInt());
            f.chat("preview order");assertTrue(f.reply.toString().contains("Sign in"),f.reply.toString());
            assertFalse(f.preview.has("confirmation_id"));f.reject("place_order",Map.of("confirmation_id","invalid"));
            System.out.println("PASS sauce context, unavailable chutney, refresh after preferences, same-dish quantity/budget, explicit substitution, guest cart editing, checkout sign-in and order guard.");
        }
    }
}
