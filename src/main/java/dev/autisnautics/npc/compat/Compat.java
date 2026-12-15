package dev.autisnautics.npc.compat;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.Set;

/**
 * Turns on what needs another mod. Every integration is optional: a missing mod is skipped, and one whose
 * insides have changed is logged and switched off rather than taking the server down.
 */
public final class Compat {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Set<String> BROKEN = new HashSet<>();

    private Compat() {}

    @FunctionalInterface
    interface Call<T> {
        T run() throws Exception;
    }

    public static void init() {
        if (loaded("openpartiesandclaims")) enable("Open Parties and Claims", OpacCompat::init);
        if (loaded("ftbteams")) enable("FTB Teams", FtbTeams::init);
        if (loaded("adventurers_harness")) enable("Adventurer's Harness", () -> GrappleTool.TOOLS.add(new HarnessGrapple()));
        if (loaded("yo_hooks")) enable("Yo Hooks", () -> GrappleTool.TOOLS.add(new YoHooksGrapple()));
        if (loaded("create")) enable("Create", Contraptions::init);
        // the compat layer shows Accessories' slots through Curios' API: the same slots twice, so ask only one of them
        if (loaded("curios") && !(loaded("accessories") && loaded("accessories_compat_layer"))) enable("Curios", CuriosSlots::init);
        if (loaded("accessories")) enable("Accessories", AccessoriesSlots::init);
        if (loaded("sophisticatedbackpacks")) enable("Sophisticated Backpacks", Packs::init);
        if (loaded("sable")) enable("Sable", SableCompat::init);
    }

    private static boolean loaded(String mod) {
        return ModList.get().isLoaded(mod);
    }

    private interface Init {
        void run() throws Exception;
    }

    private static void enable(String name, Init init) {
        try {
            init.run();
            LOG.info("[autisnautics_npc] {} support on", name);
        } catch (Exception | LinkageError e) {
            LOG.error("[autisnautics_npc] {} is installed but this version of it is not supported; bots will ignore it", name, e);
        }
    }

    /** Runs a call into another mod. The first failure is logged; the answer is then {@code otherwise}. */
    static <T> T attempt(String name, T otherwise, Call<T> call) {
        try {
            return call.run();
        } catch (Exception | LinkageError e) {
            if (BROKEN.add(name)) LOG.error("[autisnautics_npc] {} support failed", name, e);
            return otherwise;
        }
    }
}
