package dev.autisnautics.npc.ai;

import java.util.HashSet;

public enum Formation {
    BLOCK, LINE, COLUMN, WEDGE, CIRCLE;

    /** Right and back offsets. The first bot leads except on a circle. */
    public int[][] offsets(int n) {
        int[][] cells = new int[n][];
        if (this == CIRCLE) {
            int radius = Math.max(2, (int) Math.ceil(n * 2 / 6.28));
            var used = new HashSet<Long>();
            for (int i = 0; i < n; i++) {
                double angle = 2 * Math.PI * i / n;
                int x = (int) Math.round(radius * Math.sin(angle));
                int z = (int) Math.round(-radius * Math.cos(angle));
                while (!used.add(((long) x << 32) | (z & 0xffffffffL))) x++;
                cells[i] = new int[]{x, z};
            }
        } else {
            for (int i = 0; i < n; i++) cells[i] = cell(i);
        }
        return cells;
    }

    private int[] cell(int i) {
        if (i == 0) return new int[]{0, 0};
        return switch (this) {
            case LINE -> new int[]{side(i % 9), 2 * (i / 9)};
            case COLUMN -> new int[]{2 * (i % 2), 2 * (i / 2)};
            case WEDGE -> new int[]{side(i), Math.abs(side(i))};
            case BLOCK -> spiral(i);
            case CIRCLE -> throw new IllegalStateException("Circle needs the whole group size");
        };
    }

    private static int side(int i) {
        return i % 2 == 0 ? -i : i + 1;
    }

    private static int[] spiral(int i) {
        int ring = 1;
        while ((2 * ring + 1) * (2 * ring + 1) <= i) ring++;
        int k = i - (2 * ring - 1) * (2 * ring - 1);
        int side = k / (2 * ring), off = k % (2 * ring);
        int x, z;
        switch (side) {
            case 0 -> { x = -ring + off; z = -ring; }
            case 1 -> { x = ring; z = -ring + off; }
            case 2 -> { x = ring - off; z = ring; }
            default -> { x = -ring; z = ring - off; }
        }
        return new int[]{x * 2, z * 2};
    }
}
