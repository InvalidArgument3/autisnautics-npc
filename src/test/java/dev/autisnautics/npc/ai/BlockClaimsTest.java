package dev.autisnautics.npc.ai;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BlockClaimsTest {
    long tick;
    final BlockClaims claims = new BlockClaims(() -> tick);
    final List<Long> blocks = List.of((1L << 38) | 23, (2L << 38) | 23, (3L << 38) | 23);
    final UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);

    Long pick(UUID id) {
        return blocks.stream().filter(p -> !claims.isClaimedByOther(id, "world", p))
                .filter(p -> claims.claim(id, "world", p, 10)).findFirst().orElse(null);
    }

    @Test void distinctOrWait() {
        assertEquals(blocks, List.of(pick(a), pick(b), pick(c)));
        assertNull(pick(new UUID(0, 4)));
    }

    @Test void soloKeepsNearestAndRenews() {
        assertEquals(blocks.getFirst(), pick(a));
        tick = 9;
        assertEquals(blocks.getFirst(), pick(a));
        tick = 18;
        assertFalse(claims.claim(b, "world", blocks.getFirst(), 10));
        tick++;
        assertEquals(blocks.getFirst(), pick(b));
    }

    @Test void staleReleaseCannotCancelSuccessor() {
        long first = pick(a);
        tick = 10;
        assertEquals(first, pick(b));
        claims.release(a, "world", first);
        assertTrue(claims.isClaimedByOther(a, "world", first));
    }

    @Test void completionCancelAndDeath() {
        Long first = pick(a);
        claims.release(b, "world", first);
        assertTrue(claims.isClaimedByOther(b, "world", first));
        assertTrue(claims.claim(b, "nether", first, 10));
        claims.release(a, "world", first);
        assertEquals(first, pick(b));
        claims.releaseAll(b);
        assertEquals(first, pick(c));
        assertFalse(claims.isClaimedByOther(c, "nether", first));
    }
}
