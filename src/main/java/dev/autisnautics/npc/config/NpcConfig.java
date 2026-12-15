package dev.autisnautics.npc.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Server config (world/serverconfig/autisnautics_npc-server.toml). */
public final class NpcConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue MAX_BOTS_PER_PLAYER;
    public static final ModConfigSpec.IntValue PATH_NODES_PER_TICK;
    public static final ModConfigSpec.IntValue PATH_MAX_NODES;
    public static final ModConfigSpec.IntValue PATH_MAX_MICROS_PER_TICK;
    public static final ModConfigSpec.IntValue WORKER_THREADS;
    public static final ModConfigSpec.IntValue SNAPSHOT_MICROS_PER_TICK;
    public static final ModConfigSpec.IntValue SNAPSHOT_SECTIONS;
    public static final ModConfigSpec.BooleanValue REMOTE_ENABLED;
    public static final ModConfigSpec.ConfigValue<String> REMOTE_ADDRESS;
    public static final ModConfigSpec.IntValue REMOTE_PORT;
    public static final ModConfigSpec.IntValue REMOTE_MAX;
    public static final ModConfigSpec.IntValue REMOTE_TIMEOUT;
    public static final ModConfigSpec.IntValue FULL_DETAIL_DISTANCE;
    public static final ModConfigSpec.IntValue FAR_SCAN_INTERVAL;
    public static final ModConfigSpec.IntValue FAR_IDLE_INTERVAL;
    public static final ModConfigSpec.BooleanValue TRACK_FOR_BOTS;
    public static final ModConfigSpec.BooleanValue ALLOW_BREAKING;
    public static final ModConfigSpec.BooleanValue ALLOW_PLACING;
    public static final ModConfigSpec.IntValue TICKET_RADIUS;
    public static final ModConfigSpec.IntValue IDLE_SLEEP_DISTANCE;
    public static final ModConfigSpec.BooleanValue SLEEP_WHEN_OWNER_OFFLINE;
    public static final ModConfigSpec.IntValue RESPAWN_DELAY_TICKS;
    public static final ModConfigSpec.BooleanValue DROP_ITEMS_ON_DEATH;
    public static final ModConfigSpec.BooleanValue USE_GRAPPLES;
    public static final ModConfigSpec.IntValue CRAFT_SEARCH_RADIUS;
    public static final ModConfigSpec.BooleanValue MINE_UNSEEN_ORE;
    public static final ModConfigSpec.IntValue MINE_LENGTH;
    public static final ModConfigSpec.IntValue CRAFT_MAX_PLAN_MILLIS;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("bots");
        MAX_BOTS_PER_PLAYER = b.comment("How many bots one player may own.").defineInRange("maxBotsPerPlayer", 4, 0, 256);
        TICKET_RADIUS = b.comment("Chunk ticket radius a working bot keeps around itself (3 = the 3x3 chunks around it tick).")
            .defineInRange("ticketRadius", 3, 2, 8);
        IDLE_SLEEP_DISTANCE = b.comment("A bot with no work (stay, or follow with the owner far away) is saved and removed from the world",
                "when no real player is within this many blocks, and comes back when one is. 0 disables.")
            .defineInRange("idleSleepDistance", 128, 0, 4096);
        SLEEP_WHEN_OWNER_OFFLINE = b.comment("Save and remove a player's bots while that player is offline.")
            .define("sleepWhenOwnerOffline", true);
        RESPAWN_DELAY_TICKS = b.comment("Ticks after death before a bot respawns next to its owner.").defineInRange("respawnDelayTicks", 100, 20, 72000);
        DROP_ITEMS_ON_DEATH = b.comment("true: a dying bot drops its items and experience like a player (the keepInventory gamerule still applies).",
                "false: it keeps everything, including Curios and other accessory slots, and respawns with it.")
            .define("dropItemsOnDeath", true);
        b.pop();
        b.push("thinking");
        WORKER_THREADS = b.comment("Threads that search paths and look for blocks for the bots. 0: chosen by the number of processors, at most 4.",
                "-1: path searches run on the server thread, within the limits below.").worldRestart().defineInRange("workerThreads", 0, -1, 64);
        SNAPSHOT_MICROS_PER_TICK = b.comment("Time per tick the server thread may spend on copying parts of the world for those threads, in microseconds.")
            .defineInRange("snapshotMicrosPerTick", 2000, 100, 50000);
        SNAPSHOT_SECTIONS = b.comment("How many 16x16x16 sections of the world to keep copies of, about 5 kB each.").defineInRange("snapshotSections", 16384, 256, 1000000);
        b.pop();
        b.push("remote");
        REMOTE_ENABLED = b.comment("Let brain processes on other computers do the thinking above (java -jar <this jar> --server host:port).",
                "They need the secret in config/autisnautics_npc-brain.secret, which is made when this is first switched on.").worldRestart().define("enabled", false);
        REMOTE_ADDRESS = b.comment("The address of this computer to wait on. 127.0.0.1: only this computer itself, for example through an SSH tunnel.",
                "Others can connect if it is an address in your network. Do not open it to the internet.").worldRestart().define("bindAddress", "127.0.0.1");
        REMOTE_PORT = b.worldRestart().defineInRange("port", 25585, 1, 65535);
        REMOTE_MAX = b.comment("How many may be connected at once.").worldRestart().defineInRange("maxBrains", 8, 1, 64);
        REMOTE_TIMEOUT = b.comment("A question that a brain has not answered after this many milliseconds goes to the server's own threads, and that brain gets a rest.")
            .worldRestart().defineInRange("timeoutMillis", 1000, 100, 30000);
        b.pop();
        b.push("bodies");
        FULL_DETAIL_DISTANCE = b.comment("Bots with a real player (spectators count) within this many blocks tick exactly like players, and so do bots that fight, were just hurt, ride,",
                "swim, or use an item, wherever they are. Others are far bots, see below. -1: all bots always tick like players.").defineInRange("fullDetailDistance", 64, -1, 1024);
        FAR_SCAN_INTERVAL = b.comment("Far bots look for items to pick up and entities to push every so many ticks. 1: every tick, like players.").defineInRange("farScanInterval", 4, 1, 20);
        FAR_IDLE_INTERVAL = b.comment("Far bots that stand where they were told to, with nothing to do, full health and no effects, tick every so many ticks. 1: every tick, like players.")
            .defineInRange("farIdleTickInterval", 4, 1, 20);
        TRACK_FOR_BOTS = b.comment("Keep lists of the chunks and entities that a client of the bot would have to know about. Bots have no client, so nothing needs them,",
                "unless another mod relies on them for every player. Who sees the bots is not affected.").worldRestart().define("trackForBots", false);
        b.pop();
        b.push("pathfinding");
        PATH_NODES_PER_TICK = b.comment("Search nodes expanded per server tick by searches that have to run on the server thread (near ships and contraptions, and where land claims make exceptions).").defineInRange("nodesPerTick", 4000, 100, 200000);
        PATH_MAX_NODES = b.comment("Nodes one search may expand before it settles for a partial path.").defineInRange("maxNodes", 20000, 1000, 1000000);
        PATH_MAX_MICROS_PER_TICK = b.comment("Hard time budget for those searches per tick, in microseconds.").defineInRange("maxMicrosPerTick", 2500, 100, 50000);
        ALLOW_BREAKING = b.comment("Bots may break blocks that are in their way.").define("allowBreaking", true);
        ALLOW_PLACING = b.comment("Bots may tower up and bridge with scaffold blocks from their inventory.").define("allowPlacing", true);
        USE_GRAPPLES = b.comment("Bots that carry a Yo Hooks hook or wear a fuelled Adventurer's Harness may use it to reach places",
                "they cannot walk to, or that are much quicker to grapple to.").define("useGrapples", true);
        b.pop();
        b.push("crafting");
        CRAFT_SEARCH_RADIUS = b.comment("How far around the place where it was asked a bot looks for material, in blocks (all heights, loaded chunks only).")
            .defineInRange("searchRadius", 48, 8, 128);
        MINE_UNSEEN_ORE = b.comment("false: bots only go for ore they can see, in the open or in a cave they can get to. When a craft order needs ore and",
                "none is in sight, the bot digs a mine at a level where there is some and takes what it uncovers. Stone, dirt and the like are not affected.",
                "true: bots know where all ore is and dig straight to it, which is much quicker.")
            .define("mineUnseenOre", false);
        MINE_LENGTH = b.comment("How many blocks of tunnel a bot digs for one sort of ore before it gives up.").defineInRange("mineLength", 400, 16, 10000);
        CRAFT_MAX_PLAN_MILLIS = b.comment("Give up planning a craft order after this long. Planning runs on its own thread, so this does not hold up the server.")
            .defineInRange("maxPlanMillis", 5000, 100, 60000);
        b.pop();
        SPEC = b.build();
    }

    private NpcConfig() {}
}
