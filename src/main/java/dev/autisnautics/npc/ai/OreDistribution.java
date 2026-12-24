package dev.autisnautics.npc.ai;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.heightproviders.BiasedToBottomHeight;
import net.minecraft.world.level.levelgen.heightproviders.ConstantHeight;
import net.minecraft.world.level.levelgen.heightproviders.HeightProvider;
import net.minecraft.world.level.levelgen.heightproviders.TrapezoidHeight;
import net.minecraft.world.level.levelgen.heightproviders.UniformHeight;
import net.minecraft.world.level.levelgen.heightproviders.VeryBiasedToBottomHeight;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;
import net.minecraft.world.level.levelgen.structure.templatesystem.BlockMatchTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.RuleTest;
import net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Lightweight worldgen ore-distribution cache built once per server start / datapack reload from
 * {@link RegistryAccess}: biomes -> generationSettings -> PlacedFeature -> ConfiguredFeature / OreConfiguration.
 * Does not use EMI or chunk scanning.
 */
public final class OreDistribution {
    /** Default travel penalty per vertical block when ranking candidate ore bands. */
    public static final double DEFAULT_TRAVEL_PENALTY = 0.01;

    private static volatile OreDistribution CURRENT = new OreDistribution(Map.of());

    public enum HeightShape {
        UNIFORM,
        TRAPEZOID,
        BIASED_TO_BOTTOM,
        VERY_BIASED_TO_BOTTOM,
        UNKNOWN
    }

    public record OreBand(
        int minY,
        int maxY,
        int peakY,
        HeightShape shape,
        double veinsPerChunk,
        Set<String> targetBlocks,
        Set<String> hostBlocks,
        Set<String> biomes,
        String featureId
    ) {
        /** Approximate peak veins-per-chunk-per-Y-block density. */
        public double densityPerY() {
            int span = Math.max(1, maxY - minY + 1);
            return switch (shape) {
                case TRAPEZOID, BIASED_TO_BOTTOM, VERY_BIASED_TO_BOTTOM -> 2.0 * veinsPerChunk / span;
                case UNIFORM, UNKNOWN -> veinsPerChunk / span;
            };
        }

        /** Rank score balancing expected veins-per-chunk against vertical travel distance from {@code currentY}. */
        public double score(int currentY, double travelPenaltyPerBlock) {
            return veinsPerChunk - Math.abs(peakY - currentY) * travelPenaltyPerBlock;
        }
    }

    private final Map<String, List<OreBand>> byBlock;

    OreDistribution(Map<String, List<OreBand>> byBlock) {
        this.byBlock = byBlock;
    }

    public static OreDistribution current() {
        return CURRENT;
    }

    public static void clear() {
        CURRENT = new OreDistribution(Map.of());
    }

    /** Rebuild the global cache from the server's {@link RegistryAccess}. */
    public static OreDistribution rebuild(RegistryAccess access, int worldMinY, int worldMaxY) {
        OreDistribution built = build(access, worldMinY, worldMaxY);
        CURRENT = built;
        return built;
    }

