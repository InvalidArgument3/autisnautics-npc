package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.ai.OreDistribution.HeightShape;
import dev.autisnautics.npc.ai.OreDistribution.OreBand;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class OreDistributionTest {
    private static OreBand band(int minY, int maxY, HeightShape shape, double veinsPerChunk, String biome, String feature) {
        int peak = OreDistribution.computePeakY(minY, maxY, shape, 0);
        return new OreBand(minY, maxY, peak, shape, veinsPerChunk, Set.of("test:ore"), Set.of("#minecraft:stone_ore_replaceables"), Set.of(biome), feature);
    }

    @Test
    void ranksBandsPreferringHighYieldOverLowYield() {
        OreBand mid = band(205, 349, HeightShape.TRAPEZOID, 6.5, "minecraft:plains", "test:ore_mid");
        OreBand low = band(0, 52, HeightShape.UNIFORM, 0.5, "minecraft:plains", "test:ore_low");
        OreBand high = band(485, 620, HeightShape.TRAPEZOID, 40.5, "minecraft:plains", "test:ore_high");

        OreBand chosen = OreDistribution.pickBestBand(List.of(mid, low, high), 64, "minecraft:plains");
        assertNotNull(chosen);
        assertEquals("test:ore_high", chosen.featureId());
        assertEquals(OreDistribution.computePeakY(485, 620, HeightShape.TRAPEZOID, 0), chosen.peakY());

        OptionalInt bestY = OreDistribution.bestY(List.of(mid, low, high), 64, "minecraft:plains");
        assertTrue(bestY.isPresent());
        assertEquals(552, bestY.getAsInt());
    }

    @Test
    void travelCostBreaksTiesBetweenSimilarBands() {
        OreBand near = band(40, 80, HeightShape.UNIFORM, 5.0, "minecraft:plains", "test:near");
        OreBand far = band(300, 340, HeightShape.UNIFORM, 5.0, "minecraft:plains", "test:far");

        OreBand chosen = OreDistribution.pickBestBand(List.of(far, near), 64, "minecraft:plains");
        assertNotNull(chosen);
        assertEquals("test:near", chosen.featureId());
    }

    @Test
    void emptyBandsFallsBackSafely() {
        assertNull(OreDistribution.pickBestBand(List.of(), 64, "minecraft:plains"));
        assertTrue(OreDistribution.bestY(List.of(), 64, "minecraft:plains").isEmpty());
    }

    @Test
    void biomeHintFiltersToMatchingBiomeWhenPresent() {
        OreBand plains = band(0, 64, HeightShape.UNIFORM, 2.0, "minecraft:plains", "test:plains");
        OreBand mountain = band(120, 256, HeightShape.TRAPEZOID, 12.0, "minecraft:windswept_hills", "test:mountain");

        OreBand chosenPlains = OreDistribution.pickBestBand(List.of(plains, mountain), 64, "minecraft:plains");
        assertNotNull(chosenPlains);
        assertEquals("test:plains", chosenPlains.featureId());

        OreBand chosenMountain = OreDistribution.pickBestBand(List.of(plains, mountain), 64, "minecraft:windswept_hills");
        assertNotNull(chosenMountain);
        assertEquals("test:mountain", chosenMountain.featureId());
    }

    @Test
    void uniformAndTriangleHeightRangeMath() {
        assertEquals(32, OreDistribution.computePeakY(0, 64, HeightShape.UNIFORM, 0));
        assertEquals(32, OreDistribution.computePeakY(0, 64, HeightShape.TRAPEZOID, 0));
        assertEquals(16, OreDistribution.computePeakY(0, 64, HeightShape.BIASED_TO_BOTTOM, 0));
        assertEquals(8, OreDistribution.computePeakY(0, 64, HeightShape.VERY_BIASED_TO_BOTTOM, 0));
        assertEquals(42, OreDistribution.computePeakY(42, 42, HeightShape.UNIFORM, 0));

        OreBand uniform = band(0, 99, HeightShape.UNIFORM, 10.0, "minecraft:plains", "test:u");
        OreBand triangle = band(0, 99, HeightShape.TRAPEZOID, 10.0, "minecraft:plains", "test:t");
        assertEquals(0.1, uniform.densityPerY(), 1e-9);
        assertEquals(0.2, triangle.densityPerY(), 1e-9);
        assertTrue(triangle.densityPerY() > uniform.densityPerY());
    }

    @Test
    void xrayDefaultsOffAndCommandIsOpOnly() throws Exception {
        String config = Files.readString(Path.of("src/main/java/dev/autisnautics/npc/config/NpcConfig.java"));
        assertTrue(config.contains(".define(\"mineUnseenOre\", false)"));
        String commands = Files.readString(Path.of("src/main/java/dev/autisnautics/npc/command/NpcCommands.java"));
        assertTrue(commands.contains("Commands.literal(\"xray\").requires(s -> s.hasPermission(2))"));
    }
}
