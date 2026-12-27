package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.*;
import java.util.function.BiConsumer;
import java.io.*;
import static genie.Util.*;

@RestController
class Streams {
    final Genie genie;
    final Accounts accounts;
    Streams(Genie genie,Accounts accounts){this.genie=genie;this.accounts=accounts;}

    static final com.fasterxml.jackson.databind.ObjectMapper WIRE=JSON.copy().enable(com.fasterxml.jackson.core.JsonGenerator.Feature.ESCAPE_NON_ASCII);
    static void emit(SseEmitter stream,String type,Object data){
        try{stream.send(SseEmitter.event().name(type).data(WIRE.writeValueAsString(data),org.springframework.http.MediaType.parseMediaType("text/plain;charset=UTF-8")));}
        catch(IOException e){throw new UncheckedIOException(e);}
    }
    @GetMapping("/api/connection")
    Map<String,Object> connection(@RequestHeader("Authorization") String h){
        accounts.user(h);
        var session=genie.mcp.new Turn(h);
        var names=session.discover();
        var read=session.call("view_cart",Map.of());
        return Map.of("connected",names.containsAll(Schemas.tools.keySet())&&!read.path("isError").asBoolean()
                &&read.at("/structuredContent/items").isArray(),
            "tools",new TreeSet<>(names),"model_configured",Planner.enabled());
    }

    @PostMapping(value="/api/chat",produces="text/event-stream")
    SseEmitter chat(@RequestHeader("Authorization") String h,@RequestBody JsonNode input){
        String uid=accounts.user(h),message=text(input,"message");
        check(!message.isBlank()&&message.length()<=800,"Use 1–800 characters.");
        var stream=new SseEmitter(60000L);
        Thread.startVirtualThread(()->{
            try{
                BiConsumer<String,Object> send=(type,value)->emit(stream,type,value);
                String response=genie.respond(uid,h,message,send);
                for(String chunk:response.split("(?<=\\s)")){
                    send.accept("delta",chunk);
                    if(!Boolean.getBoolean("genie.eval"))Thread.sleep(15);
                }
                send.accept("done",true);
                stream.complete();
            }catch(Exception e){
                org.slf4j.LoggerFactory.getLogger(Streams.class).warn("Chat stream stopped: {} at {}",e.getClass().getSimpleName(),e.getStackTrace().length==0?"unknown":e.getStackTrace()[0].getClassName()+"."+e.getStackTrace()[0].getMethodName()+":"+e.getStackTrace()[0].getLineNumber());
                try{emit(stream,"stream_error","I couldn't finish that request. Check your cart and orders before trying again.");emit(stream,"done",true);stream.complete();}
                catch(Exception disconnected){stream.completeWithError(disconnected);}
            }
        });
        return stream;
    }
    @GetMapping(value="/api/orders/{id}/events",produces="text/event-stream")
    SseEmitter events(@RequestHeader("Authorization") String h,@PathVariable String id){
        String uid=accounts.user(h);
        var stream=new SseEmitter(150000L);
        Thread.startVirtualThread(()->{
            String last="";
            try{
                for(int i=0;i<120;i++){
                    var order=genie.gateway.commerce.call(uid,"track_order",node(Map.of("order_id",id)));
                    String status=order.get("status").toString();
                    if(!status.equals(last))emit(stream,"order",order);
                    last=status;
                    if(Set.of("CANCELLED","DELIVERED").contains(status))break;
                    Thread.sleep(1000);
                }
                stream.complete();
            }catch(Exception e){stream.completeWithError(e);}
        });
        return stream;
    }
}
