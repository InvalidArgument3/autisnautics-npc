package dev.autisnautics.npc.build;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class BuildPlan extends ArrayList<BuildPlan.Cell> {
   private static final AABB FULL_CUBE = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);
   private final List<BlockState> withoutItem = new ArrayList<>();

   private BuildPlan() {
   }

   public static BuildPlan of(Template template, Map<Integer, BlockState> byRule, BlockPos clicked, Direction facing) {
      BuildPlan plan = new BuildPlan();

      Rotation rotation = switch (facing) {
         case NORTH -> Rotation.NONE;
         case EAST -> Rotation.CLOCKWISE_90;
         case SOUTH -> Rotation.CLOCKWISE_180;
         case WEST -> Rotation.COUNTERCLOCKWISE_90;
         case UP, DOWN -> Rotation.NONE;
         default -> throw new MatchException(null, null);
      };
      BlockPos base = clicked.relative(facing.getCounterClockWise(), template.ox()).relative(facing, template.oz()).above(-template.oy());

      record Pending(int x, int y, int z, BlockState state) {
      }

      List<Pending> pending = new ArrayList<>();

      for (int y = 0; y < template.sy(); y++) {
         for (int z = 0; z < template.sz(); z++) {
            for (int x = 0; x < template.sx(); x++) {
               short rule = template.cells()[template.index(x, y, z)];
               if (rule != 0) {
                  BlockState state = byRule.get(Integer.valueOf(rule));
                  if (state != null && !state.isAir() && !isUpperHalf(state) && !isBedHead(state)) {
                     pending.add(new Pending(x, y, z, state.rotate(rotation)));
                  }
               }
            }
         }
      }

      pending.sort(
         Comparator.<Pending>comparingInt(px -> holdsItself(px.state()) ? 0 : 1)
            .thenComparingInt(Pending::y)
            .thenComparingInt(Pending::z)
            .thenComparingInt(px -> px.z() % 2 == 0 ? px.x() : -px.x())
      );

      for (Pending p : pending) {
         BlockPos pos = base.relative(facing.getClockWise(), p.x()).relative(facing, -p.z()).above(p.y());
         BuildPlan.Cell cell = new BuildPlan.Cell(pos, p.state());
         plan.add(cell);
         if (p.state().getBlock().asItem() == Items.AIR) {
            plan.withoutItem.add(p.state());
         }
      }

      return plan;
   }

   public static BuildPlan targets(Map<BlockPos,BlockState> targets) {
      BuildPlan result=new BuildPlan();
      targets.forEach((p,state)->result.add(new Cell(p,state)));
      result.sort(Comparator.comparingInt((Cell c)->holdsItself(c.state())?0:1)
         .thenComparingInt(c->c.pos().getY()));
      return result;
   }

   public Map<Item, Integer> materials() {
      Map<Item, Integer> out = new LinkedHashMap<>();

      for (BuildPlan.Cell cell : this) {
         Item item = cell.state().getBlock().asItem();
         if (item != Items.AIR) {
            int n = cell.state().hasProperty(BlockStateProperties.SLAB_TYPE) && cell.state().getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE
               ? 2
               : 1;
            out.merge(item, n, Integer::sum);
         }
      }

      return out;
   }

   public List<BlockState> withoutItem() {
      return List.copyOf(this.withoutItem);
   }

   private static boolean holdsItself(BlockState state) {
      Block block = state.getBlock();
      if (!(block instanceof StairBlock) && !(block instanceof SlabBlock) && !(block instanceof FenceBlock) && !(block instanceof FenceGateBlock)) {
         try {
            VoxelShape shape = state.getCollisionShape(null, BlockPos.ZERO, CollisionContext.empty());
            return !shape.isEmpty() && shape.bounds().equals(FULL_CUBE);
         } catch (RuntimeException var3) {
            return false;
         }
      } else {
         return true;
      }
   }

   static boolean isUpperHalf(BlockState state) {
      for (String name : new String[]{"half", "double_half"}) {
         Property<?> property = state.getBlock().getStateDefinition().getProperty(name);
         if (property != null && state.getValue(property) == DoubleBlockHalf.UPPER) {
            return true;
         }
      }

      return false;
   }

   static boolean isBedHead(BlockState state) {
      return state.hasProperty(BlockStateProperties.BED_PART) && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
   }

   public static record Cell(BlockPos pos, BlockState state) {
      public boolean doubleSlab() {
         return state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE)==SlabType.DOUBLE;
      }
   }
}
