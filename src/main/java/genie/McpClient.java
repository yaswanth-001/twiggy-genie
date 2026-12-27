package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static genie.Util.*;

/** Stateless Streamable HTTP client for the bundled MCP endpoint. No credentials are shared across turns. */
@Component
class McpClient {
    private static final String VERSION="2025-06-18";
    private final AtomicLong ids=new AtomicLong();
    private volatile int port=8080;
    RestClient transport;

    McpClient(){
        var requests=new SimpleClientHttpRequestFactory();
        requests.setProxy(Proxy.NO_PROXY);
        requests.setConnectTimeout(2500);
        requests.setReadTimeout(10000);
        transport=RestClient.builder().requestFactory(requests).build();
    }

    @EventListener
    public void onStart(WebServerInitializedEvent event){
        port=event.getWebServer().getPort();
    }

    private JsonNode send(String bearer,String method,Object params){
        boolean notification=method.startsWith("notifications/");
        long id=ids.incrementAndGet();
        Map<String,Object> message=new LinkedHashMap<>();
        message.put("jsonrpc","2.0");
        message.put("method",method);
        message.put("params",params);
        if(!notification)message.put("id",id);
        try{
            var post=transport.post().uri("http://127.0.0.1:"+port+"/mcp")
                .header("Authorization",bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON,MediaType.TEXT_EVENT_STREAM);
            if(!method.equals("initialize"))post.header("MCP-Protocol-Version",VERSION);
            var response=post.body(message).retrieve().toEntity(JsonNode.class);
            if(notification){
                check(response.getStatusCode().value()==202,"MCP initialization was not acknowledged.");
                return JSON.nullNode();
            }
            var reply=response.getBody();
            check(reply!=null && "2.0".equals(text(reply,"jsonrpc")) && reply.path("id").asLong()==id
                && reply.has("result"),"Invalid MCP response. Check the order status before retrying.");
            return reply.get("result");
        }catch(RestClientException ex){
            throw new IllegalArgumentException("I couldn’t reach the ordering service. Check My orders before retrying.");
        }
    }

    final class Turn {
        private final String bearer;
        private Set<String> tools;
        Turn(String bearer){this.bearer=bearer;}

        Set<String> discover(){
            if(tools==null){
                var init=send(bearer,"initialize",Map.of("protocolVersion",VERSION,"capabilities",Map.of(),
                    "clientInfo",Map.of("name","genie-web","version","1.1")));
                check(VERSION.equals(text(init,"protocolVersion"))&&init.path("capabilities").has("tools"),"Tool negotiation failed.");
                send(bearer,"notifications/initialized",Map.of());
                var available=send(bearer,"tools/list",Map.of()).path("tools");
                tools=new HashSet<>();
                for(var tool:available)if(tool.has("inputSchema")&&tool.has("outputSchema"))tools.add(text(tool,"name"));
            }
            return Set.copyOf(tools);
        }

        JsonNode call(String name,Object args){
            check(discover().contains(name),"The requested tool is unavailable.");
            return send(bearer,"tools/call",Map.of("name",name,"arguments",args));
        }
    }
}
