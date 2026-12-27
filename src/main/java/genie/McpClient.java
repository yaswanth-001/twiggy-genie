package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import static genie.Util.*;

/** Per-turn MCP client sharing the authenticated JSON-RPC dispatcher with POST /mcp. */
@Component
class McpClient {
    private static final String VERSION="2025-06-18";
    private final AtomicLong ids=new AtomicLong();
    BiFunction<String,JsonNode,ResponseEntity<?>> transport;

    McpClient(Gateway gateway){
        transport=gateway::dispatch;
    }
    private JsonNode send(String bearer,String method,Object params){
        boolean notification=method.startsWith("notifications/");
        long id=ids.incrementAndGet();
        Map<String,Object> message=new LinkedHashMap<>();
        message.put("jsonrpc","2.0");
        message.put("method",method);
        message.put("params",params);
        if(!notification)message.put("id",id);
        var response=transport.apply(bearer,node(message));
        if(notification){
            check(response.getStatusCode().value()==202,"MCP initialization was not acknowledged.");
            return JSON.nullNode();
        }
        var reply=node(response.getBody());
        check(response.getStatusCode().value()==200 && "2.0".equals(text(reply,"jsonrpc"))
            && reply.path("id").asLong()==id && reply.has("result"),
            "Invalid MCP response. Check the order status before retrying.");
        return reply.get("result");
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