    /** Build an immutable cache from {@link RegistryAccess} without mutating {@link #CURRENT}. */
    public static OreDistribution build(RegistryAccess access, int worldMinY, int worldMaxY) {
        Map<String, List<OreBand>> map = new LinkedHashMap<>();
        var biomeRegistry = access.registryOrThrow(Registries.BIOME);
        for (Holder.Reference<Biome> biomeHolder : biomeRegistry.holders().toList()) {
            String biomeId = biomeHolder.key().location().toString();
            List<HolderSet<PlacedFeature>> stages = biomeHolder.value().getGenerationSettings().features();
            for (HolderSet<PlacedFeature> stage : stages) {
                for (Holder<PlacedFeature> placedHolder : stage) {
                    PlacedFeature placed = placedHolder.value();
                    ConfiguredFeature<?, ?> configured = placed.feature().value();
                    if (!(configured.config() instanceof OreConfiguration oreConfig)) continue;

                    String featureId = placedHolder.unwrapKey()
                        .map(k -> k.location().toString())
                        .orElse("<inline>");

                    Set<String> targetBlocks = new LinkedHashSet<>();
                    Set<String> hostBlocks = new LinkedHashSet<>();
                    for (OreConfiguration.TargetBlockState target : oreConfig.targetStates) {
                        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(target.state.getBlock());
                        targetBlocks.add(id.toString());
                        String host = describeRule(target.target);
                        if (!host.isEmpty()) hostBlocks.add(host);
                    }
                    if (targetBlocks.isEmpty()) continue;

                    int minY = worldMinY;
                    int maxY = worldMaxY;
                    int peakY = computePeakY(minY, maxY, HeightShape.UNKNOWN, 0);
                    HeightShape shape = HeightShape.UNKNOWN;
                    double count = 1.0;
                    double rarity = 1.0;
                    boolean hasHeight = false;

                    for (PlacementModifier mod : placed.placement()) {
                        if (mod instanceof HeightRangePlacement hrp) {
                            HeightProvider hp = readField(hrp, "height", HeightProvider.class);
                            if (hp != null) {
                                HeightSpec spec = extractHeight(hp, worldMinY, worldMaxY);
                                minY = spec.minY;
                                maxY = spec.maxY;
                                shape = spec.shape;
                                peakY = computePeakY(minY, maxY, shape, spec.plateau);
                                hasHeight = true;
                            }
                        } else if (mod instanceof CountPlacement cp) {
                            IntProvider provider = readField(cp, "count", IntProvider.class);
                            if (provider != null) count = average(provider);
                        } else if (mod instanceof RarityFilter rf) {
                            Integer chance = readField(rf, "chance", Integer.class);
                            if (chance != null && chance > 0) rarity = 1.0 / chance;
                        }
                    }
                    if (!hasHeight) continue;

                    double veinsPerChunk = Math.max(0.0, count * rarity);
                    OreBand band = new OreBand(
                        minY, maxY, peakY, shape, veinsPerChunk,
                        Collections.unmodifiableSet(targetBlocks),
                        Collections.unmodifiableSet(hostBlocks),
                        Set.of(biomeId),
                        featureId
                    );
                    for (String blockId : targetBlocks) {
                        map.computeIfAbsent(blockId, k -> new ArrayList<>()).add(band);
                    }
                }
            }
        }
        Map<String, List<OreBand>> frozen = new LinkedHashMap<>(map.size());
        for (var e : map.entrySet()) {
            frozen.put(e.getKey(), List.copyOf(e.getValue()));
        }
        return new OreDistribution(Collections.unmodifiableMap(frozen));
    }

    public List<OreBand> bandsFor(String blockId) {
        return byBlock.getOrDefault(blockId, List.of());
    }

    public List<OreBand> bandsFor(Block block) {
        return bandsFor(BuiltInRegistries.BLOCK.getKey(block).toString());
    }

    /** Convenience lookup against {@link #CURRENT}; returns empty when no OreConfiguration exists. */
    public static OptionalInt lookupBestY(Block block, int currentY, @Nullable String currentBiome) {
        return bestY(CURRENT.bandsFor(block), currentY, currentBiome, DEFAULT_TRAVEL_PENALTY);
    }

    public static OptionalInt bestY(List<OreBand> bands, int currentY, @Nullable String currentBiome) {
        return bestY(bands, currentY, currentBiome, DEFAULT_TRAVEL_PENALTY);
    }

    public static OptionalInt bestY(List<OreBand> bands, int currentY, @Nullable String currentBiome, double travelPenaltyPerBlock) {
        OreBand best = pickBestBand(bands, currentY, currentBiome, travelPenaltyPerBlock);
        return best == null ? OptionalInt.empty() : OptionalInt.of(best.peakY());
    }

    @Nullable
    public static OreBand pickBestBand(List<OreBand> bands, int currentY, @Nullable String currentBiome) {
        return pickBestBand(bands, currentY, currentBiome, DEFAULT_TRAVEL_PENALTY);
    }

    @Nullable
    public static OreBand pickBestBand(List<OreBand> bands, int currentY, @Nullable String currentBiome, double travelPenaltyPerBlock) {
        if (bands.isEmpty()) return null;
        List<OreBand> candidates = bands;
        if (currentBiome != null && !currentBiome.isEmpty()) {
            List<OreBand> matching = bands.stream()
                .filter(b -> b.biomes().isEmpty() || b.biomes().contains(currentBiome))
                .toList();
            if (!matching.isEmpty()) candidates = matching;
        }
        return candidates.stream()
            .max(Comparator.comparingDouble((OreBand b) -> b.score(currentY, travelPenaltyPerBlock))
                .thenComparingDouble(OreBand::veinsPerChunk)
                .thenComparingInt(b -> -Math.abs(b.peakY() - currentY)))
            .orElse(null);
    }

