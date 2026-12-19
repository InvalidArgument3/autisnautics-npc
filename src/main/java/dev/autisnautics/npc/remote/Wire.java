package dev.autisnautics.npc.remote;

import dev.autisnautics.npc.path.Goal;
import dev.autisnautics.npc.path.Move;
import dev.autisnautics.npc.path.Path;
import dev.autisnautics.npc.think.Answer;
import dev.autisnautics.npc.think.Job;
import dev.autisnautics.npc.think.Section;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * How things look on the line between the server and a brain process. Plain numbers in a fixed order; nothing in a
 * message can name a class. Reading checks every length against a limit and against what is left of the message, and
 * every number that will be used as an index, before anything is allocated or used.
 */
final class Wire {
    /** Raised whenever anything here changes. Both sides must have the same. */
    static final int PROTOCOL = 2;

    // server to brain
    static final byte KINDS = 1, TOOLS = 2, TERRAIN = 3, SECTIONS = 4, FORGET = 5, JOB = 6, PING = 7;
    // brain to server
    static final byte ANSWER = 16, STATUS = 17;

    static final int MAX_PATH = 4096, MAX_NEED = 4096, MAX_SECTIONS = 1 << 16, MAX_FOUND = 64, MAX_TEXT = 200;

    private Wire() {}

    /** A message that does not follow the rules. The connection it came from is closed. */
    static final class Malformed extends RuntimeException {
        Malformed(String why) {
            super(why, null, false, false);
        }
    }

    static final class Out {
        byte[] b = new byte[512];
        int n;

        private void room(int more) {
            if (n + more > b.length) b = Arrays.copyOf(b, Math.max(b.length * 2, n + more));
        }

        Out u8(int v) {
            room(1);
            b[n++] = (byte) v;
            return this;
        }

        Out bool(boolean v) {
            return u8(v ? 1 : 0);
        }

        Out i32(int v) {
            room(4);
            for (int s = 24; s >= 0; s -= 8) b[n++] = (byte) (v >> s);
            return this;
        }

        Out i64(long v) {
            return i32((int) (v >> 32)).i32((int) v);
        }

        /** Small numbers, negative ones too, take less room. */
        Out var(int v) {
            int z = v << 1 ^ v >> 31;
            room(5);
            while ((z & ~127) != 0) {
                b[n++] = (byte) (z & 127 | 128);
                z >>>= 7;
            }
            b[n++] = (byte) z;
            return this;
        }

        Out f32(float v) {
            return i32(Float.floatToRawIntBits(v));
        }

        Out f64(double v) {
            return i64(Double.doubleToRawLongBits(v));
        }

        Out raw(byte[] v) {
            room(v.length);
            System.arraycopy(v, 0, b, n, v.length);
            n += v.length;
            return this;
        }

        Out text(String s, int max) {
            byte[] v = s.getBytes(StandardCharsets.UTF_8);
            if (v.length > max) v = Arrays.copyOf(v, max);
            return var(v.length).raw(v);
        }

        Out longs(long[] v) {
            var(v.length);
            for (long l : v) i64(l);
            return this;
        }

        byte[] bytes() {
            return Arrays.copyOf(b, n);
        }
    }

    static final class In {
        private final byte[] b;
        private final int end;
        private int at;

        In(byte[] b) {
            this.b = b;
            this.end = b.length;
        }

        int left() {
            return end - at;
        }

        void end() {
            if (at != end) throw new Malformed("too long");
        }

        private void need(int n) {
            if (n > end - at) throw new Malformed("too short");
        }

        int u8() {
            need(1);
            return b[at++] & 255;
        }

        boolean bool() {
            int v = u8();
            if (v > 1) throw new Malformed("not a yes or no");
            return v == 1;
        }

        int i32() {
            need(4);
            return (b[at++] & 255) << 24 | (b[at++] & 255) << 16 | (b[at++] & 255) << 8 | b[at++] & 255;
        }

        long i64() {
            return (long) i32() << 32 | i32() & 0xFFFFFFFFL;
        }

        int var() {
            int z = 0;
            for (int s = 0; s < 35; s += 7) {
                int c = u8();
                z |= (c & 127) << s;
                if (c < 128) return z >>> 1 ^ -(z & 1);
            }
            throw new Malformed("endless number");
        }

        float f32() {
            return Float.intBitsToFloat(i32());
        }

        double f64() {
            double d = Double.longBitsToDouble(i64());
            if (!Double.isFinite(d)) throw new Malformed("not a number");
            return d;
        }

