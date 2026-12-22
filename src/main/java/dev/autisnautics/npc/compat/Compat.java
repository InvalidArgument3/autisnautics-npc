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
        if (loaded("createornithopterglider")) enable("Ornithopter", Ornithopter::init);
        if (loaded("polymorph")) enable("Polymorph", Polymorph::init);
        if (loaded("caelus")) enable("Caelus", CaelusFlight::init);
        if (loaded("immersiveengineering")) enable("Immersive Engineering toolbox", EngineeringToolbox::init);
        if (loaded("treechop")) enable("HT TreeChop", TreeChop::init);
        if (loaded("cobblemon")) enable("Cobblemon", Cobble::init);
        if (loaded("logprot")) enable("LogProt", LoginProtection::init);
        if (loaded("neoorigins")) enable("NeoOrigins", NeoOrigins::init);
        if (loaded("simplyswords")) enable("Simply Swords", SwordAbilities::init);
        if (loaded("bettercombat")) enable("Better Combat", Swings::init);
        if (loaded("openpartiesandclaims")) enable("Open Parties and Claims", OpacCompat::init);
        if (loaded("ftbteams")) enable("FTB Teams", FtbTeams::init);
        if (loaded("adventurers_harness")) enable("Harness fuel", HarnessFuel::init);
        if (loaded("adventurers_harness")) enable("Harness storage", HarnessStorage::init);
        if (loaded("adventurers_harness")) enable("Harness mining", HarnessDrill::init);
        if (loaded("adventurers_harness")) enable("Adventurer's Harness", () -> GrappleTool.TOOLS.add(new HarnessGrapple(false)));
        if (loaded("adventurers_harness")) enable("Harness swing", HarnessSwing::init);
        if (loaded("adventurers_harness")) enable("Harness slingshot", () -> GrappleTool.TOOLS.add(new HarnessGrapple(true)));
        if (loaded("adventurers_harness")) enable("Harness climbing", HarnessClimb::init);
        if (loaded("yo_hooks")) enable("Yo Hooks", () -> GrappleTool.TOOLS.add(new YoHooksGrapple()));
        if (loaded("irons_spellbooks")) enable("Iron's Spellbooks", Spells::init);
        if (loaded("irons_artifice")) enable("Iron's Arms & Artifice", Guns::init);
        if (loaded("create_jetpack")) enable("Create Jetpack", Jetpacks::init);
        if (loaded("vc_gliders")) enable("VC Gliders", Gliders::init);
        if (loaded("artifacts")) enable("Artifacts", ArtifactActions::init);
        if (loaded("artifacts")) enable("Digging Claws", DiggingClaws::init);
        if (loaded("nuclearcraftneohaul")) {
            enable("NuclearCraft radiation", Radiation::init);
            enable("NuclearCraft medicine", Radiation::initMedicine);
        }
        if (loaded("tide")) enable("Tide fish satchel", FishSatchel::init);
        if (loaded("tide")) enable("Tide bait", TideBait::init);
        if (loaded("roots")) enable("Roots storage", RootsStorage::init);
        if (loaded("neovitae")) enable("NeoVitae sigils", Sigils::init);
        if (loaded("enigmaticlegacyplus")) enable("Enigmatic scrolls", EnigmaticScrolls::init);
        if (loaded("enigmaticlegacyplus")) enable("Ender Ring", EnderRing::init);
        if (loaded("enigmaticlegacyplus")) enable("Antique Book Bag", AntiqueBooks::init);
        if (loaded("enigmaticlegacyplus")) enable("Enigmatic spellstones", Spellstones::init);
        if (loaded("enigmaticlegacyplus")) enable("Magnetic Ring", MagneticRing::init);
        if (loaded("artifacts")) enable("Helium Flamingo", AirSwim::init);
        if (loaded("create")) enable("Create diving", Diving::init);
        if (loaded("ae2")) enable("AE2", MeTerminals::init);
        if (loaded("create")) enable("Create", Contraptions::init);
        if (loaded("create")) enable("Create docking", Contraptions::initDock);
        // the compat layer shows Accessories' slots through Curios' API: the same slots twice, so ask only one of them
        if (loaded("curios") && !(loaded("accessories") && loaded("accessories_compat_layer"))) enable("Curios", CuriosSlots::init);
        if (loaded("accessories")) enable("Accessories", AccessoriesSlots::init);
        if (loaded("sophisticatedbackpacks")) enable("Sophisticated Backpacks", Packs::init);
        if (loaded("sable")) enable("Sable", SableCompat::init);
        if (loaded("patchouli")) enable("Patchouli", PatchouliGuide::init);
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
