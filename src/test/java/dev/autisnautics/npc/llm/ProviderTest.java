package dev.autisnautics.npc.llm;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ProviderTest {
    private Request request(String operation){
        return new Request(UUID.randomUUID(),UUID.randomUUID(),"Tester",operation,0,0,0,20,
            Map.of(),List.of(),List.of("stay"),List.of(),null,true);
    }
    @Test void concurrentRequestsRespectBothCaps() {
        var limits=new LlmBudget(1000000,120,12);
        var owners=java.util.stream.IntStream.range(0,64).mapToObj(i->UUID.randomUUID()).toList();
        var accepted=new ConcurrentHashMap<UUID,Integer>();
        java.util.stream.IntStream.range(0,16384).parallel().forEach(i->{
            var owner=owners.get(i%owners.size());
            if(limits.tryAcquire(owner))accepted.merge(owner,1,Integer::sum);
        });
        assertEquals(120,accepted.values().stream().mapToInt(Integer::intValue).sum());
        assertTrue(accepted.values().stream().allMatch(count->count<=12));
    }
    @Test void onlyEncryptedOrLoopback(){
        for(var p:Providers.values())if(p!=Providers.CUSTOM && !p.localAccount())assertEquals(p.endpoint,Providers.validate(p.endpoint));
        assertEquals("https://api.nano-gpt.com/api/v1/models",Providers.validate("https://api.nano-gpt.com/api/v1/models"));
        assertEquals("http://127.0.0.1:8080/v1/models",Providers.validate("http://127.0.0.1:8080/v1/models"));
        assertEquals("https://api.nano-gpt.com/api/v1/messages",Providers.inferenceEndpoint("https://api.nano-gpt.com/api/v1/models"));
        assertEquals("https://api.nano-gpt.com/api/v1/messages",Providers.inferenceEndpoint("https://api.nano-gpt.com/api/v1/messages"));
        assertEquals("https://example.org/v1/chat/completions",Providers.inferenceEndpoint("https://example.org/v1/chat/completions"));
        for(String url:List.of("http://example.org/v1/chat/completions","http://example.org/v1/models","https://key@host/messages",
            "https://key@host/models","file:///messages","https://example.org/messages?key=test",
            "https://example.org/models?key=test","http://localhost.evil/messages"))
            assertThrows(IllegalArgumentException.class,()->Providers.validate(url));
    }
    @Test void routerUsesFreshChallenges(){
        var a=new RouterLogin().browser();
        assertEquals("openrouter.ai",a.getHost());
        assertTrue(a.getQuery().matches("code_challenge_method=S256&code_challenge=[a-zA-Z0-9_-]{43}"));
        assertNotEquals(a,new RouterLogin().browser());
    }
    @Test void chatTransportKeepsAuthorizationOutOfGameData() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var auth=new CompletableFuture<String>();
        server.createContext("/v1/chat/completions",e->{
            auth.complete(e.getRequestHeaders().getFirst("Authorization"));
            byte[] data=new Gson().toJson(Map.of("choices",List.of(Map.of("message",Map.of("content","{\"action\":\"stay\"}"))))).getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200,data.length);
            e.getResponseBody().write(data);
            e.close();
        });
        server.start();
        try {
            String secret="fixture-secret";
            var client=new AnthropicClient("http://127.0.0.1:"+server.getAddress().getPort()+"/v1/chat/completions","test",secret,new LlmBudget(50000,5,5));
            var req=request(Request.DIRECT);
            var data=new Gson().toJson(req);
            assertEquals(req,new Gson().fromJson(data,Request.class));
            assertFalse(data.contains(secret));
            var result=client.ask(req).get(10,TimeUnit.SECONDS);
            assertEquals("Bearer "+secret,auth.join());
            assertEquals("stay",result.get("action").getAsString());
            assertFalse(result.toString().contains(secret));
            assertTrue(req.toChatJson("test").toString().contains("project index"));
            assertTrue(request(Request.TALK).toApiJson("test").toString().contains("visitor"));
        }finally{server.stop(0);}
    }
}
