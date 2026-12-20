package dev.autisnautics.npc.think;

import dev.autisnautics.npc.path.AStar;
import dev.autisnautics.npc.path.Path;

import java.util.Arrays;
import java.util.function.IntFunction;

/**
 * Answers {@link Job}s. Every worker thread, here or in a remote process, has one, and keeps its arrays from job to job.
 * Looks at snapshots only.
 */
public final class Thinker {
    private final Kinds kinds;
    private final IntFunction<Terrain> terrains;
    private final IntFunction<Tools> tools;
    private final AStar search = new AStar();
    private final SnapshotWorld world;
    private final BlockScan scan;

    public Thinker(Kinds kinds, IntFunction<Terrain> terrains, IntFunction<Tools> tools) {
        this.kinds = kinds;
        this.terrains = terrains;
        this.tools = tools;
        this.world = new SnapshotWorld(kinds);
        this.scan = new BlockScan(kinds);
    }

    public Answer answer(Job job) {
        try {
            Terrain t = terrains.apply(job.terrain());
            if (t == null) return new Answer.Broken("no such terrain");
            return switch (job) {
                case Job.Route r -> route(t, r);
                case Job.Scan s -> scan.run(t, tools.apply(s.tools()), s);
                case Job.Count c -> count(t, c);
                case Job.Check c -> check(t, c);
            };
        } catch (RuntimeException e) {
            return new Answer.Broken(e.toString());
        }
    }

    private Answer route(Terrain t, Job.Route r) {
        world.reset(t, tools.apply(r.tools()), r);
        search.start(world, r.goal(), r.x(), r.y(), r.z(), r.maxNodes(), r.known());
        AStar.Status st = search.step(Integer.MAX_VALUE);
        int nodes = search.expanded();
        // a way that was found is good, even if there might be a shorter one through what was not looked up
        Answer.Need need = st == AStar.Status.FOUND || r.last() ? null : world.need();
        Path p = need == null && (st == AStar.Status.FOUND || st == AStar.Status.PARTIAL) ? search.result() : null;
        search.cancel();
        return need != null ? need : routed(p, nodes);
    }

    private Answer.Routed routed(Path p, int nodes) {
        long[] keys = new long[8];
        int n = 0;
        for (int i = 0; p != null && i < p.length(); i++) {
            for (int dy = -1; dy <= 1; dy += 2) { // the floor and the head; the feet are in one of the two
                long k = Section.key(p.x[i] >> 4, p.y[i] + dy >> 4, p.z[i] >> 4);
                boolean known = false;
                for (int j = n - 1; j >= 0 && !known; j--) known = keys[j] == k;
                if (known) continue;
                if (n == keys.length) keys = Arrays.copyOf(keys, n * 2);
                keys[n++] = k;
            }
        }
        long[] stamps = new long[n];
        for (int i = 0; i < n; i++) {
            Section s = world.used(keys[i]);
            stamps[i] = s == null ? -1 : s.stamp;
        }
        return new Answer.Routed(p, nodes, world.claims(), Arrays.copyOf(keys, n), stamps);
    }

    /** Takes nobody's word for a path: every step must be one the search itself would take, and the end must be the goal. */
    private Answer check(Terrain t, Job.Check c) {
        Job.Route r = c.route();
        Path p = c.path();
        world.reset(t, tools.apply(r.tools()), r);
        if (p.length() == 0 || p.x[0] != r.x() || p.y[0] != r.y() || p.z[0] != r.z()) return new Answer.Broken("the path starts elsewhere");
        int last = p.length() - 1;
        if (p.complete && !r.goal().isGoal(p.x[last], p.y[last], p.z[last])) return new Answer.Broken("the path does not end at the goal");
        int bad = search.firstBadStep(world, p, 1);
        if (bad < 0) return routed(p, 0);
        // the world may have changed since it was sent: what comes before may still do
        return bad < 3 ? new Answer.Broken("step " + bad + " of the path is impossible") : routed(p.upTo(bad), 0);
    }

    private Answer count(Terrain t, Job.Count c) {
        long[] missing = new long[c.sections().length];
        int n = 0;
        int[] counts = new int[kinds.size()];
        int[] nearest = new int[counts.length];
        Arrays.fill(nearest,Integer.MAX_VALUE);
        for (long key : c.sections()) {
            Section s = t.get(key);
            if (s == null) {
                missing[n++] = key;
                continue;
            }
            if(!s.live) continue;
            Section.Cells cells = s.cells();
            int x=(Section.x(key)<<4)-c.x(),y=(Section.y(key)<<4)-c.y(),z=(Section.z(key)<<4)-c.z();
            int r2=c.radius()*c.radius();
            if(cells.palette().length==1) {
                int kind=cells.palette()[0];
                if(kind<2) continue;
                int dy=Math.max(0,Math.max(y,-y-15));
                for(int column=0;column<256;column++) {
                    int dx=x+(column&15),dz=z+(column>>4),d=dx*dx+dz*dz;
                    if(d>r2) continue;
                    counts[kind]+=16;
                    nearest[kind]=Math.min(nearest[kind],d+dy*dy);
                }
            } else for(int i=0;i<4096;i++) {
                int kind=cells.kind(i);
                if(kind<2) continue;
                int dx=x+(i&15),dz=z+(i>>4&15),d=dx*dx+dz*dz;
                if(d>r2) continue;
                counts[kind]++;
                int dy=y+(i>>8);
                nearest[kind]=Math.min(nearest[kind],d+dy*dy);
            }
        }
        return n > 0 && !c.last() ? new Answer.Need(Arrays.copyOf(missing, n), new long[0]) : new Answer.Counted(counts,nearest);
    }
}