        /** A number of things of at least {@code size} bytes each. */
        int count(int max, int size) {
            int n = var();
            if (n < 0 || n > max || (long) n * size > left()) throw new Malformed("bad length " + n);
            return n;
        }

        int index(int size) {
            int i = var();
            if (i < 0 || i >= size) throw new Malformed("no such thing " + i);
            return i;
        }

        byte[] raw(int n) {
            need(n);
            at += n;
            return Arrays.copyOfRange(b, at - n, at);
        }

        String text(int max) {
            return new String(raw(count(max, 1)), StandardCharsets.UTF_8);
        }

        long[] longs(int max) {
            long[] v = new long[count(max, 8)];
            for (int i = 0; i < v.length; i++) v[i] = i64();
            return v;
        }
    }

    // ------------------------------------------------------------------ the world

    static void section(Out o, long key, Section s) {
        o.i64(key).i64(s.stamp);
        if (s == Section.UNLOADED) {
            o.var(0);
            return;
        }
        Section.Cells c = s.cells();
        o.var(c.palette().length).bool(s.live);
        for (char k : c.palette()) o.var(k);
        if (c.small() != null) o.raw(c.small());
        else if (c.wide() != null) for (char i : c.wide()) o.u8(i >> 8).u8(i);
    }

    /** Reads what comes after the key. */
    static Section section(In in, int kinds) {
        long stamp = in.i64();
        int n = in.count(4096, 1);
        if (n == 0) return Section.UNLOADED;
        boolean live = in.bool();
        char[] palette = new char[n];
        for (int i = 0; i < n; i++) palette[i] = (char) in.index(kinds);
        if (n == 1) return new Section(stamp, new Section.Cells(palette, null, null), live);
        if (n <= 256) {
            byte[] small = in.raw(4096);
            for (byte i : small) if ((i & 255) >= n) throw new Malformed("no such kind");
            return new Section(stamp, new Section.Cells(palette, small, null), live);
        }
        char[] wide = new char[4096];
        for (int i = 0; i < 4096; i++) {
            wide[i] = (char) (in.u8() << 8 | in.u8());
            if (wide[i] >= n) throw new Malformed("no such kind");
        }
        return new Section(stamp, new Section.Cells(palette, null, wide), live);
    }

    // ------------------------------------------------------------------ jobs

    static void job(Out o, Job job) {
        switch (job) {
            case Job.Route r -> {
                o.u8(0).var(r.terrain()).bool(r.last());
                switch (r.goal()) {
                    case Goal.Block g -> o.u8(0).i32(g.x()).i32(g.y()).i32(g.z());
                    case Goal.Within g -> o.u8(1).f64(g.x()).f64(g.y()).f64(g.z()).f64(g.range()).f64(g.eye());
                }
                o.i32(r.x()).i32(r.y()).i32(r.z()).var(r.maxNodes()).var(r.tools()).bool(r.canBreak()).bool(r.canPlace()).bool(r.canParkour()).var(r.maxFall());
                o.longs(r.avoid());
                for (int m : r.avoidMoves()) o.i32(m);
                o.bool(r.chunks() != null);
                if (r.chunks() != null) {
                    o.longs(r.chunks());
                    for (boolean f : r.free()) o.bool(f);
                }
                o.bool(r.known() != null);
                if (r.known() != null) path(o, r.known());
            }
            case Job.Scan s -> {
                o.u8(1).var(s.terrain()).bool(s.last()).var(s.kinds().length);
                for (int k : s.kinds()) o.var(k);
                o.i32(s.x()).i32(s.y()).i32(s.z()).var(s.radius()).f64(s.fromX()).f64(s.fromY()).f64(s.fromZ()).var(s.tools());
                o.bool(s.column()).bool(s.buried()).bool(s.natural()).bool(s.seen()).bool(s.toUse()).longs(s.skip());
            }
            default -> throw new IllegalArgumentException("not for others: " + job);
        }
    }

