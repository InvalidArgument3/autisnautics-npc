package dev.autisnautics.npc.bot;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * Pure-Java remote chunk area admission engine (zero Minecraft imports so JUnit tests can
 * exercise every budget, sharing, lookahead, release-behind, FIFO queue, and fringe-safety rule).
 */
public final class AreaCore {
    public static final int TICKET_RADIUS = 2; // level 31 center -> 1 entity-ticking, 9 block-ticking, 25 FULL
    private static final int READS_PER_TICK = 64;
    private static final int MAX_IN_FLIGHT_READS = 128;
    private static final int KNOWN_CAP = 32768;
    public static final int STATUS_ABSENT = -1;

    public record Cell(String dimension, int x, int z) {
        public Cell offset(int dx, int dz) { return new Cell(dimension, x + dx, z + dz); }
        public int distanceTo(Cell other) {
            return dimension.equals(other.dimension)
                ? Math.max(Math.abs(x - other.x), Math.abs(z - other.z))
                : Integer.MAX_VALUE;
        }
    }

    public record Stats(
        int budget, int centers, int lookaheadCenters, int remoteBots, int naturalBots,
        int queued, int reads, int requestedBlockTicking, int actualBlockTicking,
        int requestedEntityTicking, int actualEntityTicking, int requestedFull, int actualFull,
        long deniedUngenerated
    ) {
        public String summary() {
            return "Areas: centers=" + centers + " (la=" + lookaheadCenters + ") bots=" + remoteBots
                + " natural=" + naturalBots + " budget=" + requestedBlockTicking + "/" + budget
                + " blockTicking=" + actualBlockTicking + "/" + requestedBlockTicking
                + " entityTicking=" + actualEntityTicking + "/" + requestedEntityTicking
                + " full=" + actualFull + "/" + requestedFull
                + " queued=" + queued + " reads=" + reads + " blockedGen=" + deniedUngenerated;
        }

        public String json() {
            return String.format(Locale.ROOT,
                "{\"budget\":%d,\"centers\":%d,\"lookahead\":%d,\"remoteBots\":%d,\"naturalBots\":%d,"
                    + "\"queued\":%d,\"reads\":%d,\"requestedBlockTicking\":%d,\"actualBlockTicking\":%d,"
                    + "\"requestedEntityTicking\":%d,\"actualEntityTicking\":%d,"
                    + "\"requestedFull\":%d,\"actualFull\":%d,\"deniedUngenerated\":%d}",
                budget, centers, lookaheadCenters, remoteBots, naturalBots, queued, reads,
                requestedBlockTicking, actualBlockTicking, requestedEntityTicking, actualEntityTicking,
                requestedFull, actualFull, deniedUngenerated);
        }
    }

    public interface Backend {
        int budget();
        int fringeRadius();
        int fullStatusRank();
        /** Minimum ChunkStatus index required at Chebyshev distance {@code distance} (> TICKET_RADIUS). */
        int neededStatusRank(int distance);
        boolean isLiveFull(Cell cell);
        default int liveStatusRank(Cell cell) { return isLiveFull(cell) ? fullStatusRank() : STATUS_ABSENT; }
        boolean isBlockTicking(Cell cell);
        boolean isEntityTicking(Cell cell);
        boolean isNaturallyTicking(Cell cell, boolean coveredByRemote);
        /** Async read of saved chunk status index; returns {@link #STATUS_ABSENT} if missing or corrupt. */
        CompletableFuture<Integer> readSavedStatusRank(Cell cell);
        void addTicket(Cell center, UUID ticketId);
        void removeTicket(Cell center, UUID ticketId);
    }

    public record Outcome(boolean ready, String state, boolean lookaheadBlocked) {}

    private enum Safety { SAFE, PENDING, UNGENERATED }

    private static final class Slot {
        @Nullable Cell primary;
        @Nullable Cell lookahead;
        int areaAge;
        @Nullable Cell checkedArea;
        int retryArea;
        String retryState = "checking terrain";
    }

