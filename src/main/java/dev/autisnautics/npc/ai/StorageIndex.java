package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ae2StorageCompat;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.items.IItemHandler;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Claim-aware, bounded per-owner storage cache backed by NeoForge's
 * {@link BlockCapabilityCache}. Staff-designated routes always take priority;
 * auto-discovered containers are cached lazily on demand with TTL refresh and
 * block-break/place invalidation.
 */
public final class StorageIndex {
    public static final long DEFAULT_TTL_TICKS = 600L; // 30 seconds
    private static final Map<UUID, Cache<PosKey, BlockCapabilityCache<IItemHandler, Direction>>> OWNER_CACHES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_SCAN_TICK = new ConcurrentHashMap<>();
    private static boolean eventsRegistered;

    private StorageIndex() {}

    public record PosKey(ResourceLocation dim, long posLong) {
        public static PosKey of(ResourceLocation dim, BlockPos pos) {
            return new PosKey(dim, pos.asLong());
        }
        public BlockPos pos() {
            return BlockPos.of(posLong);
        }
    }

    /** Exact-quantity extraction plan: never over-pull beyond available, needed, or inventory room. */
    public static int planExtract(int available, int needed, int room) {
        if (available <= 0 || needed <= 0 || room <= 0) return 0;
        return Math.min(available, Math.min(needed, room));
    }

