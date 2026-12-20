package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import java.util.*;

/** A dedicated Create grid with one output barrel. */
final class MechanicalGrid {
    private static boolean accessible(BotPlayer bot,BlockPos p) {
        var level=bot.serverLevel();
        return level.isLoaded(p) && level.getWorldBorder().isWithinBounds(p) && level.mayInteract(bot,p)
            && Protection.canUse(bot,p) && bot.canInteractWithBlock(p,0);
    }

    static IItemHandler output(BotPlayer bot,BlockEntity barrel) {
        if (!(barrel instanceof BarrelBlockEntity box)) return null;
        var p=box.getBlockPos();
        if (!accessible(bot,p) || bot.level().getBlockEntity(p)!=box || !box.canOpen(bot)) return null;
        return bot.level().getCapability(Capabilities.ItemHandler.BLOCK,p,Direction.UP);
    }

    record Layout(Set<BlockPos> positions,BlockPos corner,Direction right,BlockPos approach) {}

    static Layout layout(BotPlayer bot,BlockPos origin) {
        var level=bot.serverLevel();
        var block=level.getBlockState(origin).getBlock();
        if (!BuiltInRegistries.BLOCK.getKey(block).toString().equals(Station.GRID.item)) return null;
        var face=level.getBlockState(origin).getValue(BlockStateProperties.HORIZONTAL_FACING);
        var right=face.getCounterClockWise();
        var positions=new LinkedHashSet<BlockPos>();
        var todo=new ArrayDeque<BlockPos>();
        todo.add(origin);
        int left=0,rightmost=0,top=0,bottom=0;
        while (!todo.isEmpty()) {
            var p=todo.remove();
            if (!positions.add(p)) continue;
            if (positions.size()>25) return null;
            int offset=(p.getX()-origin.getX())*right.getStepX()+(p.getZ()-origin.getZ())*right.getStepZ();
            left=Math.min(left,offset);
            rightmost=Math.max(rightmost,offset);
            top=Math.max(top,p.getY()-origin.getY());
            bottom=Math.min(bottom,p.getY()-origin.getY());
            for (var d:List.of(right,right.getOpposite(),Direction.UP,Direction.DOWN)) {
                var q=p.relative(d);
                if (!level.isLoaded(q)) return null;
                var state=level.getBlockState(q);
                if (state.is(block) && state.getValue(BlockStateProperties.HORIZONTAL_FACING)==face) todo.add(q);
            }
        }
        var feet=origin.relative(right,Math.floorDiv(left+rightmost,2)).above(bottom).relative(face,2);
        for (int n=0;n<=3;n++) {
            var p=feet.below(n);
            if (level.isEmptyBlock(p) && level.isEmptyBlock(p.above()) &&
                    level.getBlockState(p.below()).isFaceSturdy(level,p.below(),Direction.UP)) {
                feet=p;
                break;
            }
        }
        return new Layout(positions,origin.relative(right,left).above(top),right,feet);
    }

    static CreateProcessing start(BotPlayer bot,BlockPos origin,ShapedRecipe recipe,List<Item> selected) {
        var level=bot.serverLevel();
        var layout=layout(bot,origin);
        if (layout==null || layout.positions.size()<selected.size()) return null;
        var face=level.getBlockState(origin).getValue(BlockStateProperties.HORIZONTAL_FACING);
        var right=layout.right;
        int firstColumn=Integer.MAX_VALUE, firstRow=Integer.MAX_VALUE;
        var cells=new HashMap<BlockPos,IItemHandler>();
        var arrows=new HashMap<BlockPos,BlockPos>();
        try {
            for (var p:layout.positions) {
                if (!accessible(bot,p) || !level.isEmptyBlock(p.relative(face))) return null;
                var be=level.getBlockEntity(p);
                if (be==null || (float)be.getClass().getMethod("getSpeed").invoke(be)==0) return null;
                var slot=(IItemHandler)be.getClass().getMethod("getInventory").invoke(be);
                if (slot.getSlots()!=1 || !slot.getStackInSlot(0).isEmpty()) return null;
                // Covered cells still relay ingredients along their arrows.
                if (!(boolean)be.getClass().getMethod("craftingItemOrCoverPresent").invoke(be)) {
                    cells.put(p,slot);
                    var offset=p.subtract(layout.corner);
                    firstColumn=Math.min(firstColumn,offset.getX()*right.getStepX()+offset.getZ()*right.getStepZ());
                    firstRow=Math.min(firstRow,-offset.getY());
                }
                arrows.put(p,p.relative((Direction)be.getClass().getMethod("getTargetDirection").invoke(be)));
            }
        } catch (ReflectiveOperationException | LinkageError e) { return null; }
        if (cells.isEmpty() || cells.size()!=selected.size()) return null;
        var corner=layout.corner.relative(right,firstColumn).below(firstRow);
        BlockPos exit=null;
        for (var p:arrows.keySet()) {
            var end=p;
            for (int n=0;arrows.containsKey(end);n++) {
                if (n>=arrows.size()) return null;
                end=arrows.get(end);
            }
            if (exit!=null && !exit.equals(end)) return null;
            exit=end;
        }
        if (exit==null || !accessible(bot,exit)) return null;
        var barrel=level.getBlockEntity(exit);
        var handler=output(bot,barrel);
        var result=recipe.getResultItem(level.registryAccess()).copy();
        if (handler==null || !handler.insertItem(0,result.copy(),true).isEmpty()) return null;
        for (int i=0;i<handler.getSlots();i++) if (!handler.getStackInSlot(i).isEmpty()) return null;
        var inv=bot.getInventory();
        var reserved=new int[inv.items.size()];
        var sources=new ArrayList<Integer>();
        var targets=new ArrayList<IItemHandler>();
        for (int i=0;i<recipe.getIngredients().size();i++) {
            if (recipe.getIngredients().get(i).isEmpty()) continue;
            var target=cells.get(corner.relative(right,i%recipe.getWidth()).below(i/recipe.getWidth()));
            if (target==null || sources.size()>=selected.size()) return null;
            var item=selected.get(sources.size());
            int s=0;
            while (s<reserved.length && (!inv.getItem(s).is(item) || !RecipeSupplies.plain(inv.getItem(s))
                    || reserved[s]>=inv.getItem(s).getCount())) s++;
            if (s==reserved.length || inv.getItem(s).hasCraftingRemainingItem()
                    || !target.insertItem(0,new ItemStack(item),true).isEmpty()) return null;
            reserved[s]++;
            sources.add(s);
            targets.add(target);
        }
        if (sources.size()!=cells.size()) return null;
        for (int i=0;i<sources.size();i++) {
            int s=sources.get(i);
            if (!targets.get(i).insertItem(0,inv.getItem(s).copyWithCount(1),false).isEmpty())
                return new CreateProcessing(origin,Station.GRID,level.getBlockEntity(origin),result,List.of(result),0,barrel);
            inv.removeItem(s,1);
        }
        return new CreateProcessing(origin,Station.GRID,level.getBlockEntity(origin),result,List.of(result),level.getGameTime()+1600,barrel);
    }
}
