package dev.autisnautics.npc.bot;

import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class WorkAreasTest {
    private static final int FULL = 11;
    private static final int BIOMES = 3;

    private static final class FakeBackend implements AreaCore.Backend {
        int budget = 81;
        int fringeRadius = 2;
        final Set<AreaCore.Cell> natural = new HashSet<>();
        final Set<AreaCore.Cell> generated = new HashSet<>();
        final Map<AreaCore.Cell, Integer> diskStatus = new HashMap<>();
        final Map<AreaCore.Cell, CompletableFuture<Integer>> pendingReads = new HashMap<>();
        final Map<AreaCore.Cell, UUID> activeTickets = new HashMap<>();
        boolean allGeneratedByDefault = true;

        private boolean within(AreaCore.Cell c, int radius) {
            for (AreaCore.Cell t : activeTickets.keySet()) {
                if (t.distanceTo(c) <= radius) return true;
            }
            return false;
        }

        @Override public int budget() { return budget; }
        @Override public int fringeRadius() { return fringeRadius; }
        @Override public int fullStatusRank() { return FULL; }
        @Override public int neededStatusRank(int distance) {
            return distance <= AreaCore.TICKET_RADIUS ? FULL : BIOMES;
        }

        @Override public boolean isLiveFull(AreaCore.Cell c) {
            return natural.contains(c) || within(c, 2);
        }

        @Override public boolean isBlockTicking(AreaCore.Cell c) {
            return natural.contains(c) || within(c, 1);
        }

        @Override public boolean isEntityTicking(AreaCore.Cell c) {
            return natural.contains(c) || within(c, 0);
        }

        @Override public boolean isNaturallyTicking(AreaCore.Cell c, boolean coveredByRemote) {
            return natural.contains(c);
        }

        @Override public CompletableFuture<Integer> readSavedStatusRank(AreaCore.Cell c) {
            CompletableFuture<Integer> pending = pendingReads.get(c);
            if (pending != null) return pending;
            if (diskStatus.containsKey(c)) return CompletableFuture.completedFuture(diskStatus.get(c));
            if (allGeneratedByDefault || generated.contains(c)) return CompletableFuture.completedFuture(FULL);
            return CompletableFuture.completedFuture(AreaCore.STATUS_ABSENT);
        }

        @Override public void addTicket(AreaCore.Cell center, UUID id) {
            assertNull(activeTickets.put(center, id), "duplicate ticket at " + center);
        }

        @Override public void removeTicket(AreaCore.Cell center, UUID id) {
            assertEquals(id, activeTickets.remove(center), "mismatched ticket removal at " + center);
        }
    }

    @Test void scoutGenerationRespectsBudgetAndReleases() {
        FakeBackend backend = new FakeBackend();
        backend.allGeneratedByDefault = false;
        AreaCore areas = new AreaCore(backend);
        UUID id = UUID.randomUUID();
        backend.budget = 9;
        areas.tick(1);
        assertTrue(areas.admit(id, ow(0,0), ow(1,0), true, false, true, true).ready());
        assertEquals(Set.of(ow(0,0)), backend.activeTickets.keySet());
        backend.budget = 12;
        areas.tick(2);
        assertTrue(areas.admit(id, ow(0,0), ow(1,0), true, false, true, true).ready());
        assertEquals(Set.of(ow(0,0), ow(1,0)), backend.activeTickets.keySet());
        areas.release(id);
        assertTrue(backend.activeTickets.isEmpty());
    }

    private static AreaCore.Cell ow(int x, int z) { return new AreaCore.Cell("minecraft:overworld", x, z); }
    private static AreaCore.Cell nether(int x, int z) { return new AreaCore.Cell("minecraft:the_nether", x, z); }

    private static AreaCore.Outcome admitReady(AreaCore areas, UUID bot, AreaCore.Cell c, AreaCore.Cell la, boolean active, boolean grace) {
        AreaCore.Outcome last = new AreaCore.Outcome(false, "dormant", false);
        for (int i = 0; i < 6; i++) {
            areas.tick(i + 1);
            last = areas.admit(bot, c, la, active, grace);
            if (last.ready()) return last;
            areas.resetRetry(bot);
        }
        return last;
    }

    @Test
    void reusesNaturallyTickingChunksAndReleasesWhenPlayerArrives() {
        FakeBackend b = new FakeBackend();
        AreaCore areas = new AreaCore(b);
        UUID bot = UUID.randomUUID();
        AreaCore.Cell c = ow(5, 5);
        b.natural.add(c);

        AreaCore.Outcome out = areas.admit(bot, c, null, true, false);
        assertTrue(out.ready());
        assertEquals("natural", out.state());
        assertEquals(0, areas.snapshot().centers());
        assertEquals(0, areas.snapshot().requestedBlockTicking());
        assertEquals(1, areas.snapshot().naturalBots());

        // Player leaves -> bot acquires remote 3x3 area.
        b.natural.remove(c);
        out = admitReady(areas, bot, c, null, true, false);
        assertTrue(out.ready());
        assertEquals("remote", out.state());
        assertEquals(1, areas.snapshot().centers());
        assertEquals(9, areas.snapshot().requestedBlockTicking());
        assertEquals(9, areas.snapshot().actualBlockTicking());
        assertEquals(1, areas.snapshot().actualEntityTicking());
        assertEquals(25, areas.snapshot().actualFull());

        // Player returns -> after periodic natural recheck, remote ticket is released.
        b.natural.add(c);
        areas.bumpAreaAge(bot, 19);
        out = areas.admit(bot, c, null, true, false);
        assertTrue(out.ready());
        assertEquals("natural", out.state());
        assertEquals(0, areas.snapshot().centers());
        assertTrue(b.activeTickets.isEmpty());
    }

    @Test
    void sharesGroupedAreasAndIsolatesDimensions() {
        FakeBackend b = new FakeBackend();
        AreaCore areas = new AreaCore(b);

        // 9 bots in the same chunk share 1 ticket = 9 unique block-ticking chunks.
        List<UUID> same = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            UUID id = UUID.randomUUID();
            same.add(id);
            assertTrue(admitReady(areas, id, ow(10, 10), null, true, false).ready());
        }
        AreaCore.Stats s = areas.snapshot();
        assertEquals(1, s.centers());
        assertEquals(9, s.remoteBots());
        assertEquals(9, s.requestedBlockTicking());
        assertEquals(9, s.actualBlockTicking());
        assertEquals(1, s.actualEntityTicking());

        // Same chunk coords in Nether are keyed separately by dimension.
        UUID n = UUID.randomUUID();
        assertTrue(admitReady(areas, n, nether(10, 10), null, true, false).ready());
        assertEquals(2, areas.snapshot().centers());
        assertEquals(18, areas.snapshot().requestedBlockTicking());

        // Releasing 8 of 9 overworld bots keeps the shared ticket alive; releasing the 9th drops it.
        for (int i = 0; i < 8; i++) areas.release(same.get(i));
        assertEquals(2, areas.snapshot().centers());
        areas.release(same.get(8));
        assertEquals(1, areas.snapshot().centers());
        assertEquals(9, areas.snapshot().requestedBlockTicking());
        areas.release(n);
        assertEquals(0, areas.snapshot().centers());
        assertTrue(b.activeTickets.isEmpty());

        // 9 bots grouped across a 3x3 of chunks use only 25 unique chunks (5x5 union), not 81.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                assertTrue(admitReady(areas, UUID.randomUUID(), ow(50 + dx, 50 + dz), null, true, false).ready());
            }
        }
        AreaCore.Stats cs = areas.snapshot();
        assertEquals(9, cs.centers());
        assertEquals(25, cs.requestedBlockTicking());
        assertEquals(25, cs.actualBlockTicking());
        assertEquals(9, cs.actualEntityTicking());
        areas.clearAll();
        assertTrue(b.activeTickets.isEmpty());
    }

    @Test
    void boundedLookaheadAndReleaseBehind() {
        FakeBackend b = new FakeBackend();
        AreaCore areas = new AreaCore(b);
        UUID bot = UUID.randomUUID();

        // Non-adjacent lookahead (>1 chunk) is ignored.
        assertTrue(admitReady(areas, bot, ow(10, 0), ow(12, 0), true, false).ready());
        assertEquals(1, areas.snapshot().centers());
        assertEquals(9, areas.snapshot().requestedBlockTicking());
        assertNull(areas.lookaheadCell(bot));

        // Adjacent cardinal lookahead adds only +3 unique chunks (total 12) once its async safety read completes.
        AreaCore.Outcome out = areas.admit(bot, ow(10, 0), ow(11, 0), true, false);
        for (int i = 0; i < 6 && areas.lookaheadCell(bot) == null; i++) {
            areas.tick(10 + i);
            out = areas.admit(bot, ow(10, 0), ow(11, 0), true, false);
        }
        assertTrue(out.ready());
        assertEquals(2, areas.snapshot().centers());
        assertEquals(1, areas.snapshot().lookaheadCenters());
        assertEquals(12, areas.snapshot().requestedBlockTicking());
        assertEquals("remote+la", out.state());
        assertEquals(ow(11, 0), areas.lookaheadCell(bot));

        // Crossing into (11, 0) transitions smoothly and releases (10, 0) behind!
        out = areas.admit(bot, ow(11, 0), null, true, false);
        assertTrue(out.ready());
        assertEquals(1, areas.snapshot().centers());
        assertEquals(0, areas.snapshot().lookaheadCenters());
        assertEquals(9, areas.snapshot().requestedBlockTicking());
        assertEquals(ow(11, 0), areas.primaryCell(bot));
        assertNull(areas.lookaheadCell(bot));
        assertFalse(b.activeTickets.containsKey(ow(10, 0)), "old chunk was not released behind");

        // Inactive bot during grace keeps existing primary without lookahead, then releases when grace ends.
        assertTrue(areas.admit(bot, ow(11, 0), ow(12, 0), false, true).ready());
        assertEquals(1, areas.snapshot().centers());
        assertNull(areas.lookaheadCell(bot));
        out = areas.admit(bot, ow(11, 0), null, false, false);
        assertFalse(out.ready());
        assertEquals(0, areas.snapshot().centers());
        assertEquals("dormant", out.state());
    }

    @Test
    void enforcesGlobalCap81WithFairFifoQueue() {
        FakeBackend b = new FakeBackend();
        AreaCore areas = new AreaCore(b);
        List<UUID> admitted = new ArrayList<>();

        // 9 scattered bots fill the exact default 81-chunk cap.
        for (int i = 0; i < 9; i++) {
            UUID id = UUID.randomUUID();
            admitted.add(id);
            assertTrue(admitReady(areas, id, ow(i * 20, 0), null, true, false).ready());
        }
        assertEquals(81, areas.snapshot().requestedBlockTicking());
        assertEquals(9, areas.snapshot().centers());

        // Bots 10, 11, 12 queue in strict FIFO order.
        UUID q1 = UUID.randomUUID(), q2 = UUID.randomUUID(), q3 = UUID.randomUUID();
        assertFalse(admitReady(areas, q1, ow(200, 0), null, true, false).ready());
        assertFalse(admitReady(areas, q2, ow(220, 0), null, true, false).ready());
        assertFalse(admitReady(areas, q3, ow(240, 0), null, true, false).ready());
        assertEquals(3, areas.snapshot().queued());
        assertEquals(1, areas.queuePosition(q1));
        assertEquals(2, areas.queuePosition(q2));
        assertEquals(3, areas.queuePosition(q3));
        assertEquals(81, areas.snapshot().requestedBlockTicking());

        // Moving an already-admitted solo bot 1 chunk keeps net delta 0 (still 81 chunks).
        assertTrue(admitReady(areas, admitted.get(0), ow(1, 0), null, true, false).ready());
        assertEquals(81, areas.snapshot().requestedBlockTicking());

        // Free one slot -> Q2 and Q3 CANNOT jump ahead of Q1!
        areas.release(admitted.get(1));
        assertEquals(72, areas.snapshot().requestedBlockTicking());
        assertFalse(areas.admit(q2, ow(220, 0), null, true, false).ready());
        assertFalse(areas.admit(q3, ow(240, 0), null, true, false).ready());
        assertTrue(areas.admit(q1, ow(200, 0), null, true, false).ready());
        assertEquals(81, areas.snapshot().requestedBlockTicking());
        assertEquals(2, areas.snapshot().queued());
        assertEquals(1, areas.queuePosition(q2));

        // Setting budget to 0 disables remote areas.
        b.budget = 0;
        areas.tick(100);
        assertEquals(0, areas.snapshot().centers());
        assertTrue(b.activeTickets.isEmpty());
    }

    @Test
    void failsClosedOnUngeneratedTerrainOrFringe() {
        FakeBackend b = new FakeBackend();
        b.allGeneratedByDefault = false;
        AreaCore areas = new AreaCore(b);
        UUID bot = UUID.randomUUID();
        AreaCore.Cell c = ow(300, 300);

        // Only 5x5 generated, but fringe at d=3..4 missing -> MUST fail closed (no indirect load!).
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) b.generated.add(c.offset(dx, dz));
        AreaCore.Outcome out = admitReady(areas, bot, c, null, true, false);
        assertFalse(out.ready());
        assertEquals("blocked: ungenerated", out.state());
        // During the 20-tick retry backoff, the blocked state must stay visible rather than reverting to checking.
        AreaCore.Outcome backoff = areas.admit(bot, c, null, true, false);
        assertFalse(backoff.ready());
        assertEquals("blocked: ungenerated", backoff.state());
        assertEquals(0, areas.snapshot().centers());
        assertTrue(areas.snapshot().deniedUngenerated() > 0);

        // Fringe at d=3..4 has BIOMES (neededStatus for d>2) -> safe without requiring FULL on fringe!
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) > 2) b.diskStatus.put(c.offset(dx, dz), BIOMES);
            }
        }
        areas.tick(200); // evicts non-FULL cache entries
        areas.resetRetry(bot);
        out = admitReady(areas, bot, c, null, true, false);
        assertTrue(out.ready());
        assertEquals("remote", out.state());
        assertEquals(1, areas.snapshot().centers());
    }
}
