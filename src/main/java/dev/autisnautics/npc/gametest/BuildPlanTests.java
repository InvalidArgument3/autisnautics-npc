package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.build.BuildPlan;
import dev.autisnautics.npc.build.Template;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Map;

/** Template to build list, with positions and facings worked out by hand (see docs/handoff.md B3). No world needed. */
@PrefixGameTestTemplate(false)
public final class BuildPlanTests {

    private static Template template(int sx, int sy, int sz, int ox, int oy, int oz, int[]... cellsByLayer) {
        short[] cells = new short[sx * sy * sz];
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++)
                    cells[y * sx * sz + z * sx + x] = (short) cellsByLayer[y][z * sx + x];
        return new Template("test", sx, sy, sz, ox, oy, oz, cells, Map.of());
    }

    // 2 wide (x), 3 tall (y), 2 deep (z), offset (1,1,1). Rules: 1 stone, 2 door, 3 torch, 4 stairs.
    private static Template mainTemplate() {
        return template(2, 3, 2, 1, 1, 1,
            new int[] {1, 0, 0, 1},          // y0: stone at (0,0,0) and (1,0,1)
            new int[] {0, 2, 3, 0},          // y1: door lower (1,1,0), torch (0,1,1)
            new int[] {0, 5, 4, 0});         // y2: door upper (1,2,0), stairs (0,2,1)
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, BlockState> rules() {
        var half = (net.minecraft.world.level.block.state.properties.Property<DoubleBlockHalf>)
            Blocks.DARK_OAK_DOOR.getStateDefinition().getProperty("half");
        BlockState doorLower = Blocks.DARK_OAK_DOOR.defaultBlockState()
            .setValue(half, DoubleBlockHalf.LOWER)
            .setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH);
        BlockState doorUpper = doorLower.setValue(half, DoubleBlockHalf.UPPER);
        return Map.of(
            1, Blocks.STONE.defaultBlockState(),
            2, doorLower,
            3, Blocks.TORCH.defaultBlockState(),
            4, Blocks.OAK_STAIRS.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH),
            5, doorUpper);
    }

    private static final BlockPos CLICKED = new BlockPos(100, 64, 100);

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_buildplan")
    public static void placesCellsInAllDirections(GameTestHelper h) {
        BuildPlan north = BuildPlan.of(mainTemplate(), rules(), CLICKED, Direction.NORTH);
        // pass 1 (stones, then stairs by layer), then pass 2 (door, torch); the door's upper half is left out
        h.assertTrue(north.size() == 5, "cell count: " + north.size());
        expect(h, north.get(0), 99, 63, 99, Blocks.STONE);
        expect(h, north.get(1), 100, 63, 100, Blocks.STONE);
        expect(h, north.get(2), 99, 65, 100, Blocks.OAK_STAIRS);
        expect(h, north.get(3), 100, 64, 99, Blocks.DARK_OAK_DOOR);
        expect(h, north.get(4), 99, 64, 100, Blocks.TORCH);
        h.assertTrue(north.get(2).state().getValue(HorizontalDirectionalBlock.FACING) == Direction.SOUTH,
            "stairs facing north: " + north.get(2).state());

        // the stairs cell (0,2,1) in the other three facings, worked out by hand
        checkStairs(h, Direction.EAST, 100, 65, 99, Direction.WEST);
        checkStairs(h, Direction.SOUTH, 101, 65, 100, Direction.NORTH);
        checkStairs(h, Direction.WEST, 100, 65, 101, Direction.EAST);

        h.assertTrue(north.materials().get(Items.STONE) == 2, "stone x2: " + north.materials());
        h.assertTrue(north.materials().get(Items.OAK_STAIRS) == 1, "stairs x1");
        h.assertTrue(north.materials().get(Items.DARK_OAK_DOOR) == 1, "door x1");
        h.assertTrue(north.materials().get(Items.TORCH) == 1, "torch x1");
        h.assertTrue(north.withoutItem().isEmpty(), "nothing without an item here");
        h.succeed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_buildplan_mats")
    public static void countsDoubleSlabsAndReportsItemless(GameTestHelper h) {
        Template t = template(2, 1, 2, 0, 0, 0,
            new int[] {1, 2, 3, 4}); // double slab, fire, sunflower upper, bed head
        Map<Integer, BlockState> rules = Map.of(
            1, Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.DOUBLE),
            2, Blocks.FIRE.defaultBlockState(),
            3, Blocks.SUNFLOWER.defaultBlockState().setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER),
            4, Blocks.RED_BED.defaultBlockState().setValue(BlockStateProperties.BED_PART, BedPart.HEAD));
        BuildPlan plan = BuildPlan.of(t, rules, CLICKED, Direction.NORTH);
        h.assertTrue(plan.size() == 2, "only slab and fire remain: " + plan.size());
        h.assertTrue(plan.materials().size() == 1 && plan.materials().get(Items.OAK_SLAB) == 2,
            "double slab counts 2: " + plan.materials());
        h.assertTrue(plan.withoutItem().size() == 1 && plan.withoutItem().get(0).getBlock() == Blocks.FIRE,
            "fire reported without item: " + plan.withoutItem());
        h.succeed();
    }

    private static void expect(GameTestHelper h, BuildPlan.Cell cell, int x, int y, int z, net.minecraft.world.level.block.Block block) {
        h.assertTrue(cell.pos().equals(new BlockPos(x, y, z)) && cell.state().getBlock() == block,
            "expected " + block + " at " + x + "," + y + "," + z + " got " + cell.state().getBlock() + " at " + cell.pos());
    }

    private static void checkStairs(GameTestHelper h, Direction facing, int x, int y, int z, Direction expectedFacing) {
        BuildPlan plan = BuildPlan.of(mainTemplate(), rules(), CLICKED, facing);
        BuildPlan.Cell stairs = plan.stream().filter(c -> c.state().getBlock() == Blocks.OAK_STAIRS).findFirst().orElseThrow();
        h.assertTrue(stairs.pos().equals(new BlockPos(x, y, z))
                && stairs.state().getValue(HorizontalDirectionalBlock.FACING) == expectedFacing,
            facing + " stairs at " + stairs.pos() + " facing " + stairs.state().getValue(HorizontalDirectionalBlock.FACING));
    }
}
