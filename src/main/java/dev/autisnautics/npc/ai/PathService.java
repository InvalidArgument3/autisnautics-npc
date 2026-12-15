package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.path.AStar;
import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Path;
import dev.autisnautics.npc.think.Metrics;

import dev.ryanhcode.sable.companion.SubLevelAccess;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayDeque;

/**
 * Runs path searches for all bots on the server thread under a shared per-tick budget (nodes and
 * microseconds). A fixed pool of search contexts is reused, so searching allocates nothing per node and the
 * memory cost does not grow with the number of bots: extra requests wait in a queue.
 */
public final class PathService {
    private static final int SLOTS = 2;

    public static final class Request {
        final BotPlayer bot;
        final Goal goal;
        @Nullable final SubLevelAccess frame;
        final Vec3 goalInWorld;
        final int sx, sy, sz;
        final boolean allowBreak, allowPlace;
        @Nullable Path result;
        boolean done, cancelled, moving;
        int slot = -1;
        final long submitted = System.nanoTime();
        long spent;

        Request(BotPlayer bot, Goal goal, @Nullable SubLevelAccess frame, Vec3 goalInWorld, int sx, int sy, int sz, boolean allowBreak, boolean allowPlace) {
            this.bot = bot; this.goal = goal; this.frame = frame; this.goalInWorld = goalInWorld; this.sx = sx; this.sy = sy; this.sz = sz;
            this.allowBreak = allowBreak; this.allowPlace = allowPlace;
        }

        public boolean done() { return done; }
        @Nullable public Path result() { return result; }
        /** The path leads over or near a moving ship and is only good for a moment. */
        public boolean moving() { return moving; }
    }

    private final ArrayDeque<Request> queue = new ArrayDeque<>();
    private final Request[] active = new Request[SLOTS];
    private final AStar[] searches = new AStar[SLOTS];
    private final McPathWorld[] worlds = new McPathWorld[SLOTS];

    private final Metrics metrics;

    public PathService(Metrics metrics) {
        this.metrics = metrics;
        for (int i = 0; i < SLOTS; i++) {
            searches[i] = new AStar();
            worlds[i] = new McPathWorld();
        }
    }

    /**
     * Queue a search, replacing the bot's previous one.
     *
     * @param frame the ship whose plot coordinates the goal and start are in, null for the world
     */
    public Request submit(BotPlayer bot, Goal goal, @Nullable SubLevelAccess frame, Vec3 goalInWorld, int sx, int sy, int sz,
                          boolean allowBreak, boolean allowPlace) {
        cancel(bot);
        Request r = new Request(bot, goal, frame, goalInWorld, sx, sy, sz, allowBreak, allowPlace);
        queue.add(r);
        metrics.submitted();
        return r;
    }

    public void cancel(BotPlayer bot) {
        queue.removeIf(r -> {
            if (r.bot == bot) { r.cancelled = true; r.done = true; metrics.cancelled(); return true; }
            return false;
        });
        for (int i = 0; i < SLOTS; i++) {
            Request r = active[i];
            if (r != null && r.bot == bot) {
                r.cancelled = true;
                r.done = true;
                metrics.cancelled();
                finish(i);
            }
        }
    }

    public int queued() {
        return queue.size();
    }

    public void tick() {
        for (int i = 0; i < SLOTS; i++) {
            if (active[i] == null && !queue.isEmpty()) startNext(i);
        }
        int running = 0;
        for (Request r : active) if (r != null) running++;
        if (running == 0) return;

        int nodeBudget = NpcConfig.PATH_NODES_PER_TICK.get();
        long deadline = System.nanoTime() + NpcConfig.PATH_MAX_MICROS_PER_TICK.get() * 1000L;
        final int chunk = 256;
        boolean progress = true;
        while (nodeBudget > 0 && progress && System.nanoTime() < deadline) {
            progress = false;
            for (int i = 0; i < SLOTS; i++) {
                Request r = active[i];
                if (r == null) continue;
                long t = System.nanoTime();
                AStar.Status st = searches[i].step(Math.min(chunk, nodeBudget));
                r.spent += System.nanoTime() - t;
                nodeBudget -= chunk;
                progress = true;
                if (st != AStar.Status.RUNNING) {
                    r.result = st == AStar.Status.FOUND || st == AStar.Status.PARTIAL ? searches[i].result() : null;
                    r.moving = worlds[i].moving();
                    r.done = true;
                    metrics.searched(st == AStar.Status.FOUND ? Metrics.End.FOUND : st == AStar.Status.PARTIAL ? Metrics.End.PARTIAL : Metrics.End.FAILED,
                        r.spent, searches[i].expanded());
                    finish(i);
                    if (!queue.isEmpty()) startNext(i);
                }
            }
        }
    }

    private void startNext(int i) {
        Request r;
        do {
            r = queue.poll();
        } while (r != null && (r.cancelled || r.bot.isRemoved()));
        if (r == null) return;
        metrics.waited(System.nanoTime() - r.submitted);
        worlds[i].reset(r.bot, r.frame, r.goalInWorld, r.allowBreak, r.allowPlace);
        searches[i].start(worlds[i], r.goal, r.sx, r.sy, r.sz, NpcConfig.PATH_MAX_NODES.get());
        r.slot = i;
        active[i] = r;
    }

    private void finish(int i) {
        searches[i].cancel();
        worlds[i].release();
        active[i] = null;
    }
}
