package dev.autisnautics.npc.voice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VoiceCommandTest {
    @Test void downsamplesThreeToOne() {
        short[] out = Transcription.downsample48to16(new short[]{100, 200, 300, -30, 0, 30, 999});
        assertArrayEquals(new short[]{200, 0}, out);
    }

    @Test void encodesLittleEndianAndRejectsBounds() throws IOException {
        byte[] bytes = Transcription.toLittleEndianPcm(new short[]{Short.MIN_VALUE, Short.MAX_VALUE});
        assertArrayEquals(new byte[]{0, -128, -1, 127}, bytes);
        assertThrows(IOException.class, () -> Transcription.toLittleEndianPcm(new short[0]));
        assertThrows(IOException.class, () -> Transcription.toLittleEndianPcm(new short[Transcription.MAX_SAMPLES + 1]));
    }

    @Test void transcribesLoopbackAndRejectsBadResponses() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/transcribe", request -> {
            try (request) {
                byte[] audio = request.getRequestBody().readAllBytes();
                if (audio.length == 4) {
                    request.getResponseHeaders().add("Location", "/other");
                    request.sendResponseHeaders(302, -1);
                    return;
                }
                if (audio.length == 6) {
                    request.getResponseHeaders().add("Content-Type", "application/json");
                    byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                    request.sendResponseHeaders(200, body.length);
                    request.getResponseBody().write(body);
                    return;
                }
                request.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
                byte[] body = "  Ada, come here  ".getBytes(StandardCharsets.UTF_8);
                request.sendResponseHeaders(200, body.length);
                request.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            assertEquals("Ada, come here", Transcription.request(port, new short[]{1, 2, 3, 4}));
            assertThrows(IOException.class, () -> Transcription.request(port, new short[]{1, 2}));
            assertThrows(IOException.class, () -> Transcription.request(port, new short[]{1, 2, 3}));
        } finally {
            server.stop(0);
        }
    }

    @Test void endpointerCapturesSpeechWithPreRollAndSilenceCut() {
        var buf = new UtteranceBuffer();
        short[] quiet = new short[320];
        short[] loud = new short[320];
        Arrays.fill(loud, (short) 4000);

        long t = 0;
        for (int i = 0; i < 20; i++) assertNull(buf.push(quiet, t += 20_000_000L));
        assertFalse(buf.isSpeaking());

        // Single loud block does not trigger onset.
        assertNull(buf.push(loud, t += 20_000_000L));
        assertFalse(buf.isSpeaking());

        // Second consecutive loud block starts speech with pre-roll attached.
        assertNull(buf.push(loud, t += 20_000_000L));
        assertTrue(buf.isSpeaking());

        for (int i = 0; i < 10; i++) assertNull(buf.push(loud, t += 20_000_000L));

        short[] done = null;
        for (int i = 0; i < 30 && done == null; i++) {
            done = buf.push(quiet, t += 20_000_000L);
        }
        assertNotNull(done);
        assertFalse(buf.isSpeaking());
        assertTrue(done.length >= UtteranceBuffer.MIN_SAMPLES + UtteranceBuffer.PRE_ROLL_SAMPLES);
    }

    @Test void endpointerFlushesOnPttReleaseAndIdleTimeout() {
        var buf = new UtteranceBuffer();
        short[] loud = new short[320];
        Arrays.fill(loud, (short) 5000);

        long t = 1_000_000_000L;
        for (int i = 0; i < 12; i++) assertNull(buf.push(loud, t += 20_000_000L));
        short[] flushed = buf.flush();
        assertNotNull(flushed);
        assertEquals(12 * 320, flushed.length);
        assertNull(buf.flush());

        for (int i = 0; i < 12; i++) assertNull(buf.push(loud, t += 20_000_000L));
        assertNull(buf.flushIfIdle(t + 100_000_000L, 600_000_000L));
        short[] timedOut = buf.flushIfIdle(t + 650_000_000L, 600_000_000L);
        assertNotNull(timedOut);
        assertEquals(12 * 320, timedOut.length);
    }

    @Test void endpointerCapsMaximumLength() {
        var buf = new UtteranceBuffer();
        short[] loud = new short[320];
        Arrays.fill(loud, (short) 4000);
        short[] done = null;
        for (int i = 0; i < 450 && done == null; i++) {
            done = buf.push(loud, i * 20_000_000L);
        }
        assertNotNull(done);
        assertEquals(UtteranceBuffer.MAX_SAMPLES, done.length);
    }

    @Test void cleansTranscriptAndMatchesTargets() {
        assertNull(VoiceTarget.clean("   "));
        assertNull(VoiceTarget.clean("..."));
        assertNull(VoiceTarget.clean("[BLANK_AUDIO]"));
        assertNull(VoiceTarget.clean("(music)"));
        assertEquals("Hey Ada, mine iron", VoiceTarget.clean("  Hey   Ada,\nmine iron "));

        List<String> bots = List.of("Ada", "Adaline", "Iris");
        assertEquals(new VoiceTarget.Named("Ada", "mine iron"),
            VoiceTarget.matchNamed("tell Ada to mine iron", bots));
        assertEquals(new VoiceTarget.Named("Ada", "come here"),
            VoiceTarget.matchNamed("Hey Ada, come here", bots));
        assertEquals(new VoiceTarget.Named("Adaline", "stop"),
            VoiceTarget.matchNamed("Adaline: stop", bots));
        assertEquals(new VoiceTarget.Named("Iris", ""),
            VoiceTarget.matchNamed("Hey Iris!", bots));
        assertEquals(new VoiceTarget.Named("Ada", "come over here Ada"),
            VoiceTarget.matchNamed("come over here Ada", bots));
        assertNull(VoiceTarget.matchNamed("mine some iron", bots));
        assertNull(VoiceTarget.matchNamed("adamantite is cool", bots));
    }

    @Test void selectsNearbyConnectedListeners() {
        var owner = java.util.UUID.randomUUID();
        var nearby = java.util.UUID.randomUUID();
        var boundary = java.util.UUID.randomUUID();
        var tooFar = java.util.UUID.randomUUID();
        var otherDim = java.util.UUID.randomUUID();
        var disconnected = java.util.UUID.randomUUID();
        var busy = java.util.UUID.randomUUID();

        var candidates = List.of(
            new VoiceTarget.ListenerCandidate(owner, "minecraft:overworld", 4.0, true, false),
            new VoiceTarget.ListenerCandidate(nearby, "minecraft:overworld", 100.0, true, false),
            new VoiceTarget.ListenerCandidate(boundary, "minecraft:overworld", 48.0 * 48.0, true, false),
            new VoiceTarget.ListenerCandidate(tooFar, "minecraft:overworld", 48.0 * 48.0 + 0.01, true, false),
            new VoiceTarget.ListenerCandidate(otherDim, "minecraft:the_nether", 1.0, true, false),
            new VoiceTarget.ListenerCandidate(disconnected, "minecraft:overworld", 1.0, false, false),
            new VoiceTarget.ListenerCandidate(busy, "minecraft:overworld", 1.0, true, true)
        );

        assertEquals(java.util.Set.of(owner, nearby, boundary),
            VoiceTarget.selectListeners(candidates, "minecraft:overworld", 48.0, 8));
        assertEquals(java.util.Set.of(owner, nearby),
            VoiceTarget.selectListeners(candidates, "minecraft:overworld", 48.0, 2));
        assertEquals(java.util.Set.of(),
            VoiceTarget.selectListeners(candidates, "minecraft:overworld", 48.0, 0));
    }
}
