package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.llm.TrialScene;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class TrialFixtures {
    private static Block create(String name) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse("create:"+name)).orElseThrow();
    }

    private static void motor(GameTestHelper h,BlockPos pos,Direction face,int rpm) throws Exception {
        h.setBlock(pos,create("creative_motor").defaultBlockState().setValue(BlockStateProperties.FACING,face));
        var motor=h.getBlockEntity(pos);
        var speed=motor.getClass().getField("generatedSpeed").get(motor);
        speed.getClass().getMethod("setValue",int.class).invoke(speed,rpm);
    }

    static void install(GameTestHelper h,TrialScene scene,boolean second) throws Exception {
        h.setBlock(10,1,4,Blocks.CRAFTING_TABLE);
        h.setBlock(10,1,5,Blocks.BARREL);
        h.setBlock(10,1,6,Blocks.FURNACE);
        if(scene==TrialScene.QUARRY) {
            for(int z=1;z<=8;z++) {
                for(int x=1;x<=5;x++) h.setBlock(x,1,z,Blocks.STONE);
                for(int x=1;x<=3;x++) h.setBlock(x,2,z,Blocks.STONE);
                if(z!=(second?6:2)) h.setBlock(5,2,z,Blocks.STONE);
            }
            h.setBlock(3,3,4,Blocks.OAK_LOG);
            h.setBlock(3,4,4,Blocks.OAK_LOG);
            h.setBlock(4,2,5,Blocks.IRON_ORE);
        } else if(scene==TrialScene.WORKSHOP) {
            int rpm=second?96:64;
            h.setBlock(5,1,4,create("depot"));
            h.setBlock(5,3,4,create("mechanical_press").defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH));
            motor(h,new BlockPos(5,3,5),Direction.NORTH,rpm);
            var basin=new BlockPos(11,2,7);
            h.setBlock(basin,create("basin"));
            h.setBlock(basin.above(2),create("mechanical_mixer"));
            h.setBlock(basin.above(2).east(),create("cogwheel").defaultBlockState()
                .setValue(BlockStateProperties.AXIS,Direction.Axis.Y));
            motor(h,basin.above().east(),Direction.UP,rpm);
            h.setBlock(basin.below(),create("blaze_burner").getStateDefinition().getPossibleStates().stream()
                .filter(s->s.toString().contains("=kindled")).findFirst().orElseThrow());
            var heater=h.getBlockEntity(basin.below());
            heater.getClass().getField("isCreative").setBoolean(heater,true);
        }
    }
}
