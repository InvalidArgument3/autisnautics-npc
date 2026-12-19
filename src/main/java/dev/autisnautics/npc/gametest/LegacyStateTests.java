package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.build.LegacyStates;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Old (1.12) AW2 block names through the game's data fixer. Needs registries, hence a gametest. */
@PrefixGameTestTemplate(false)
public final class LegacyStateTests {

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_legacy")
    public static void convertsOldBlockNames(GameTestHelper h) {
        BlockState stone = LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:stone\",properties:{variant:\"stone\"}}}");
        h.assertTrue(Blocks.STONE.defaultBlockState().equals(stone), "stone with variant: " + stone);

        BlockState slab = LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:double_wooden_slab\",properties:{variant:\"oak\"}}}");
        h.assertTrue(slab != null && slab.getBlock() == Blocks.OAK_SLAB
            && slab.getValue(SlabBlock.TYPE) == SlabType.DOUBLE, "double wooden slab: " + slab);

        BlockState clay = LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:stained_hardened_clay\",properties:{color:\"silver\"}}}");
        h.assertTrue(Blocks.LIGHT_GRAY_TERRACOTTA.defaultBlockState().equals(clay), "silver clay: " + clay);

        BlockState stairs = LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:oak_stairs\",properties:{facing:\"north\"}}}");
        h.assertTrue(stairs != null && stairs.getBlock() == Blocks.OAK_STAIRS
            && stairs.getValue(HorizontalDirectionalBlock.FACING) == Direction.NORTH, "stairs: " + stairs);

        BlockState leaves = LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:leaves\",properties:{variant:\"oak\",check_decay:\"false\",decayable:\"true\"}}}");
        h.assertTrue(leaves != null && leaves.getBlock() == Blocks.OAK_LEAVES
            && leaves.getValue(BlockStateProperties.PERSISTENT), "oak leaves persistent: " + leaves);

        // bedColor 4 is yellow in the 1.12 palette; the data fixer alone would leave it red
        BlockState bed = LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:bed\",properties:{part:\"head\",facing:\"north\",occupied:\"false\"}},bedColor:4}");
        h.assertTrue(bed != null && bed.getBlock() == Blocks.YELLOW_BED
            && bed.getValue(BedBlock.PART) == BedPart.HEAD, "bed: " + bed);

        h.assertTrue(LegacyStates.convert(
            "JSON:{blockState:{blockName:\"minecraft:skull\",properties:{nodrop:\"false\",facing:\"up\"}}}") == null, "skull must be null");
        h.assertTrue(LegacyStates.convert(
            "JSON:{blockState:{blockName:\"ancientwarfarestructure:advanced_spawner\",properties:{transparent:\"true\"}}}") == null, "ancientwarfare block must be null");
        h.assertTrue(LegacyStates.convert(
            "JSON:{blockState:{blockName:\"notamod:missing_block\"}}") == null, "uninstalled mod block must be null");
        h.assertTrue(LegacyStates.convert("fluid",
            "JSON:{blockState:{blockName:\"minecraft:water\",properties:{level:\"0\"}}}") == null, "fluid plugin must be null");
        h.assertTrue(LegacyStates.convert("entity",
            "JSON:{blockState:{blockName:\"minecraft:stone\"}}") == null, "entity plugin must be null");
        h.assertTrue(LegacyStates.convert("not json") == null, "garbage must be null");
        h.assertTrue(LegacyStates.convert((String) null) == null, "null data must be null");

        BlockState door = LegacyStates.convert("doors",
            "JSON:{blockState:{blockName:\"minecraft:dark_oak_door\",properties:{hinge:\"left\",half:\"lower\",powered:\"false\",facing:\"south\",open:\"false\"}}}");
        h.assertTrue(door != null && door.getBlock() == Blocks.DARK_OAK_DOOR
            && door.getValue(HorizontalDirectionalBlock.FACING) == Direction.SOUTH, "door: " + door);

        h.succeed();
    }
}
