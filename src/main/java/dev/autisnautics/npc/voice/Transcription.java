package dev.autisnautics.npc.voice;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Loopback-only client for the local speech-to-text companion (tools/npc-listen.py). */
final class Transcription {
    static final int SAMPLE_RATE = 16000;
    static final int MAX_SECONDS = 10;
    static final int MAX_SAMPLES = SAMPLE_RATE * MAX_SECONDS;
    static final int MAX_RESPONSE_BYTES = 1024;

    /** Downsample 48 kHz mono PCM to 16 kHz mono with a 3-sample boxcar average. */
    static short[] downsample48to16(short[] pcm48) {
        int outLen = pcm48.length / 3;
        short[] out = new short[outLen];
        for (int i = 0; i < outLen; i++) {
            int base = i * 3;
            out[i] = (short) ((pcm48[base] + pcm48[base + 1] + pcm48[base + 2]) / 3);
        }
        return out;
    }

    static byte[] toLittleEndianPcm(short[] samples) throws IOException {
        if (samples.length == 0 || samples.length > MAX_SAMPLES)
            throw new IOException("Invalid PCM length");
        ByteBuffer buf = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        buf.asShortBuffer().put(samples);
        return buf.array();
    }

    static String request(int port, short[] pcm16) throws IOException {
        byte[] body = toLittleEndianPcm(pcm16);
        var url = URI.create("http://127.0.0.1:" + port + "/transcribe").toURL();
        var http = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
        try {
            http.setInstanceFollowRedirects(false);
            http.setConnectTimeout(500);
            http.setReadTimeout(5000);
            http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "audio/x-pcm");
            http.setFixedLengthStreamingMode(body.length);
            try (var out = http.getOutputStream()) {
                out.write(body);
            }
            if (http.getResponseCode() != 200)
                throw new IOException("Invalid transcription status " + http.getResponseCode());
            String type = http.getContentType();
            if (type == null || !type.toLowerCase(java.util.Locale.ROOT).startsWith("text/plain"))
                throw new IOException("Invalid transcription content type");
            try (var in = http.getInputStream()) {
                byte[] data = in.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (data.length > MAX_RESPONSE_BYTES) throw new IOException("Transcription too long");
                return new String(data, StandardCharsets.UTF_8).strip();
            }
        } finally {
            http.disconnect();
        }
    }
}