    /** Register block break/place invalidation hooks once on the NeoForge event bus. */
    public static void init() {
        if (eventsRegistered) return;
        eventsRegistered = true;
        NeoForge.EVENT_BUS.addListener((BlockEvent.BreakEvent e) -> {
            if (e.getLevel() instanceof ServerLevel sl) invalidate(sl.dimension().location(), e.getPos());
        });
        NeoForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent e) -> {
            if (e.getLevel() instanceof ServerLevel sl) invalidate(sl.dimension().location(), e.getPos());
        });
    }

    /**
     * Whether this bot may take from containers nobody pointed out to it: the server option allows it and its
     * owner has not limited their bots to marked containers.
     */
    public static boolean autoPull(BotPlayer bot) {
        if (!NpcConfig.AUTO_PULL_NEARBY.get()) return false;
        var m = dev.autisnautics.npc.bot.BotManager.getOrNull();
        return m == null || bot.record == null || !m.registry.markedOnly(bot.record.owner);
    }

    public static void invalidate(ResourceLocation dim, BlockPos pos) {
        PosKey key = PosKey.of(dim, pos);
        for (var cache : OWNER_CACHES.values()) {
            cache.invalidate(key);
        }
    }

    /**
     * Find a nearby permitted cached container (or lazily discover within configured radius)
     * that contains at least one item matching {@code sample}.
     * Returns null when auto-pull is disabled or no permitted container has the item.
     */
    public static BlockPos findNearby(BotPlayer bot, ItemStack sample) {
        if (!autoPull(bot) || sample.isEmpty()) return null;
        ServerLevel level = bot.serverLevel();
        UUID owner = bot.record != null ? bot.record.owner : bot.getUUID();
        int maxCached = NpcConfig.MAX_CACHED_STORAGES.get();
        int radius = NpcConfig.STORAGE_SCAN_RADIUS.get();
        ResourceLocation dim = level.dimension().location();

        var cache = OWNER_CACHES.computeIfAbsent(owner,
                id -> new Cache<>(maxCached, DEFAULT_TTL_TICKS, level::getGameTime));
        cache.setMaxSize(maxCached);

        // 1. Check already-cached permitted containers first (zero chunk scanning).
        for (PosKey key : cache.keys()) {
            if (!key.dim().equals(dim)) continue;
            BlockPos pos = key.pos();
            if (!level.isLoaded(pos) || !pos.closerThan(bot.blockPosition(), radius + 4)) continue;
            if (!Protection.canUse(bot, pos)) {
                cache.invalidate(key);
                continue;
            }
            var cap = cache.get(key);
            if (cap != null) {
                IItemHandler handler = cap.getCapability();
                if (handler != null && containsItem(handler, sample)) return pos;
            }
            if (Ae2StorageCompat.isAvailable() && Ae2StorageCompat.contains(bot, pos, sample)) {
                return pos;
            }
        }

        // 2. Lazy on-demand scan with per-owner cooldown (at most once per 40 ticks / 2s).
        long now = level.getGameTime();
        long last = LAST_SCAN_TICK.getOrDefault(owner, Long.MIN_VALUE / 2);
        if (now - last < 40L) return null;
        LAST_SCAN_TICK.put(owner, now);

        BlockPos origin = bot.blockPosition();
        int r = Math.min(radius, 32);
        int found = 0;
        for (int dy = -Math.min(r, 8); dy <= Math.min(r, 8); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r * r) continue;
                    if (found >= maxCached) return null;
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.isLoaded(pos)) continue;
                    if (!Protection.canUse(bot, pos)) continue;
                    boolean hasCap = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) != null;
                    boolean isAe2 = Ae2StorageCompat.isAvailable() && Ae2StorageCompat.isGridHost(level, pos);
                    if (!hasCap && !isAe2) continue;
                    found++;
                    PosKey pk = PosKey.of(dim, pos);
                    BlockCapabilityCache<IItemHandler, Direction> capCache = hasCap
                            ? BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, level, pos.immutable(), null)
                            : null;
                    cache.put(pk, capCache, true);
                    if (capCache != null) {
                        IItemHandler h = capCache.getCapability();
                        if (h != null && containsItem(h, sample)) return pos.immutable();
                    }
                    if (isAe2 && Ae2StorageCompat.contains(bot, pos, sample)) {
                        return pos.immutable();
                    }
                }
            }
        }
        return null;
    }

    private static boolean containsItem(IItemHandler handler, ItemStack sample) {
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack s = handler.getStackInSlot(i);
            if (!s.isEmpty() && s.is(sample.getItem())) return true;
        }
        return false;
    }

    /**
     * Collect item IDs present in nearby owner-permitted cached containers (with bounded lazy
     * discovery on cooldown). Used by {@link StorageRoutes#supplyItems} so crafting planners
     * see Priority 2 undesignated chests even when manual storage rules are empty.
     */
    public static void collectNearbyItems(BotPlayer bot, Set<String> out, Set<String> supplyAttempts) {
        if (!autoPull(bot)) return;
        ServerLevel level = bot.serverLevel();
        UUID owner = bot.record != null ? bot.record.owner : bot.getUUID();
        int maxCached = NpcConfig.MAX_CACHED_STORAGES.get();
        int radius = NpcConfig.STORAGE_SCAN_RADIUS.get();
        ResourceLocation dim = level.dimension().location();

        var cache = OWNER_CACHES.computeIfAbsent(owner,
                id -> new Cache<>(maxCached, DEFAULT_TTL_TICKS, level::getGameTime));
        cache.setMaxSize(maxCached);

        for (PosKey key : cache.keys()) {
            if (!key.dim().equals(dim)) continue;
            BlockPos pos = key.pos();
            if (!level.isLoaded(pos) || !pos.closerThan(bot.blockPosition(), radius + 4)) continue;
            if (!Protection.canUse(bot, pos)) {
                cache.invalidate(key);
                continue;
            }
            var cap = cache.get(key);
            if (cap != null) {
                IItemHandler handler = cap.getCapability();
                if (handler != null) collectHandlerItems(handler, pos, out, supplyAttempts);
            }
        }

        long now = level.getGameTime();
        long last = LAST_SCAN_TICK.getOrDefault(owner, Long.MIN_VALUE / 2);
        if (now - last < 40L) return;
        LAST_SCAN_TICK.put(owner, now);

        BlockPos origin = bot.blockPosition();
        int r = Math.min(radius, 32);
        int found = 0;
        for (int dy = -Math.min(r, 8); dy <= Math.min(r, 8); dy++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (dx * dx + dy * dy + dz * dz > r * r) continue;
                    if (found >= maxCached) return;
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.isLoaded(pos) || !Protection.canUse(bot, pos)) continue;
                    boolean hasCap = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) != null;
                    boolean isAe2 = Ae2StorageCompat.isAvailable() && Ae2StorageCompat.isGridHost(level, pos);
                    if (!hasCap && !isAe2) continue;
                    found++;
                    PosKey pk = PosKey.of(dim, pos);
                    BlockCapabilityCache<IItemHandler, Direction> capCache = hasCap
                            ? BlockCapabilityCache.create(Capabilities.ItemHandler.BLOCK, level, pos.immutable(), null)
                            : null;
                    cache.put(pk, capCache, true);
                    if (capCache != null) {
                        IItemHandler h = capCache.getCapability();
                        if (h != null) collectHandlerItems(h, pos, out, supplyAttempts);
                    }
                }
            }
        }
    }

    private static void collectHandlerItems(IItemHandler handler, BlockPos pos, Set<String> out, Set<String> supplyAttempts) {
        long posLong = pos.asLong();
        for (int i = 0; i < handler.getSlots(); i++) {
            ItemStack s = handler.getStackInSlot(i);
            if (!s.isEmpty() && RecipeSupplies.supplyCandidate(s) && !Packs.isPack(s)) {
                String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                if (!supplyAttempts.contains(id + "@" + posLong)) out.add(id);
            }
        }
    }

    /**
     * Pure bounded cache with TTL, LRU eviction, claim guard, and priority selection.
     * Kept free of Minecraft runtime classes so JUnit tests run cleanly without a server.
     */
    public static final class Cache<K, V> {
        private final long ttlTicks;
        private final LongSupplier clock;
        private int maxSize;
        private final LinkedHashMap<K, Entry<V>> entries = new LinkedHashMap<>(16, 0.75f, true);

        private record Entry<V>(V value, long expiresAt) {}

        public Cache(int maxSize, long ttlTicks, LongSupplier clock) {
            this.maxSize = Math.max(1, maxSize);
            this.ttlTicks = Math.max(1L, ttlTicks);
            this.clock = Objects.requireNonNull(clock);
        }

        public void setMaxSize(int maxSize) {
            this.maxSize = Math.max(1, maxSize);
            evictOverflow();
        }

        public int size() {
            pruneExpired();
            return entries.size();
        }

        public List<K> keys() {
            pruneExpired();
            return new ArrayList<>(entries.keySet());
        }

        public V get(K key) {
            Entry<V> e = entries.get(key);
            if (e == null) return null;
            if (clock.getAsLong() >= e.expiresAt()) {
                entries.remove(key);
                return null;
            }
            return e.value();
        }

        /** Store {@code value} only if {@code permitted} is true (claim safety guard). */
        public boolean put(K key, V value, boolean permitted) {
            if (!permitted) return false;
            pruneExpired();
            entries.put(key, new Entry<>(value, clock.getAsLong() + ttlTicks));
            evictOverflow();
            return true;
        }

        public void invalidate(K key) {
            entries.remove(key);
        }

        public void clear() {
            entries.clear();
        }

        /**
         * Select the first matching storage key in strict priority order:
         * Priority 1 = staff-designated, Priority 2 = auto-discovered cached entries.
         */
        public K selectBest(List<K> designated, Predicate<K> permitted, Predicate<K> hasItem) {
            for (K k : designated) {
                if (permitted.test(k) && hasItem.test(k)) return k;
            }
            pruneExpired();
            for (K k : entries.keySet()) {
                if (permitted.test(k) && hasItem.test(k)) return k;
            }
            return null;
        }

        /** Exact-quantity extraction plan: never over-pull beyond available, needed, or inventory room. */
        public static int planExtract(int available, int needed, int room) {
            if (available <= 0 || needed <= 0 || room <= 0) return 0;
            return Math.min(available, Math.min(needed, room));
        }

        private void pruneExpired() {
            long now = clock.getAsLong();
            entries.entrySet().removeIf(en -> now >= en.getValue().expiresAt());
        }

        private void evictOverflow() {
            Iterator<Map.Entry<K, Entry<V>>> it = entries.entrySet().iterator();
            while (entries.size() > maxSize && it.hasNext()) {
                it.next();
                it.remove();
            }
        }
    }
}
