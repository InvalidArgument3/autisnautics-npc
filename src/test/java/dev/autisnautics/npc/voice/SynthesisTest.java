package dev.autisnautics.npc.voice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class SynthesisTest {
    @Test void onlySelectedNamesUseMasculinePreset() {
        assertEquals("amy-nano", Synthesis.voice("Ada", "Iris"));
        assertEquals("kristin-nano", Synthesis.voice("Iris", ""));
        assertEquals("amy-masculine", Synthesis.voice("Iris", "Bob, iris "));
        assertEquals("amy-nano", Synthesis.voice("Ada", "Adam"));
    }

    @Test void signedLittleEndianWithFinalFramePadding() throws IOException {
        short[] samples = Synthesis.frames(new byte[]{0, -128, -1, 127});
        assertEquals(960, samples.length);
        assertEquals(Short.MIN_VALUE, samples[0]);
        assertEquals(Short.MAX_VALUE, samples[1]);
        assertEquals(0, samples[959]);
        assertEquals(960, Synthesis.frames(new byte[1920]).length);
        assertEquals(1920, Synthesis.frames(new byte[1922]).length);
    }

    @Test void rejectsInvalidAudio() {
        for (int size : new int[]{0, 3, Synthesis.MAX_BYTES + 2})
            assertThrows(IOException.class, () -> Synthesis.frames(new byte[size]));
    }

    @Test void sanitizeSkipsDebugAndStatusLines() {
        assertNull(Synthesis.sanitize(null));
        assertNull(Synthesis.sanitize("   "));
        assertNull(Synthesis.sanitize("Steps: diamond 1 minecraft:diamond_ore after []"));
        assertNull(Synthesis.sanitize("plan: mine iron"));
        assertNull(Synthesis.sanitize("Working on inventory totals (minecraft:diamond=1)"));
        assertNull(Synthesis.sanitize("Retry in 10s. Failed Milestone stock not reached."));
        assertNull(Synthesis.sanitize("  RETRY IN 5s"));
    }

    @Test void sanitizeHumanizesIdsAndPunctuation() {
        assertEquals("Found diamond ore", Synthesis.sanitize("Found minecraft:diamond_ore"));
        assertEquals("Need ores diamond", Synthesis.sanitize("Need #c:ores/diamond"));
        assertEquals("Using crushing wheel", Synthesis.sanitize("Using create:crushing_wheel"));
        assertEquals("Got iron ingot", Synthesis.sanitize("Got [iron_ingot] ()"));
        assertEquals("Hello there!", Synthesis.sanitize("  Hello   there!  "));
        assertNull(Synthesis.sanitize("[] () {}"));
    }

    @Test void routesVoicesAndRejectsRedirects() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", request -> {
            try (request) {
                String line = new String(request.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (line.equals("redirect")) {
                    request.getResponseHeaders().add("Location", "/amy-nano");
                    request.sendResponseHeaders(302, -1);
                    return;
                }
                request.getResponseHeaders().add("Content-Type", "audio/x-pcm");
                request.sendResponseHeaders(200, 2);
                request.getResponseBody().write(new byte[]{
                    (byte) (request.getRequestURI().getPath().equals("/amy-nano") ? 1 : 2), 0});
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            assertEquals(1, Synthesis.request(port, "B", "hello")[0]);
            assertEquals(2, Synthesis.request(port, "A", "hello")[0]);
            assertThrows(IOException.class, () -> Synthesis.request(port, "B", "redirect"));
        } finally {
            server.stop(0);
        }
    }
}
