package dev.autisnautics.npc.sort;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SortFilterTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static SortFilter.ContainerEntry entry(long pos, SortFilter.Role role, boolean smart, String... rawRules) {
        return new SortFilter.ContainerEntry(
            "minecraft:overworld",
            pos,
            OWNER,
            role,
            SortFilter.sanitizeRules(Arrays.asList(rawRules)),
            smart
        );
    }

    @Test
    void exactItemIdMatchesCaseInsensitive() {
        SortFilter.Rule r = SortFilter.parseRule("Minecraft:Diamond");
        assertNotNull(r);
        assertFalse(r.negated());
        assertFalse(r.explicitTag());
        assertFalse(r.wildcard());
        assertTrue(r.matchesExact("minecraft:diamond"));
        assertFalse(r.matchesExact("minecraft:emerald"));
    }

    @Test
    void tagMatchesWithAndWithoutHash() {
        SortFilter.Rule withHash = SortFilter.parseRule("#c:gems");
        SortFilter.Rule withoutHash = SortFilter.parseRule("c:gems");
        assertNotNull(withHash);
        assertNotNull(withoutHash);
        assertTrue(withHash.explicitTag());
        assertFalse(withoutHash.explicitTag());

        List<String> tags = List.of("c:gems", "minecraft:beacon_payment_items");
        assertTrue(withHash.matchesTag(tags));
        assertTrue(withoutHash.matchesTag(tags));
        assertFalse(withHash.matchesTag(List.of("c:ingots")));
    }

    @Test
    void wildcardsMatchNamespaceSuffixAndTagPrefix() {
        SortFilter.Rule modWild = SortFilter.parseRule("create:*");
        SortFilter.Rule suffixWild = SortFilter.parseRule("*_ingot");
        SortFilter.Rule tagPrefixWild = SortFilter.parseRule("#c:ores/*");

        assertNotNull(modWild);
        assertNotNull(suffixWild);
        assertNotNull(tagPrefixWild);

        assertTrue(modWild.matchesWildcard("create:andesite_alloy", List.of()));
        assertFalse(modWild.matchesWildcard("minecraft:iron_ingot", List.of()));

        assertTrue(suffixWild.matchesWildcard("minecraft:iron_ingot", List.of()));
        assertTrue(suffixWild.matchesWildcard("create:brass_ingot", List.of()));
        assertFalse(suffixWild.matchesWildcard("minecraft:diamond", List.of()));

        assertTrue(tagPrefixWild.matchesWildcard("minecraft:raw_iron", List.of("c:ores/iron")));
        assertFalse(tagPrefixWild.matchesWildcard("minecraft:iron_ingot", List.of("c:ingots/iron")));
    }

    @Test
    void negationExcludesMatchingItems() {
        SortFilter.ContainerEntry c = entry(10L, SortFilter.Role.FILTERED, true, "c:gems", "!minecraft:rotten_flesh", "!#c:raw_materials");
        assertTrue(c.matchesTagOrWildcard("minecraft:diamond", List.of("c:gems")));
        assertFalse(c.matchesTagOrWildcard("minecraft:rotten_flesh", List.of("c:gems")));
        assertFalse(c.matchesTagOrWildcard("minecraft:raw_gold", List.of("c:gems", "c:raw_materials")));
    }

    @Test
    void priorityOrderExactThenTagThenSmartThenOverflow() {
        List<SortFilter.ContainerEntry> containers = List.of(
            entry(1L, SortFilter.Role.OVERFLOW, false),
            entry(2L, SortFilter.Role.FILTERED, true), // smart-match candidate
            entry(3L, SortFilter.Role.FILTERED, false, "#c:gems"),
            entry(4L, SortFilter.Role.FILTERED, false, "minecraft:diamond")
        );

        // 1. Exact beats tag, smart, overflow
        SortFilter.Destination dExact = SortFilter.selectDestination(
            "minecraft:diamond", List.of("c:gems"), containers, p -> true, p -> p == 2L
        );
        assertEquals(new SortFilter.Destination(4L, SortFilter.MatchKind.EXACT), dExact);

        // 2. Tag beats smart and overflow
        SortFilter.Destination dTag = SortFilter.selectDestination(
            "minecraft:emerald", List.of("c:gems"), containers, p -> true, p -> p == 2L
        );
        assertEquals(new SortFilter.Destination(3L, SortFilter.MatchKind.TAG), dTag);

        // 3. Smart match beats overflow
        SortFilter.Destination dSmart = SortFilter.selectDestination(
            "minecraft:oak_planks", List.of("minecraft:planks"), containers, p -> true, p -> p == 2L
        );
        assertEquals(new SortFilter.Destination(2L, SortFilter.MatchKind.SMART), dSmart);

        // 4. Overflow fallback
        SortFilter.Destination dOverflow = SortFilter.selectDestination(
            "minecraft:dirt", List.of(), containers, p -> true, p -> false
        );
        assertEquals(new SortFilter.Destination(1L, SortFilter.MatchKind.OVERFLOW), dOverflow);
    }

    @Test
    void foreignClaimDenialSkipsForbiddenContainer() {
        List<SortFilter.ContainerEntry> containers = List.of(
            entry(100L, SortFilter.Role.FILTERED, false, "minecraft:diamond"), // forbidden
            entry(200L, SortFilter.Role.OVERFLOW, false) // permitted
        );

        SortFilter.Destination d = SortFilter.selectDestination(
            "minecraft:diamond", List.of(), containers, p -> p != 100L, p -> false
        );
        assertEquals(new SortFilter.Destination(200L, SortFilter.MatchKind.OVERFLOW), d);
    }

    @Test
    void fullDestinationTransferNeverLosesOrDuplicatesItems() {
        int[] src = {64};
        int[] dst = {60};
        int dstCap = 64;

        SortFilter.TransferEndpoint srcEp = new SortFilter.TransferEndpoint() {
            @Override public int extract(int amount, boolean simulate) {
                int take = Math.min(amount, src[0]);
                if (!simulate) src[0] -= take;
                return take;
            }
            @Override public int insert(int amount, boolean simulate) {
                if (!simulate) src[0] += amount;
                return amount;
            }
        };
        SortFilter.TransferEndpoint dstEp = new SortFilter.TransferEndpoint() {
            @Override public int extract(int amount, boolean simulate) { return 0; }
            @Override public int insert(int amount, boolean simulate) {
                int fit = Math.min(amount, dstCap - dst[0]);
                if (!simulate) dst[0] += fit;
                return fit;
            }
        };

        int moved = SortFilter.safeTransfer(srcEp, dstEp, 64);
        assertEquals(4, moved);
        assertEquals(60, src[0]);
        assertEquals(64, dst[0]);
        assertEquals(124, src[0] + dst[0]);
    }

    @Test
    void partialInsertReturnsRemainderToSource() {
        int[] src = {10};
        int[] dst = {0};

        SortFilter.TransferEndpoint srcEp = new SortFilter.TransferEndpoint() {
            @Override public int extract(int amount, boolean simulate) {
                int take = Math.min(amount, src[0]);
                if (!simulate) src[0] -= take;
                return take;
            }
            @Override public int insert(int amount, boolean simulate) {
                if (!simulate) src[0] += amount;
                return amount;
            }
        };
        SortFilter.TransferEndpoint dstEp = new SortFilter.TransferEndpoint() {
            @Override public int extract(int amount, boolean simulate) { return 0; }
            @Override public int insert(int amount, boolean simulate) {
                if (simulate) return amount; // optimistic simulate
                int actual = Math.min(amount, 3);
                dst[0] += actual;
                return actual;
            }
        };

        int moved = SortFilter.safeTransfer(srcEp, dstEp, 10);
        assertEquals(3, moved);
        assertEquals(7, src[0]);
        assertEquals(3, dst[0]);
    }

    @Test
    void malformedRulesAreRejectedAndSanitized() {
        assertNotNull(SortFilter.validate(""));
        assertNotNull(SortFilter.validate("   "));
        assertNotNull(SortFilter.validate("!"));
        assertNotNull(SortFilter.validate("#"));
        assertNotNull(SortFilter.validate("!!c:gems"));
        assertNotNull(SortFilter.validate("##c:gems"));
        assertNotNull(SortFilter.validate("minecraft:diamond;drop table"));
        assertNotNull(SortFilter.validate("a".repeat(SortFilter.MAX_RULE_LENGTH + 1)));

        List<SortFilter.Rule> cleaned = SortFilter.sanitizeRules(List.of(
            "c:gems",
            "  ",
            "!#c:trash",
            "bad rule with spaces",
            "c:gems" // duplicate
        ));
        assertEquals(2, cleaned.size());
    }

    @Test
    void roleCyclingCoversAllRoles() {
        SortFilter.Role r = SortFilter.Role.NONE;
        r = r.next(); assertEquals(SortFilter.Role.INBOX, r);
        r = r.next(); assertEquals(SortFilter.Role.FILTERED, r);
        r = r.next(); assertEquals(SortFilter.Role.OVERFLOW, r);
        r = r.next(); assertEquals(SortFilter.Role.NONE, r);
    }
}
