package dev.autisnautics.npc.ai;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class FormationTest {
    @Test
    void distinctCellsAndLeader() {
        for (Formation shape : Formation.values()) {
            for (int n = 1; n <= 40; n++) {
                int[][] cells = shape.offsets(n);
                assertEquals(n, cells.length);
                assertEquals(n, Arrays.stream(cells).map(Arrays::toString).distinct().count(), shape.name());
                if (shape != Formation.CIRCLE) assertArrayEquals(new int[]{0, 0}, cells[0]);
            }
        }
    }

    @Test
    void ranksAndSpacing() {
        assertArrayEquals(new int[]{-2, -2}, Formation.BLOCK.offsets(2)[1]);
        assertArrayEquals(new int[]{-8, 0}, Formation.LINE.offsets(10)[8]);
        assertArrayEquals(new int[]{0, 2}, Formation.LINE.offsets(10)[9]);
        assertArrayEquals(new int[]{2, 2}, Formation.COLUMN.offsets(4)[3]);
        assertArrayEquals(new int[]{-4, 4}, Formation.WEDGE.offsets(5)[4]);
        assertArrayEquals(new int[]{0, -4}, Formation.CIRCLE.offsets(10)[0]);
    }
}
