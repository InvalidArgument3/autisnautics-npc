package dev.autisnautics.npc.skin;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Asks Mojang for a player's skin, and MineSkin to sign the image behind a link. The server never opens the link
 * itself: it only hands the text to MineSkin, so a player cannot make the server reach into its own network.
 * Every reply is size limited, every wait has a deadline and redirects are not followed.
 */
public final class SkinLookup implements SkinSource {
    public static final int MAX_LINK = 1024;
    private static final int MAX_REPLY = 64 * 1024;
    /** Deliberately says nothing about who runs the server. */
    private static final String AGENT = "minecraft-npc-skins/1.0";

    private final String accounts, sessions, mineskin;
    private final Supplier<String> key;
    private final Duration request, signing, poll;
    private final HttpClient client;

    public SkinLookup(Supplier<String> mineskinKey) {
        this("https://api.mojang.com", "https://sessionserver.mojang.com", "https://api.mineskin.org", mineskinKey,
            Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofMillis(1500));
    }

    SkinLookup(String accounts, String sessions, String mineskin, Supplier<String> key,
               Duration request, Duration signing, Duration poll) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.mineskin = mineskin;
        this.key = key;
        this.request = request;
        this.signing = signing;
        this.poll = poll;
        var builder = HttpClient.newBuilder().connectTimeout(request).followRedirects(HttpClient.Redirect.NEVER);
        // Honour the standard -Dhttps.proxyHost settings; a new client does not on its own.
        var proxy = ProxySelector.getDefault();
        if (proxy != null) builder.proxy(proxy);
        this.client = builder.build();
    }

    public static boolean playerName(String name) {
        return name.matches("[A-Za-z0-9_]{1,16}");
    }

    /** An https address with a host and no password, short enough to pass on. */
    public static boolean link(String url) {
        if (url.length() > MAX_LINK || url.chars().anyMatch(c -> c <= ' ' || c >= 127)) return false;
        try {
            URI uri = new URI(url);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private record Reply(int status, JsonObject body) {}

    private Reply send(HttpRequest.Builder builder, long deadline) throws Failed {
        long left = Math.min(request.toNanos(), deadline - System.nanoTime());
        if (left <= 0) throw new Failed(Reason.SLOW);
        var sent = client.sendAsync(builder.timeout(Duration.ofNanos(left)).header("User-Agent", AGENT)
            .header("Accept", "application/json").build(), info -> new Capped());
        HttpResponse<byte[]> response;
        try {
            response = sent.get(left, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            sent.cancel(true);
            throw new Failed(Reason.SLOW);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof java.net.http.HttpConnectTimeoutException) throw new Failed(Reason.NETWORK);
            if (e.getCause() instanceof java.net.http.HttpTimeoutException) throw new Failed(Reason.SLOW);
            throw new Failed(Reason.NETWORK);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failed(Reason.NETWORK);
        }
        JsonObject body = new JsonObject();
        try {
            JsonElement parsed = JsonParser.parseString(new String(response.body(), StandardCharsets.UTF_8));
            if (parsed.isJsonObject()) body = parsed.getAsJsonObject();
        } catch (RuntimeException ignored) { /* an error page: the status says enough */ }
        return new Reply(response.statusCode(), body);
    }

    /** A reply body that stops the transfer once it is larger than anything these services send. */
    private static final class Capped implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> all = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int size;
        private boolean full;

        @Override public CompletionStage<byte[]> getBody() { return all.getBody(); }
        @Override public void onSubscribe(Flow.Subscription s) { subscription = s; all.onSubscribe(s); }
        @Override public void onError(Throwable t) { if (!full) all.onError(t); }
        @Override public void onComplete() { if (!full) all.onComplete(); }

        @Override public void onNext(List<ByteBuffer> buffers) {
            if (full) return;
            for (ByteBuffer buffer : buffers) size += buffer.remaining();
            if (size > MAX_REPLY) {
                full = true;
                subscription.cancel();
                all.onError(new IOException("reply too large"));
            } else all.onNext(buffers);
        }
    }

    @Override
    public Signed player(String name) throws Failed {
        if (!playerName(name)) throw new Failed(Reason.UNKNOWN_PLAYER);
        long deadline = System.nanoTime() + request.multipliedBy(2).toNanos();
        Reply account = send(HttpRequest.newBuilder(URI.create(accounts + "/users/profiles/minecraft/" + name)), deadline);
        if (account.status == 404 || account.status == 204) throw new Failed(Reason.UNKNOWN_PLAYER);
        check(account.status);
        String id = text(account.body, "id");
        if (id == null || !id.matches("[0-9a-fA-F]{32}")) throw new Failed(Reason.SERVICE);
        Reply profile = send(HttpRequest.newBuilder(URI.create(
            sessions + "/session/minecraft/profile/" + id + "?unsigned=false")), deadline);
        if (profile.status == 204 || profile.status == 404) throw new Failed(Reason.NO_SKIN);
        check(profile.status);
        if (profile.body.get("properties") instanceof com.google.gson.JsonArray properties) {
            for (JsonElement element : properties) {
                if (!element.isJsonObject() || !"textures".equals(text(element.getAsJsonObject(), "name"))) continue;
                String value = text(element.getAsJsonObject(), "value");
                String signature = text(element.getAsJsonObject(), "signature");
                if (value == null || signature == null) throw new Failed(Reason.SERVICE);
                if (!hasSkin(value)) throw new Failed(Reason.NO_SKIN);
                return new Signed(value, signature);
            }
        }
        throw new Failed(Reason.NO_SKIN);
    }

    /** Whether a textures property carries a skin of its own, not only a cape or nothing. */
    public static boolean hasSkin(String value) {
        try {
            var json = JsonParser.parseString(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8));
            return json.getAsJsonObject().getAsJsonObject("textures").has("SKIN");
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void check(int status) throws Failed {
        if (status == 429) throw new Failed(Reason.BUSY);
        if (status != 200) throw new Failed(Reason.SERVICE);
    }

    private static String text(JsonObject object, String member) {
        JsonElement e = object.get(member);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static JsonObject object(JsonObject object, String member) {
        return object.get(member) instanceof JsonObject o ? o : null;
    }

    // MineSkin v2, https://docs.mineskin.org: queue the link, poll the job, read the signed texture.

    @Override
    public Signed link(String url, Boolean slim) throws Failed {
        if (!link(url)) throw new Failed(Reason.BAD_LINK);
        long deadline = System.nanoTime() + signing.toNanos();
        var order = new JsonObject();
        order.addProperty("url", url);
        order.addProperty("visibility", "unlisted");
        if (slim != null) order.addProperty("variant", slim ? "slim" : "classic");
        JsonObject reply = mineskin("/v2/queue", order.toString(), deadline);
        while (true) {
            JsonObject skin = object(reply, "skin");
            if (skin != null) return texture(skin);
            JsonObject job = object(reply, "job");
            if (job == null) throw refused(reply);
            String status = text(job, "status"), id = text(job, "id"), result = text(job, "result");
            if ("failed".equals(status)) throw refused(reply);
            if ("completed".equals(status)) {
                JsonObject found = object(mineskin("/v2/skins/" + safe(result), null, deadline), "skin");
                if (found == null) throw new Failed(Reason.SERVICE);
                return texture(found);
            }
            if (deadline - System.nanoTime() <= poll.toNanos()) throw new Failed(Reason.SLOW);
            try {
                Thread.sleep(poll.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Failed(Reason.NETWORK);
            }
            reply = mineskin("/v2/queue/" + safe(id), null, deadline);
        }
    }

    /** Ids from a reply go into the next address, so they must be plain. */
    private static String safe(String id) throws Failed {
        if (id == null || !id.matches("[A-Za-z0-9-]{1,64}")) throw new Failed(Reason.SERVICE);
        return id;
    }

    private JsonObject mineskin(String path, String json, long deadline) throws Failed {
        var request = HttpRequest.newBuilder(URI.create(mineskin + path));
        if (json != null) request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        String secret = key.get();
        if (secret != null && secret.matches("[A-Za-z0-9_\\-.]{1,256}")) request.header("Authorization", "Bearer " + secret);
        Reply reply = send(request, deadline);
        if (reply.status == 429) throw new Failed(Reason.BUSY);
        if (reply.status >= 500 || reply.status == 401 || reply.status == 403) throw new Failed(Reason.SERVICE);
        if (reply.status >= 400) throw refused(reply.body);
        if (reply.status >= 300) throw new Failed(Reason.SERVICE);
        return reply.body;
    }

    /** MineSkin said no; its error code tells a bad image from its own trouble. */
    private static Failed refused(JsonObject reply) {
        if (reply.get("errors") instanceof com.google.gson.JsonArray errors && !errors.isEmpty()
                && errors.get(0).isJsonObject()) {
            String code = text(errors.get(0).getAsJsonObject(), "code");
            String message = text(errors.get(0).getAsJsonObject(), "message");
            if (code != null && code.matches("(?i).*(image|url|skin|dimension|size|file|content|download).*"))
                return new Failed(Reason.BAD_IMAGE, plain(message == null ? code : message));
        }
        return new Failed(Reason.SERVICE);
    }

    /** Text from outside goes to a player's chat: keep it short and printable. */
    private static String plain(String text) {
        String clean = text.replaceAll("[^ -~]", "").replaceAll("\\s+", " ").trim();
        return clean.length() > 120 ? clean.substring(0, 120) : clean;
    }

    private static Signed texture(JsonObject skin) throws Failed {
        JsonObject texture = object(skin, "texture");
        JsonObject data = texture == null ? null : object(texture, "data");
        String value = data == null ? null : text(data, "value");
        String signature = data == null ? null : text(data, "signature");
        if (value == null || signature == null || !hasSkin(value)) throw new Failed(Reason.SERVICE);
        return new Signed(value, signature);
    }
}