    static Job job(In in) {
        int type = in.u8();
        int terrain = in.var();
        boolean last = in.bool();
        if (type == 0) {
            Goal goal = in.bool() ? new Goal.Within(in.f64(), in.f64(), in.f64(), in.f64(), in.f64()) : new Goal.Block(in.i32(), in.i32(), in.i32());
            int x = in.i32(), y = in.i32(), z = in.i32(), nodes = in.var(), tools = in.var();
            boolean canBreak = in.bool(), canPlace = in.bool(), canParkour = in.bool();
            int maxFall = in.var();
            long[] avoid = in.longs(MAX_NEED);
            int[] moves = new int[avoid.length];
            for (int i = 0; i < moves.length; i++) moves[i] = in.i32();
            long[] chunks = null;
            boolean[] free = null;
            if (in.bool()) {
                chunks = in.longs(MAX_SECTIONS);
                free = new boolean[chunks.length];
                for (int i = 0; i < free.length; i++) free[i] = in.bool();
            }
            Path known = in.bool() ? path(in) : null;
            return new Job.Route(terrain, new long[0], last, goal, x, y, z, nodes, tools, canBreak, canPlace, canParkour, maxFall, avoid, moves, chunks, free, known);
        }
        if (type != 1) throw new Malformed("unknown job " + type);
        int[] kinds = new int[in.count(1 << 16, 1)];
        for (int i = 0; i < kinds.length; i++) kinds[i] = in.var();
        return new Job.Scan(terrain, new long[0], last, kinds, in.i32(), in.i32(), in.i32(), in.var(), in.f64(), in.f64(), in.f64(), in.var(),
            in.bool(), in.bool(), in.bool(), in.bool(), in.bool(), in.longs(MAX_SECTIONS));
    }

    private static void path(Out o, Path p) {
        o.bool(p.complete).var(p.length());
        for (int i = 0; i < p.length(); i++) {
            int j = Math.max(0, i - 1);
            o.u8(p.move[i]).var(i == 0 ? p.x[0] : p.x[i] - p.x[j]).var(i == 0 ? p.y[0] : p.y[i] - p.y[j]).var(i == 0 ? p.z[0] : p.z[i] - p.z[j]).f32(p.at[i]);
        }
    }

    private static Path path(In in) {
        boolean complete = in.bool();
        int n = in.count(MAX_PATH, 8);
        if (n == 0) throw new Malformed("empty path");
        int[] x = new int[n], y = new int[n], z = new int[n];
        byte[] move = new byte[n];
        float[] at = new float[n];
        for (int i = 0; i < n; i++) {
            int m = in.u8();
            if (m >= Move.values().length) throw new Malformed("unknown move " + m);
            move[i] = (byte) m;
            x[i] = in.var() + (i == 0 ? 0 : x[i - 1]);
            y[i] = in.var() + (i == 0 ? 0 : y[i - 1]);
            z[i] = in.var() + (i == 0 ? 0 : z[i - 1]);
            at[i] = in.f32();
            if (!(at[i] >= (i == 0 ? 0 : at[i - 1]) && at[i] < 1.0e9f)) throw new Malformed("impossible cost");
        }
        return new Path(x, y, z, move, at, complete);
    }

    // ------------------------------------------------------------------ answers

    static void answer(Out o, Answer a) {
        switch (a) {
            case Answer.Need n -> o.u8(0).longs(n.sections()).longs(n.chunks());
            case Answer.Routed r when r.path() != null && r.path().length() > MAX_PATH -> o.u8(3).text("path too long to send", MAX_TEXT);
            case Answer.Routed r -> { // what it rests on is found out again when it is checked
                o.u8(1).var(r.nodes()).bool(r.claims()).bool(r.path() != null);
                if (r.path() != null) path(o, r.path());
            }
            case Answer.Found f -> o.u8(2).longs(f.found()).var(f.tooHard()).var(f.hidden()).var(f.level());
            case Answer.Broken b -> o.u8(3).text(b.why(), MAX_TEXT);
            case Answer.Counted c -> throw new IllegalArgumentException("never asked for");
        }
    }

    /** @param asked the job it has to be an answer to */
    static Answer answer(In in, @Nullable Job asked, int kinds) {
        int type = in.u8();
        switch (type) {
            case 0 -> {
                return new Answer.Need(in.longs(MAX_NEED), in.longs(MAX_NEED));
            }
            case 1 -> {
                if (asked != null && !(asked instanceof Job.Route)) throw new Malformed("answer to another question");
                int nodes = in.var();
                if (nodes < 0) throw new Malformed("bad count");
                boolean claims = in.bool();
                return new Answer.Routed(in.bool() ? path(in) : null, nodes, claims, new long[0], new long[0]);
            }
            case 2 -> {
                if (asked != null && !(asked instanceof Job.Scan)) throw new Malformed("answer to another question");
                long[] found = in.longs(MAX_FOUND);
                int tooHard = in.var(), hidden = in.var(), level = in.var();
                if (tooHard < -1 || tooHard >= kinds || hidden < -1 || hidden >= kinds || Math.abs((long) level) > 1 << 20) throw new Malformed("no such kind");
                return new Answer.Found(found, tooHard, hidden, level);
            }
            case 3 -> {
                return new Answer.Broken(in.text(MAX_TEXT));
            }
            default -> throw new Malformed("unknown answer " + type);
        }
    }
}
