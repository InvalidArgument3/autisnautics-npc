package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.path.AStar;
import dev.autisnautics.npc.think.Metrics;

import java.util.ArrayDeque;

/**
 * Searches that need the live world: near ships and contraptions, whose blocks are somewhere else than they seem, and
 * where a land claim makes exceptions for some blocks. They run on the server thread under a shared per-tick budget
 * (nodes and microseconds), two at a time; the rest wait in a queue.
 */
final class ServerThreadSearch {
    private static final int SLOTS = 2;

    private final ArrayDeque<PathService.Request> queue = new ArrayDeque<>();
    private final PathService.Request[] active = new PathService.Request[SLOTS];
    private final AStar[] searches = new AStar[SLOTS];
    private final McPathWorld[] worlds = new McPathWorld[SLOTS];

    private final Metrics metrics;

    ServerThreadSearch(Metrics metrics) {
        this.metrics = metrics;
        for (int i = 0; i < SLOTS; i++) {
            searches[i] = new AStar();
            worlds[i] = new McPathWorld();
        }
    }

    void submit(PathService.Request r) {
        queue.add(r);
    }

    void cancel(BotPlayer bot) {
        queue.removeIf(r -> {
            if (r.bot == bot) { r.cancelled = true; return true; }
            return false;
        });
        for (int i = 0; i < SLOTS; i++) {
            PathService.Request r = active[i];
            if (r != null && r.bot == bot) {
                r.cancelled = true;
                finish(i);
            }
        }
    }

    int queued() {
        return queue.size();
    }

    void tick() {
        for (int i = 0; i < SLOTS; i++) {
            if (active[i] == null && !queue.isEmpty()) startNext(i);
        }
        int running = 0;
        for (PathService.Request r : active) if (r != null) running++;
        if (running == 0) return;

        int nodeBudget = NpcConfig.PATH_NODES_PER_TICK.get();
        long deadline = System.nanoTime() + NpcConfig.PATH_MAX_MICROS_PER_TICK.get() * 1000L;
        final int chunk = 256;
        boolean progress = true;
        while (nodeBudget > 0 && progress && System.nanoTime() < deadline) {
            progress = false;
            for (int i = 0; i < SLOTS; i++) {
                PathService.Request r = active[i];
                if (r == null) continue;
                long t = System.nanoTime();
                AStar.Status st = searches[i].step(Math.min(chunk, nodeBudget));
                r.spent += System.nanoTime() - t;
                nodeBudget -= chunk;
                progress = true;
                if (st != AStar.Status.RUNNING) {
                    r.moving = worlds[i].moving();
                    r.finish(st == AStar.Status.FOUND || st == AStar.Status.PARTIAL ? searches[i].result() : null);
                    metrics.searched(st == AStar.Status.FOUND ? Metrics.End.FOUND : st == AStar.Status.PARTIAL ? Metrics.End.PARTIAL : Metrics.End.FAILED,
                        r.spent, searches[i].expanded());
                    finish(i);
                    if (!queue.isEmpty()) startNext(i);
                }
            }
        }
    }

    private void startNext(int i) {
        PathService.Request r;
        do {
            r = queue.poll();
        } while (r != null && (r.cancelled || r.bot.isRemoved()));
        if (r == null) return;
        metrics.waited(System.nanoTime() - r.submitted);
        worlds[i].reset(r.bot, r.frame, r.goalInWorld, r.allowBreak, r.allowPlace);
        searches[i].start(worlds[i], r.goal, r.sx, r.sy, r.sz, NpcConfig.PATH_MAX_NODES.get());
        active[i] = r;
    }

    private void finish(int i) {
        searches[i].cancel();
        worlds[i].release();
        active[i] = null;
    }
}
