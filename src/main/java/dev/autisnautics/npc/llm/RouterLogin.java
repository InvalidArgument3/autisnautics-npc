package dev.autisnautics.npc.llm;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;

/** OpenRouter's copy-code flow. No listener, disk cache or Minecraft packets. */
public final class RouterLogin {
    private final String verifier;
    private final Base64.Encoder encoder=Base64.getUrlEncoder().withoutPadding();
    public RouterLogin() {
        byte[] bytes=new byte[32];
        new SecureRandom().nextBytes(bytes);
        verifier=encoder.encodeToString(bytes);
    }
    public URI browser(){
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return URI.create("https://openrouter.ai/auth?code_challenge_method=S256&code_challenge="+encoder.encodeToString(digest));
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    public CompletableFuture<String> redeem(String code){
        var body=new JsonObject();
        body.addProperty("code",code.strip());
        body.addProperty("code_verifier",verifier);
        body.addProperty("code_challenge_method","S256");
        var request=HttpRequest.newBuilder(URI.create("https://openrouter.ai/api/v1/auth/keys"))
            .timeout(Duration.ofSeconds(30)).header("Content-Type","application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
        return HttpClient.newHttpClient().sendAsync(request,HttpResponse.BodyHandlers.ofString()).thenApply(response->{
            if(response.statusCode()/100!=2)throw new IllegalStateException("Authorization failed");
            var key=JsonParser.parseString(response.body()).getAsJsonObject().get("key").getAsString();
            if(key.isBlank())throw new IllegalArgumentException();
            return key;
        });
    }
}
