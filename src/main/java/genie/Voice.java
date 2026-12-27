package genie;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import static genie.Util.*;

@RestController
@RequestMapping("/api/voice")
class Voice {
    private final Accounts accounts;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Map<String,Long> last=new HashMap<>();
    Voice(Accounts accounts){this.accounts=accounts;}
    static boolean configured(){
        if(Boolean.getBoolean("genie.eval"))return false;
        try{
            String key=System.getenv("GENIE_API_KEY"),url=System.getenv("GENIE_URL");
            return key!=null&&!key.isBlank()&&url!=null&&"https".equals(URI.create(url).getScheme())&&"api.groq.com".equals(URI.create(url).getHost());
        }catch(Exception e){return false;}
    }
    @GetMapping("/status")
    Map<String,Object> status(@RequestHeader(value="Authorization",required=false) String h){
        accounts.user(h);
        return Map.of("whisper",configured(),"model",configured()?"whisper-large-v3-turbo":"browser");
    }
    @PostMapping(value="/transcribe",consumes="multipart/form-data")
    Map<String,String> transcribe(@RequestHeader(value="Authorization",required=false) String h,@RequestParam("audio") MultipartFile audio){
        String uid=accounts.user(h);
        if(!configured())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Whisper is not configured.");
        String type=Optional.ofNullable(audio.getContentType()).orElse("").split(";")[0];
        String extension=switch(type){
            case "audio/webm","video/webm" -> "webm";
            case "audio/ogg" -> "ogg";
            case "audio/wav","audio/x-wav" -> "wav";
            case "audio/mp4","video/mp4","audio/m4a","audio/x-m4a" -> "m4a";
            default -> "";
        };
        if(extension.isEmpty()||audio.isEmpty()||audio.getSize()>3*1024*1024)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Provide a supported audio recording up to 3 MB.");
        synchronized(last){
            long n=now();
            last.entrySet().removeIf(x->n-x.getValue()>60000);
            if(n-last.getOrDefault(uid,0L)<5000||last.size()>60)
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Wait before recording again.");
            last.put(uid,n);
        }
        try{
            String boundary="twiggy-"+UUID.randomUUID();
            String start="--"+boundary+"\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\nwhisper-large-v3-turbo\r\n--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recording."+extension+"\"\r\nContent-Type: "+type+"\r\n\r\n";
            var body=HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(start),HttpRequest.BodyPublishers.ofByteArray(audio.getBytes()),HttpRequest.BodyPublishers.ofString("\r\n--"+boundary+"--\r\n"));
            var request=HttpRequest.newBuilder(URI.create("https://api.groq.com/openai/v1/audio/transcriptions"))
                .timeout(Duration.ofSeconds(20)).header("Authorization","Bearer "+System.getenv("GENIE_API_KEY"))
                .header("Content-Type","multipart/form-data; boundary="+boundary).POST(body).build();
            var response=http.send(request,HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if(response.statusCode()!=200)throw new IllegalStateException("Provider unavailable");
            String transcript=text(parse(response.body()),"text");
            if(transcript.isBlank())throw new IllegalStateException("Empty transcript");
            return Map.of("text",transcript.substring(0,Math.min(800,transcript.length())),"provider","Groq Whisper");
        }catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,"Transcription unavailable. Try typing instead.");}
    }
}