    /**
     * Pure height-range peak calculation used both when building from worldgen and in unit tests.
     * For {@link HeightShape#UNIFORM} and {@link HeightShape#TRAPEZOID} (including triangle, plateau == 0),
     * returns the midpoint. For bottom-biased shapes, returns a point weighted toward {@code minY}.
     */
    public static int computePeakY(int minY, int maxY, HeightShape shape, int plateau) {
        int lo = Math.min(minY, maxY);
        int hi = Math.max(minY, maxY);
        if (lo == hi) return lo;
        return switch (shape) {
            case BIASED_TO_BOTTOM -> lo + Math.max(0, (hi - lo) / 4);
            case VERY_BIASED_TO_BOTTOM -> lo + Math.max(0, (hi - lo) / 8);
            case UNIFORM, TRAPEZOID, UNKNOWN -> lo + (hi - lo) / 2;
        };
    }

    private record HeightSpec(int minY, int maxY, HeightShape shape, int plateau) {}

    private static HeightSpec extractHeight(HeightProvider hp, int worldMinY, int worldMaxY) {
        if (hp instanceof UniformHeight uh) {
            int lo = resolveAnchor(readField(uh, "minInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            int hi = resolveAnchor(readField(uh, "maxInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            return new HeightSpec(Math.min(lo, hi), Math.max(lo, hi), HeightShape.UNIFORM, 0);
        }
        if (hp instanceof TrapezoidHeight th) {
            int lo = resolveAnchor(readField(th, "minInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            int hi = resolveAnchor(readField(th, "maxInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            Integer plateau = readField(th, "plateau", Integer.class);
            return new HeightSpec(Math.min(lo, hi), Math.max(lo, hi), HeightShape.TRAPEZOID, plateau != null ? plateau : 0);
        }
        if (hp instanceof BiasedToBottomHeight bh) {
            int lo = resolveAnchor(readField(bh, "minInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            int hi = resolveAnchor(readField(bh, "maxInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            return new HeightSpec(Math.min(lo, hi), Math.max(lo, hi), HeightShape.BIASED_TO_BOTTOM, 0);
        }
        if (hp instanceof VeryBiasedToBottomHeight vbh) {
            int lo = resolveAnchor(readField(vbh, "minInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            int hi = resolveAnchor(readField(vbh, "maxInclusive", VerticalAnchor.class), worldMinY, worldMaxY);
            return new HeightSpec(Math.min(lo, hi), Math.max(lo, hi), HeightShape.VERY_BIASED_TO_BOTTOM, 0);
        }
        if (hp instanceof ConstantHeight ch) {
            int y = resolveAnchor(ch.getValue(), worldMinY, worldMaxY);
            return new HeightSpec(y, y, HeightShape.UNIFORM, 0);
        }
        return new HeightSpec(worldMinY, worldMaxY, HeightShape.UNKNOWN, 0);
    }

    private static int resolveAnchor(@Nullable VerticalAnchor anchor, int worldMinY, int worldMaxY) {
        if (anchor instanceof VerticalAnchor.Absolute abs) return abs.y();
        if (anchor instanceof VerticalAnchor.AboveBottom ab) return worldMinY + ab.offset();
        if (anchor instanceof VerticalAnchor.BelowTop bt) return worldMaxY - bt.offset();
        return worldMinY;
    }

    private static double average(IntProvider provider) {
        return (provider.getMinValue() + provider.getMaxValue()) / 2.0;
    }

    private static String describeRule(RuleTest rule) {
        if (rule instanceof TagMatchTest tag) {
            net.minecraft.tags.TagKey<?> key = readField(tag, "tag", net.minecraft.tags.TagKey.class);
            return key != null ? "#" + key.location() : "";
        }
        if (rule instanceof BlockMatchTest block) {
            Block b = readField(block, "block", Block.class);
            return b != null ? BuiltInRegistries.BLOCK.getKey(b).toString() : "";
        }
        return "";
    }

    @Nullable
    private static <T> T readField(Object target, String name, Class<T> type) {
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            Object v = f.get(target);
            return type.isInstance(v) ? type.cast(v) : null;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }
}
