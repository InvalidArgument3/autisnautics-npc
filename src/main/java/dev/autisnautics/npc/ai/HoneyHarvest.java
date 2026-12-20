package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Protection;
import java.util.Iterator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BeehiveBlock;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** One bottle per visit, using vanilla smoke and hive interaction checks. */
final class HoneyHarvest {
    enum Result { WAIT, FILLED, FAILED }
    private final Iterator<BlockPos> scan;
    private BlockPos hive;

    HoneyHarvest(BlockPos center,int radius) {
        int r=Math.min(16,radius);
        scan=BlockPos.betweenClosed(center.offset(-r,-4,-r),center.offset(r,6,r)).iterator();
    }

    private static boolean ready(BotPlayer bot,BlockPos p) {
        var level=bot.serverLevel();
        if(!level.isLoaded(p) || !level.getWorldBorder().isWithinBounds(p)) return false;
        BlockState state=level.getBlockState(p);
        return state.getBlock() instanceof BeehiveBlock && state.getOptionalValue(BeehiveBlock.HONEY_LEVEL).orElse(0)==5
            && CampfireBlock.isSmokeyPos(level,p) && level.mayInteract(bot,p) && !Protection.protectedTerrain(bot,p) && Protection.canUse(bot,p);
    }

    Result tick(BotPlayer bot,Navigator nav) {
        for(int i=0;i<512 && scan.hasNext();i++) {
            var p=scan.next();
            if(ready(bot,p) && (hive==null || p.distSqr(bot.blockPosition())<hive.distSqr(bot.blockPosition()))) hive=p.immutable();
        }
        if(scan.hasNext()) return Result.WAIT;
        if(hive==null || !ready(bot,hive)) return Result.FAILED;
        if(!bot.canInteractWithBlock(hive,0)) {
            if(nav.shortcut(hive)) return Result.WAIT;
            var state=nav.moveTo(Target.near(Vec3.atCenterOf(hive),3.5),hive.asLong());
            if(state==Navigator.State.FAILED || state==Navigator.State.ARRIVED) return Result.FAILED;
            nav.tick();
            return Result.WAIT;
        }
        nav.stop();
        var hit=bot.level().clip(new ClipContext(bot.getEyePosition(),Vec3.atCenterOf(hive),
            ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,bot));
        if(!hit.getBlockPos().equals(hive)) return Result.FAILED;
        var inv=bot.getInventory();
        if(inv.countItem(Items.GLASS_BOTTLE)==0) Packs.fetch(bot,s->s.is(Items.GLASS_BOTTLE) && RecipeSupplies.plain(s),1);
        for(int i=0;i<inv.items.size();i++) {
            var s=inv.getItem(i);
            if(!s.is(Items.GLASS_BOTTLE) || !RecipeSupplies.plain(s)) continue;
            if(s.getCount()>1 && inv.getFreeSlot()<0) return Result.FAILED;
            InventoryHelper.select(bot,i);
            int before=inv.countItem(Items.HONEY_BOTTLE);
            bot.setShiftKeyDown(false);
            if(ready(bot,hive)) Clicks.use(bot,hive,hit.getDirection());
            return inv.countItem(Items.HONEY_BOTTLE)>before ? Result.FILLED : Result.FAILED;
        }
        return Result.FAILED;
    }
}