    private final Backend backend;
    private final Map<UUID, Slot> slots = new HashMap<>();
    private final Set<UUID> naturalHolders = new HashSet<>();
    private final Map<Cell, UUID> tickets = new HashMap<>();
    private final Map<Cell, Set<UUID>> holders = new HashMap<>();
    private final Set<Cell> footprint = new HashSet<>();
    private final Set<UUID> queue = new LinkedHashSet<>();
    private final Map<Cell, CompletableFuture<Integer>> reads = new HashMap<>();
    private final Map<Cell, Integer> known = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Cell, Integer> e) { return size() > KNOWN_CAP; }
    };
    private int allowance = READS_PER_TICK;
    private long deniedUngenerated;

    public AreaCore(Backend backend) {
        this.backend = backend;
    }

    public void tick(int tick) {
        allowance = READS_PER_TICK;
        if (tick % 200 == 0) {
            int full = backend.fullStatusRank();
            known.values().removeIf(rank -> rank < full);
        }
        reads.entrySet().removeIf(e -> {
            if (!e.getValue().isDone()) return false;
            known.put(e.getKey(), e.getValue().getNow(STATUS_ABSENT));
            return true;
        });
        if (backend.budget() <= 0 && !tickets.isEmpty()) {
            for (UUID id : new ArrayList<>(slots.keySet())) release(id);
        }
    }

    public void onChunkLoaded(Cell cell) {
        known.put(cell, backend.fullStatusRank());
    }

    public Outcome admit(UUID botId, Cell current, @Nullable Cell rawNext, boolean active, boolean allowExistingGrace) {
        return admit(botId, current, rawNext, active, allowExistingGrace, false, false);
    }

    Outcome admit(UUID botId, Cell current, @Nullable Cell rawNext, boolean active, boolean allowExistingGrace,
                  boolean generateCurrent, boolean generateNext) {
        Cell next = rawNext != null && !rawNext.equals(current) && current.distanceTo(rawNext) == 1 ? rawNext : null;
        Slot slot = slots.get(botId);
        Cell oldPrimary = slot == null ? null : slot.primary;

        // 1. Reuse naturally ticking chunks whenever available.
        boolean covered = footprint.contains(current);
        boolean recheckNatural = oldPrimary == null || !current.equals(oldPrimary) || ++slot.areaAge % 20 == 0;
        if (recheckNatural && backend.isNaturallyTicking(current, covered)) {
            release(botId);
            naturalHolders.add(botId);
            boolean edgeBlocked = false;
            if (active && next != null && !backend.isNaturallyTicking(next, footprint.contains(next)) && !tickets.containsKey(next)) {
                Safety s = generateNext ? Safety.SAFE : checkSafety(next);
                if (s == Safety.UNGENERATED) {
                    deniedUngenerated++;
                    edgeBlocked = true;
                }
            }
            return new Outcome(true, edgeBlocked ? "natural (edge ungen)" : "natural", edgeBlocked);
        }
        naturalHolders.remove(botId);

        // 2. Inactive bots never acquire a brand-new remote area; they may hold an existing primary during grace.
        if (!active) {
            clearLookahead(botId);
            if (!allowExistingGrace || oldPrimary == null || !oldPrimary.equals(current) || backend.budget() <= 0) {
                release(botId);
                return new Outcome(false, "dormant", false);
            }
            return readyOutcome(current, false, false);
        }

        if (backend.budget() <= 0) {
            release(botId);
            return new Outcome(false, "disabled", false);
        }

        // 3. Already holding current chunk as primary.
        if (current.equals(oldPrimary)) {
            boolean laBlocked = updateLookahead(botId, current, next, generateNext);
            return readyOutcome(current, slot.lookahead != null, laBlocked);
        }

        // 4. Moving to a new primary chunk or waking from dormant/queued.
        boolean alreadyTicketed = tickets.containsKey(current);
        if (!alreadyTicketed && !generateCurrent) {
            if (slot != null && current.equals(slot.checkedArea) && slot.retryArea > 0) {
                slot.retryArea--;
                return new Outcome(false, slot.retryState, false);
            }
            Safety safety = checkSafety(current);
            if (safety != Safety.SAFE) {
                if (safety == Safety.UNGENERATED) {
                    deniedUngenerated++;
                    dropHeldOnly(botId);
                }
                queue.remove(botId);
                Slot s = slots.computeIfAbsent(botId, k -> new Slot());
                s.checkedArea = current;
                s.retryArea = safety == Safety.UNGENERATED ? 20 : 0;
                s.retryState = safety == Safety.UNGENERATED ? "blocked: ungenerated" : "checking terrain";
                return new Outcome(false, s.retryState, false);
            }
        }

        // 5. Enforce global unique chunk budget and fair FIFO queue.
        int netExtra = netExtraForPrimarySwap(botId, current);
        int budget = backend.budget();
        if (footprint.size() + netExtra > budget) {
            dropHeldOnly(botId);
            queue.add(botId);
            return new Outcome(false, "queued #" + queuePosition(botId), false);
        }
        if (netExtra > 0) {
            queue.add(botId);
            if (!queue.iterator().next().equals(botId)) {
                dropHeldOnly(botId);
                return new Outcome(false, "queued #" + queuePosition(botId), false);
            }
        }

        // 6. Admit current as primary, release behind, and attach bounded 1-chunk lookahead if eligible.
        queue.remove(botId);
        setPrimaryAndReleaseBehind(botId, current);
        Slot updated = slots.get(botId);
        updated.checkedArea = null;
        updated.retryArea = 0;
        boolean laBlocked = updateLookahead(botId, current, next, generateNext);
        return readyOutcome(current, updated.lookahead != null, laBlocked);
    }

    private boolean updateLookahead(UUID botId, Cell primary, @Nullable Cell next, boolean generateNext) {
        Slot slot = slots.get(botId);
        if (slot == null) return false;
        if (next == null || primary.distanceTo(next) != 1) {
            clearLookahead(botId);
            return false;
        }
        if (backend.isNaturallyTicking(next, footprint.contains(next))) {
            clearLookahead(botId);
            return false;
        }
        if (next.equals(slot.lookahead)) return false;
        clearLookahead(botId);
        if (!tickets.containsKey(next)) {
            Safety safety = generateNext ? Safety.SAFE : checkSafety(next);
            if (safety != Safety.SAFE) {
                if (safety == Safety.UNGENERATED) deniedUngenerated++;
                return safety == Safety.UNGENERATED;
            }
            int extra = extraChunksIfAdded(next);
            if (extra > 0 && (!queue.isEmpty() || footprint.size() + extra > backend.budget())) {
                return false;
            }
        }
        attachCell(botId, next);
        slot.lookahead = next;
        return false;
    }

    private void setPrimaryAndReleaseBehind(UUID botId, Cell newPrimary) {
        Slot slot = slots.computeIfAbsent(botId, k -> new Slot());
        Cell oldPrimary = slot.primary;
        Cell oldLookahead = slot.lookahead;
        if (!newPrimary.equals(oldPrimary) && !newPrimary.equals(oldLookahead)) {
            attachCell(botId, newPrimary);
        }
        slot.primary = newPrimary;
        slot.lookahead = null;
        if (oldPrimary != null && !oldPrimary.equals(newPrimary)) {
            detachCell(botId, oldPrimary);
        }
        if (oldLookahead != null && !oldLookahead.equals(newPrimary) && !oldLookahead.equals(oldPrimary)) {
            detachCell(botId, oldLookahead);
        }
    }

    private void clearLookahead(UUID botId) {
        Slot slot = slots.get(botId);
        if (slot == null || slot.lookahead == null) return;
        Cell la = slot.lookahead;
        slot.lookahead = null;
        if (!la.equals(slot.primary)) detachCell(botId, la);
    }

    private void attachCell(UUID botId, Cell center) {
        Set<UUID> set = holders.computeIfAbsent(center, k -> new HashSet<>());
        boolean first = set.isEmpty();
        set.add(botId);
        if (first) {
            tickets.put(center, botId);
            backend.addTicket(center, botId);
            addAreaTo(footprint, center);
        }
    }

    private void detachCell(UUID botId, Cell center) {
        Set<UUID> set = holders.get(center);
        if (set == null) return;
        set.remove(botId);
        if (!set.isEmpty()) return;
        holders.remove(center);
        UUID ticketId = tickets.remove(center);
        if (ticketId != null) {
            backend.removeTicket(center, ticketId);
            rebuildFootprint();
        }
    }

    private void rebuildFootprint() {
        footprint.clear();
        for (Cell c : tickets.keySet()) addAreaTo(footprint, c);
    }

    private int extraChunksIfAdded(Cell center) {
        int extra = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (!footprint.contains(center.offset(dx, dz))) extra++;
            }
        }
        return extra;
    }

    private int netExtraForPrimarySwap(UUID botId, Cell newPrimary) {
        Slot slot = slots.get(botId);
        boolean droppingAny = false;
        if (slot != null) {
            if (slot.primary != null && !slot.primary.equals(newPrimary) && isSoleHolder(botId, slot.primary)) droppingAny = true;
            if (slot.lookahead != null && !slot.lookahead.equals(newPrimary) && isSoleHolder(botId, slot.lookahead)) droppingAny = true;
        }
        if (!droppingAny) {
            return tickets.containsKey(newPrimary) ? 0 : extraChunksIfAdded(newPrimary);
        }
        Set<Cell> projected = new HashSet<>(footprint.size() + 9);
        for (Cell c : tickets.keySet()) {
            if (slot != null && (c.equals(slot.primary) || c.equals(slot.lookahead)) && !c.equals(newPrimary) && isSoleHolder(botId, c)) {
                continue;
            }
            addAreaTo(projected, c);
        }
        addAreaTo(projected, newPrimary);
        return projected.size() - footprint.size();
    }

    private boolean isSoleHolder(UUID botId, Cell c) {
        Set<UUID> set = holders.get(c);
        return set != null && set.size() == 1 && set.contains(botId);
    }

    private Safety checkSafety(Cell center) {
        int radius = TICKET_RADIUS + backend.fringeRadius();
        int full = backend.fullStatusRank();
        boolean pending = false;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dz));
                int needed = dist <= TICKET_RADIUS ? full : backend.neededStatusRank(dist);
                Cell p = center.offset(dx, dz);
                Integer cached = known.get(p);
                if (cached != null && cached >= needed) continue;
                int liveRank = backend.liveStatusRank(p);
                if (liveRank >= needed) {
                    known.put(p, cached == null ? liveRank : Math.max(cached, liveRank));
                    continue;
                }
                if (cached != null) return Safety.UNGENERATED;
                pending = true;
                if (reads.containsKey(p)) continue;
                if (allowance <= 0 || reads.size() >= MAX_IN_FLIGHT_READS) continue;
                allowance--;
                reads.put(p, backend.readSavedStatusRank(p));
            }
        }
        return pending ? Safety.PENDING : Safety.SAFE;
    }

    private Outcome readyOutcome(Cell primary, boolean hasLookahead, boolean lookaheadBlocked) {
        boolean ok = backend.isLiveFull(primary) && backend.isEntityTicking(primary) && backend.isBlockTicking(primary);
        String state = ok
            ? (lookaheadBlocked ? "remote (edge ungen)" : hasLookahead ? "remote+la" : "remote")
            : "loading";
        return new Outcome(ok, state, lookaheadBlocked);
    }

    private void dropHeldOnly(UUID botId) {
        Slot slot = slots.get(botId);
        if (slot == null) return;
        Cell p = slot.primary;
        Cell la = slot.lookahead;
        slot.primary = null;
        slot.lookahead = null;
        if (p != null) detachCell(botId, p);
        if (la != null && !la.equals(p)) detachCell(botId, la);
    }

    public void release(UUID botId) {
        queue.remove(botId);
        naturalHolders.remove(botId);
        dropHeldOnly(botId);
        slots.remove(botId);
    }

    public void clearAll() {
        for (UUID id : new ArrayList<>(slots.keySet())) release(id);
        queue.clear();
        naturalHolders.clear();
        for (Map.Entry<Cell, UUID> e : new ArrayList<>(tickets.entrySet())) {
            backend.removeTicket(e.getKey(), e.getValue());
        }
        tickets.clear();
        holders.clear();
        footprint.clear();
        reads.clear();
    }

    public boolean holdsRemote(UUID botId) {
        Slot s = slots.get(botId);
        return s != null && s.primary != null;
    }

    @Nullable
    public Cell primaryCell(UUID botId) {
        Slot s = slots.get(botId);
        return s == null ? null : s.primary;
    }

    @Nullable
    public Cell lookaheadCell(UUID botId) {
        Slot s = slots.get(botId);
        return s == null ? null : s.lookahead;
    }

    public boolean isQueued(UUID botId) {
        return queue.contains(botId);
    }

    public int queuePosition(UUID botId) {
        int i = 1;
        for (UUID id : queue) {
            if (id.equals(botId)) return i;
            i++;
        }
        return 0;
    }

    public void resetRetry(UUID botId) {
        Slot s = slots.get(botId);
        if (s != null) s.retryArea = 0;
    }

    public void bumpAreaAge(UUID botId, int age) {
        Slot s = slots.get(botId);
        if (s != null) s.areaAge = age;
    }

    public Stats snapshot() {
        int actualBlock = 0;
        int actualEntity = 0;
        for (Cell c : footprint) {
            if (backend.isBlockTicking(c)) actualBlock++;
            if (backend.isEntityTicking(c)) actualEntity++;
        }
        Set<Cell> fullArea = new HashSet<>();
        for (Cell center : tickets.keySet()) {
            for (int dx = -TICKET_RADIUS; dx <= TICKET_RADIUS; dx++) {
                for (int dz = -TICKET_RADIUS; dz <= TICKET_RADIUS; dz++) {
                    fullArea.add(center.offset(dx, dz));
                }
            }
        }
        int actualFull = 0;
        for (Cell c : fullArea) {
            if (backend.isLiveFull(c)) actualFull++;
        }
        int remoteBots = 0;
        int lookaheadCenters = 0;
        for (Slot s : slots.values()) {
            if (s.primary != null) remoteBots++;
            if (s.lookahead != null) lookaheadCenters++;
        }
        return new Stats(
            backend.budget(), tickets.size(), lookaheadCenters, remoteBots, naturalHolders.size(),
            queue.size(), reads.size(), footprint.size(), actualBlock,
            tickets.size(), actualEntity, fullArea.size(), actualFull, deniedUngenerated
        );
    }

    private static void addAreaTo(Set<Cell> out, Cell center) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                out.add(center.offset(dx, dz));
            }
        }
    }
}
