package dev.autisnautics.npc.ai;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class StorageIndexTest {

    @Test
    void priorityOrderPrefersStaffDesignatedOverAutoDiscovered() {
        AtomicLong clock = new AtomicLong(0);
        var cache = new StorageIndex.Cache<String, String>(8, 600, clock::get);
        cache.put("auto_chest", "handler_auto", true);

        String picked = cache.selectBest(
                List.of("staff_chest"),
                k -> true,
                k -> k.equals("staff_chest") || k.equals("auto_chest"));
        assertEquals("staff_chest", picked);

        String fallback = cache.selectBest(
                List.of("staff_chest"),
                k -> true,
                k -> k.equals("auto_chest"));
        assertEquals("auto_chest", fallback);
    }

    @Test
    void cacheReuseTtlAndInvalidationOnBlockBreak() {
        AtomicLong clock = new AtomicLong(100);
        var cache = new StorageIndex.Cache<String, String>(4, 200, clock::get);
        assertTrue(cache.put("chest_a", "handler_a", true));
        assertEquals("handler_a", cache.get("chest_a"));

        // Still valid before TTL expires
        clock.set(299);
        assertEquals("handler_a", cache.get("chest_a"));

        // Expires at TTL
        clock.set(300);
        assertNull(cache.get("chest_a"));

        // Explicit invalidation on block break
        assertTrue(cache.put("chest_b", "handler_b", true));
        cache.invalidate("chest_b");
        assertNull(cache.get("chest_b"));
    }

    @Test
    void claimGuardDeniesForeignClaimsAndAllowsPermitted() {
        AtomicLong clock = new AtomicLong(0);
        var cache = new StorageIndex.Cache<String, String>(8, 600, clock::get);
        Set<String> foreign = Set.of("foreign_chest");

        assertFalse(cache.put("foreign_chest", "nope", false));
        assertEquals(0, cache.size());
        assertTrue(cache.put("own_chest", "ok", true));
        assertEquals(1, cache.size());

        String chosen = cache.selectBest(
                List.of("foreign_chest"),
                k -> !foreign.contains(k),
                k -> true);
        assertEquals("own_chest", chosen);
    }

    @Test
    void boundedMaxContainerCapEvictsOldest() {
        AtomicLong clock = new AtomicLong(0);
        var cache = new StorageIndex.Cache<String, String>(2, 600, clock::get);
        cache.put("c1", "h1", true);
        cache.put("c2", "h2", true);
        cache.put("c3", "h3", true);

        assertEquals(2, cache.size());
        assertNull(cache.get("c1"));
        assertEquals("h2", cache.get("c2"));
        assertEquals("h3", cache.get("c3"));
    }

    @Test
    void planExtractNeverOverPulls() {
        assertEquals(5, StorageIndex.Cache.planExtract(20, 5, 64));
        assertEquals(4, StorageIndex.Cache.planExtract(4, 10, 64));
        assertEquals(3, StorageIndex.Cache.planExtract(20, 10, 3));
        assertEquals(0, StorageIndex.Cache.planExtract(0, 10, 64));
        assertEquals(0, StorageIndex.Cache.planExtract(10, 0, 64));
        assertEquals(0, StorageIndex.Cache.planExtract(10, 5, 0));
    }

    @Test
    void emptyDesignatedRulesStillDiscoverPermittedCachedContainer() {
        AtomicLong clock = new AtomicLong(0);
        var cache = new StorageIndex.Cache<String, String>(8, 600, clock::get);
        cache.put("undesignated_chest", "oak_planks", true);

        String picked = cache.selectBest(
                List.of(),
                k -> true,
                k -> k.equals("undesignated_chest"));
        assertEquals("undesignated_chest", picked);

        // Claim-denied undesignated container is ignored
        String denied = cache.selectBest(
                List.of(),
                k -> false,
                k -> k.equals("undesignated_chest"));
        assertNull(denied);
    }
}
