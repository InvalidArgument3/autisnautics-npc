package dev.autisnautics.npc.path;

/** Immutable result of a search: feet positions and the move used to enter each one. */
public final class Path {
    public final int[] x, y, z;
    public final byte[] move;
    public final boolean complete;
    public final double cost;

    Path(int[] x, int[] y, int[] z, byte[] move, boolean complete, double cost) {
        this.x = x; this.y = y; this.z = z; this.move = move; this.complete = complete; this.cost = cost;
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
