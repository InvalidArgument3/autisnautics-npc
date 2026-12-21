package dev.autisnautics.npc.voice;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class Synthesis {
    static final int MAX_BYTES = 48000 * 2 * 15;

    static String voice(String name, String masculineNames) {
        for (String selected : masculineNames.split(","))
            if (name.equalsIgnoreCase(selected.strip())) return "amy-masculine";
        return (name.hashCode() & 1) == 0 ? "amy-nano" : "kristin-nano";
    }

    static short[] request(int port, String name, String line) throws IOException {
        String voice = voice(name, System.getProperty("autisnautics_npc.masculine", ""));
        var url = URI.create("http://127.0.0.1:" + port + "/" + voice).toURL();
        var http = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        try {
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(500);
            http.setReadTimeout(4000);
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            byte[] body = line.getBytes(StandardCharsets.UTF_8);
            http.setFixedLengthStreamingMode(body.length);
            try (var out = http.getOutputStream()) {
                out.write(body);
            }
            if (http.getResponseCode() != 200 || !"audio/x-pcm".equals(http.getContentType()))
                throw new IOException("Invalid speech response");
            try (var in = http.getInputStream()) {
                byte[] data = in.readNBytes(MAX_BYTES + 1);
                if (data.length != http.getContentLengthLong()) throw new IOException("Invalid length");
                return frames(data);
            }
        } finally {
            http.disconnect();
        }
    }

    static short[] frames(byte[] data) throws IOException {
        if (data.length == 0 || data.length > MAX_BYTES || data.length % 2 != 0)
            throw new IOException("Invalid PCM");
        int count = data.length / 2;
        short[] pcm = new short[((count + 959) / 960) * 960];
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm, 0, count);
        return pcm;
    }
}
