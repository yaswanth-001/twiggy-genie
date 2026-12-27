package genie;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.client.MockMvcClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import static genie.Util.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.junit.jupiter.api.Assertions.*;

class WeatherChatRegression {
    public static void main(String[] args)throws Exception{
        System.setProperty("genie.eval","true");
        try(var ctx=new SpringApplicationBuilder(App.class).web(WebApplicationType.NONE).run(
            "--spring.datasource.url=jdbc:h2:mem:weatherreg;MODE=MySQL;DATABASE_TO_LOWER=TRUE",
            "--spring.datasource.username=sa","--spring.datasource.password=")){
            var mock=MockMvcBuilders.standaloneSetup(ctx.getBean(Accounts.class),ctx.getBean(Gateway.class),ctx.getBean(Streams.class)).build();
            ctx.getBean(McpClient.class).transport=RestClient.builder().requestFactory(new MockMvcClientHttpRequestFactory(mock)).build();
            var guest=mock.perform(post("/api/guest").contentType("application/json").content(json(Map.of("city","Bengaluru","diet","veg","allergens",List.of("peanut"),"budget",500)))).andReturn().getResponse();
            assertEquals(200,guest.getStatus());
            String bearer="Bearer "+text(parse(guest.getContentAsString(StandardCharsets.UTF_8)),"token");
            for(String message:List.of("suggest food accoding to the weather","suggest food for the weather","suggest food for right now","suggest lunch")){
                var result=mock.perform(post("/api/chat").header("Authorization",bearer).contentType("application/json").content(json(Map.of("message",message)))).andReturn();
                result.getAsyncResult(15000);
                var stream=mock.perform(asyncDispatch(result)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
                assertFalse(stream.contains("event:stream_error"),stream);
                assertTrue(stream.contains("event:choices"),stream);
                String kind="",answer="";
                for(String line:stream.split("\\R")){
                    if(line.startsWith("event:"))kind=line.substring(6).trim();
                    if(!line.startsWith("data:"))continue;
                    var data=parse(line.substring(5));
                    if(kind.equals("delta"))answer+=data.asText();
                    if(kind.equals("choices")){
                        assertFalse(data.isEmpty());
                        for(var dish:data){
                            assertEquals("veg",text(dish,"veg_type"));
                            assertFalse(allergies(dish.path("allergens")).contains("peanut"));
                            assertTrue(dish.path("price").asInt()<=500);
                        }
                    }
                }
                if(message.contains("weather"))assertTrue(answer.contains("Current weather is unavailable for Bengaluru"),answer);
                if(message.contains("lunch"))assertTrue(answer.contains("Lunch suggestions"),answer);
                System.out.println("PASS "+message+": "+answer);
            }
            var profile=mock.perform(get("/api/profile").header("Authorization",bearer)).andReturn().getResponse();
            assertFalse(parse(profile.getContentAsString()).path("preferences_confirmed").asBoolean());
            var basket=mock.perform(post("/api/tools/view_cart").header("Authorization",bearer).contentType("application/json").content("{}")).andReturn().getResponse();
            assertTrue(parse(basket.getContentAsString()).path("items").isEmpty());
            var selection=mock.perform(post("/api/chat").header("Authorization",bearer).contentType("application/json").content("{\"message\":\"pick 1\"}")).andReturn();
            selection.getAsyncResult(15000);
            var stream=mock.perform(asyncDispatch(selection)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertTrue(stream.contains("dietary"),stream);
            var after=mock.perform(post("/api/tools/view_cart").header("Authorization",bearer).contentType("application/json").content("{}")).andReturn().getResponse();
            assertTrue(parse(after.getContentAsString()).path("items").isEmpty());
            System.out.println("PASS unconfirmed guest cannot add food; browsing leaves cart empty.");
        }
    }
}
