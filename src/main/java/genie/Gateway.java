package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.DuplicateKeyException;
import java.util.*;
import static genie.Util.*;

@RestController
class Gateway {
    final Accounts accounts;
    final Commerce commerce;
    Gateway(Accounts accounts,Commerce commerce){this.accounts=accounts;this.commerce=commerce;}

    @PostMapping("/api/tools/{name}")
    Map<String,Object> rest(@RequestHeader(value="Authorization",required=false) String h,
                            @PathVariable String name,@RequestBody JsonNode args){
        return commerce.call(accounts.user(h),name,args);
    }
    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<?> bad(IllegalArgumentException e){return ResponseEntity.badRequest().body(Map.of("error",e.getMessage()));}
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> duplicate(){return ResponseEntity.status(409).body(Map.of("error","Email already registered."));}

    // Stateless Streamable HTTP: one JSON response per POST, no unsolicited server requests.
    @PostMapping(value="/mcp",produces="application/json")
    ResponseEntity<?> mcp(@RequestHeader(value="Authorization",required=false) String h,
                          @RequestHeader(value="Origin",required=false) String origin,@RequestBody JsonNode request){
        if(origin!=null && !origin.matches("https?://(localhost|127\\.0\\.0\\.1)(:[0-9]+)?")
            && !origin.equals(System.getenv("APP_ORIGIN")))return ResponseEntity.status(403).build();
        String uid=accounts.user(h);
        var id=request.path("id");
        String method=text(request,"method");
        var params=request.path("params");
        if(!"2.0".equals(text(request,"jsonrpc"))||method.isBlank())
            return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",JSON.nullNode(),"error",Map.of("code",-32600,"message","Invalid Request")));
        if(id.isMissingNode())return ResponseEntity.accepted().build();
        Object result=switch(method){
            case "initialize" -> {
                String v=text(params,"protocolVersion");
                yield Map.of("protocolVersion",Set.of("2025-03-26","2025-06-18","2025-11-25").contains(v)?v:"2025-11-25",
                    "capabilities",Map.of("tools",Map.of("listChanged",false)),"serverInfo",Map.of("name","twiggy-genie","version","1.0.0"));
            }
            case "ping" -> Map.of();
            case "tools/list" -> Map.of("tools",Schemas.tools.values());
            case "tools/call" -> invoke(uid,text(params,"name"),params.path("arguments").isMissingNode()?JSON.createObjectNode():params.get("arguments"));
            default -> null;
        };
        return ResponseEntity.ok(Map.of("jsonrpc","2.0","id",id,result==null?"error":"result",
            result==null?Map.of("code",-32601,"message","Method not found"):result));
    }
    JsonNode invoke(String uid,String name,JsonNode args){
        try{
            var output=commerce.call(uid,name,args);
            return node(Map.of("isError",false,"structuredContent",output,"content",List.of(Map.of("type","text","text",json(output)))));
        }catch(IllegalArgumentException e){
            return node(Map.of("isError",true,"content",List.of(Map.of("type","text","text",e.getMessage()))));
        }
    }
}
