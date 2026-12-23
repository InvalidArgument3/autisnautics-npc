package dev.autisnautics.npc.llm;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public final class ModelCatalog {
    private ModelCatalog(){}
    public static List<String> parse(Providers provider,String body){
        boolean cli=provider==Providers.CODEX;
        var rows=JsonParser.parseString(body).getAsJsonObject().getAsJsonArray(cli?"models":"data");
        var ids=new TreeSet<String>();
        if(cli)ids.add(LlmService.ASTRA);
        for(var row:rows){
            if(!row.isJsonObject())continue;
            var id=row.getAsJsonObject().get(cli?"slug":"id");
            if(id==null || !id.isJsonPrimitive())continue;
            String value=id.getAsString();
            if(!value.matches("[A-Za-z0-9][A-Za-z0-9._:/+-]{0,119}"))continue;
            if(cli && !value.startsWith("gpt-"))continue;
            if(provider==Providers.CLAUDE_ROUTER && !value.startsWith("anthropic/claude-"))continue;
            ids.add(value);
        }
        return List.copyOf(ids);
    }

    public static CompletableFuture<List<String>> fetch(Providers p,String endpoint,String key){
        return CompletableFuture.supplyAsync(()->{
            try{
                if(p==Providers.CODEX)return parse(p,Files.readString(Path.of(System.getProperty("user.home"),".codex/models_cache.json")));
                if(p==Providers.GEMINI_LOGIN)return List.of("auto","gemini-2.5-pro","gemini-2.5-flash");
                if(p==Providers.GROK_LOGIN)return List.of("auto","grok-code-fast-1","grok-4");
                if(p!=Providers.CUSTOM && !endpoint.equals(p.endpoint))throw new IllegalArgumentException();
                String validated=Providers.validate(endpoint);
                String url=validated.endsWith("/models")?validated:validated.replaceFirst("/(chat/completions|messages)$","/models");
                var b=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12));
                if(endpoint.endsWith("/messages"))b.header("anthropic-version","2023-06-01").header("x-api-key",key);
                else if(!key.isBlank() && !p.router())b.header("Authorization","Bearer "+key);
                var res=HttpClient.newHttpClient().send(b.build(),HttpResponse.BodyHandlers.ofInputStream());
                try(var in=res.body()){
                    if(res.statusCode()!=200)throw new IllegalArgumentException();
                    return parse(p,new String(in.readNBytes(4000000),java.nio.charset.StandardCharsets.UTF_8));
                }
            }catch(Exception e){return p==Providers.CODEX?List.of(LlmService.ASTRA):List.of();}
        });
    }

    public static CompletableFuture<String> signIn(){
        return CompletableFuture.supplyAsync(()->{
            try{
                String cli=Path.of(System.getProperty("user.home"),".local/bin/codex").toString();
                if(!signedIn(cli)){
                    var login=new ProcessBuilder(cli,"login").redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                    login.getOutputStream().close();
                    if(!login.waitFor(180,TimeUnit.SECONDS))login.destroyForcibly();
                    if(!signedIn(cli))return "Sign-in incomplete. Run codex login in a terminal.";
                }
                return LlmService.bridgeKey().isEmpty()?"Signed in. Install the NPC bridge.":"Signed in with ChatGPT. Test or enable.";
            }catch(Exception e){return "Check local Codex installation and login.";}
        });
    }
    private static boolean signedIn(String cli)throws Exception{
        var p=new ProcessBuilder(cli,"login","status").redirectErrorStream(true).start();
        if(!p.waitFor(6,TimeUnit.SECONDS)){p.destroyForcibly();return false;}
        return p.exitValue()==0 && new String(p.getInputStream().readNBytes(4096)).contains("Logged in using ChatGPT");
    }
}
