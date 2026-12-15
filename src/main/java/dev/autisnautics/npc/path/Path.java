package dev.autisnautics.npc.path;

import java.util.Arrays;

/** Immutable result of a search: feet positions and the move used to enter each one. */
public final class Path {
    public final int[] x, y, z;
    public final byte[] move;
    public final boolean complete;
    public final double cost;
    /** Cost from the start to each node. */
    public final float[] at;

    public Path(int[] x, int[] y, int[] z, byte[] move, float[] at, boolean complete) {
        this.x = x; this.y = y; this.z = z; this.move = move; this.at = at; this.complete = complete;
        this.cost = at.length == 0 ? 0 : at[at.length - 1];
    }

    /** The first {@code n} nodes, as a path that does not get there. */
    public Path upTo(int n) {
        return new Path(Arrays.copyOf(x, n), Arrays.copyOf(y, n), Arrays.copyOf(z, n), Arrays.copyOf(move, n), Arrays.copyOf(at, n), false);
    }

    public int length() { return x.length; }

    public Move move(int i) { return Move.of(move[i]); }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(complete ? "Path[" : "PartialPath[");
        for (int i = 0; i < x.length; i++) {
            if (i > 0) sb.append(" -> ");
            sb.append(move(i)).append('(').append(x[i]).append(',').append(y[i]).append(',').append(z[i]).append(')');
        }
        return sb.append(']').toString();
    }
}
