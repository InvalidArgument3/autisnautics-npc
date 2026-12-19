package dev.autisnautics.npc.gametest;

import java.io.File;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.Services;
import net.minecraft.server.players.GameProfileCache;

/** Open Parties and Claims looks up UUIDs during startup. GameTestServer uses NO_SERVICES. */
public final class HeadlessProfiles {
    private HeadlessProfiles() {}

    /** NeoForge copies the selected functions before ServerAboutToStart, then creates batches afterwards. */
    @SuppressWarnings("unchecked")
    private static void selectTests(GameTestServer server) {
        String requested = System.getenv("NPC_RETEST");
        if (requested == null || requested.isBlank()) return;
        var names = new java.util.LinkedHashSet<>(java.util.List.of(requested.toLowerCase(java.util.Locale.ROOT).split(",")));
        try {
            var field = GameTestServer.class.getDeclaredField("testFunctions");
            field.setAccessible(true);
            var functions = (java.util.List<net.minecraft.gametest.framework.TestFunction>)field.get(server);
            var missing = new java.util.LinkedHashSet<>(names);
            for (var test : functions) missing.remove(test.testName().toLowerCase(java.util.Locale.ROOT));
            if (!missing.isEmpty() || names.isEmpty()) throw new IllegalArgumentException("Unknown GameTests " + missing);
            functions.removeIf(test -> !names.contains(test.testName().toLowerCase(java.util.Locale.ROOT)));
            System.out.println("NPC_RETEST selected " + functions.size() + " tests " + names);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Unable to select named GameTests", ex);
        }
    }

    public static void install(MinecraftServer server) {
        if (!(server instanceof GameTestServer gameTests)) return;
        selectTests(gameTests);
        if (server.getProfileCache() != null) return;
        net.minecraft.gametest.framework.GlobalTestReporter.replaceWith(new net.minecraft.gametest.framework.TestReporter() {
            @Override public void onTestFailed(net.minecraft.gametest.framework.GameTestInfo t) {
                System.err.println("NPC_TEST_FAILED " + t.getTestName() + " " + net.minecraft.Util.describeError(t.getError()));
            }
            @Override public void onTestSuccess(net.minecraft.gametest.framework.GameTestInfo t) {
                System.out.println("NPC_TEST_PASSED " + t.getTestName());
            }
        });
        try {
            var field = MinecraftServer.class.getDeclaredField("services");
            field.setAccessible(true);
            Services original = (Services) field.get(server);
            com.mojang.authlib.GameProfileRepository local = (names, callback) -> {
                for (String name : names) callback.onProfileLookupSucceeded(
                    new com.mojang.authlib.GameProfile(net.minecraft.core.UUIDUtil.createOfflinePlayerUUID(name), name));
            };
            var cache = new GameProfileCache(local, new File("gametest-usercache.json"));
            cache.setExecutor(server);
            field.set(server, new Services(original.sessionService(), original.servicesKeySet(), local, cache));
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Cannot install GameTest profile cache", ex);
        }
    }
}
