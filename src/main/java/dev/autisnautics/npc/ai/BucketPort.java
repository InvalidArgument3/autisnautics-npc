package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;

/** Exchange only whole buckets whose contents survive a bucket round trip. */
final class BucketPort {
    static boolean supports(ResourceLocation id) {
        return switch (id.toString()) {
            case "create:item_drain", "create:portable_fluid_interface", "create:fluid_tank", "cookingforblockheads:milk_jar", "cookingforblockheads:cow_jar",
                 "ae2:sky_stone_tank",
                 "create_connected:fluid_vessel",
                 "railways:fuel_tank",
                 "create_dragons_plus:fragile_fluid_tank",
                 "create_dragons_plus:levitite_fragile_fluid_tank",
                 "youkaisfeasts:copper_tank",
                 "stellaris:t1_tank",
                 "stellaris:t2_tank",
                 "stellaris:t3_tank",
                 "stellaris:t4_tank" -> true;
            default -> id.getNamespace().equals("functionalstorage") && id.getPath().matches("(framed_)?fluid_[124]");
        };
    }

    static IFluidHandler accessibleTank(BotPlayer bot,net.minecraft.core.BlockPos pos) {
        if (bot.level().getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.BaseContainerBlockEntity container
                && !container.canOpen(bot)) return null;
        if(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(bot.level().getBlockState(pos).getBlock()).toString().equals("create:item_drain"))
            return bot.level().getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,pos,net.minecraft.core.Direction.DOWN);
        return bot.level().getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,
            pos,StoragePort.side(bot,pos));
    }

    static int transfer(BotPlayer bot,IFluidHandler tank,Predicate<ItemStack> filter,boolean deposit) {
        if (tank == null) return 0;
        int moved = carried(bot,tank,filter,deposit);
        if (moved!=0) return moved;
        for (var packed : Packs.contents(bot)) {
            if (Packs.isPack(packed) || !packed.getComponentsPatch().isEmpty()) continue;
            var sample = packed.copyWithCount(1);
            if (deposit ? !filter.test(sample) || accepted(tank,sample).isEmpty()
                    : !sample.is(Items.BUCKET) || offered(tank,filter).isEmpty()) continue;
            if (Packs.retrieve(bot,sample,1)==1) return carried(bot,tank,filter,deposit);
        }
        return 0;
    }

    // Only a machine recipe can substitute a measured draw for a missing bucket.
    static int drawBatch(BotPlayer bot, Order order, Predicate<ItemStack> filter) {
        var level=bot.serverLevel();
        var pos=order.pos;
        if (order.resume==null || order.resume.type!=Order.Type.CRAFT || order.batchFluid<=0
                || order.batchFluid>FluidType.BUCKET_VOLUME || !bot.canInteractWithBlock(pos,0)
                || !level.mayInteract(bot,pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !supports(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()))) return 0;
        var tank=accessibleTank(bot,pos);
        if (tank==null) return 0;
        var inv=bot.getInventory();
        for (int t=0;t<tank.getTanks();t++) {
            var stock=tank.getFluidInTank(t);
            if (stock.isEmpty()) continue;
            var full=stock.copyWithAmount(FluidType.BUCKET_VOLUME);
            var bucket=FluidUtil.getFilledBucket(full);
            if (bucket.isEmpty() || !filter.test(bucket)
                    || !FluidStack.matches(full,FluidUtil.getFluidContained(bucket.copy()).orElse(FluidStack.EMPTY))) continue;
            for (int i=0;i<inv.items.size();i++) {
                var stack=inv.getItem(i);
                if (!CreateProcessing.jerrycan(stack)) continue;
                var can=FluidUtil.getFluidHandler(stack).orElse(null);
                if (can==null) continue;
                var held=can.drain(full,FluidAction.SIMULATE);
                int missing=order.batchFluid-held.getAmount();
                if (missing<=0) continue;
                var draw=stock.copyWithAmount(missing);
                if (!FluidStack.matches(draw,FluidUtil.tryFluidTransfer(can,tank,draw,false))) continue;
                var moved=FluidUtil.tryFluidTransfer(can,tank,draw,true);
                inv.setItem(i,can.getContainer());
                inv.setChanged();
                return moved.getAmount();
            }
        }
        return 0;
    }

    /** Only recipe jobs may spend materials on missing buckets. Check live tank stock first. */
    static Order missingBuckets(BotPlayer bot,Order get,Predicate<ItemStack> filter,int left) {
        var parent = get.resume;
        if (!get.supply || parent==null || parent.type!=Order.Type.CRAFT || get.toolAttempts>0
                || left<=0 || left>36) return null;
        for (Order ancestor=parent;ancestor!=null;ancestor=ancestor.resume)
            if ("minecraft:bucket".equals(ancestor.blocks)) return null;
        if (bot.getInventory().countItem(Items.BUCKET)>0 || Packs.contents(bot).stream().anyMatch(s -> s.is(Items.BUCKET))) return null;
        if (dev.autisnautics.npc.compat.MeTerminals.supports(bot.containerMenu)) {
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.parse(get.blocks)).getDefaultInstance();
            if (!filter.test(item) || !dev.autisnautics.npc.compat.MeTerminals.hasFluid(bot,item,left)) return null;
        } else {
            if (!supports(net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .getKey(bot.level().getBlockState(get.pos).getBlock()))) return null;
            var tank = accessibleTank(bot,get.pos);
            if (tank==null) return null;
            var fluid = offered(tank,filter);
            if (fluid.isEmpty()) return null;
            var needed = fluid.copyWithAmount(left*FluidType.BUCKET_VOLUME);
            if (!FluidStack.matches(needed,tank.drain(needed,FluidAction.SIMULATE))) return null;
        }
        get.toolAttempts++;
        var buckets = Order.craft("minecraft:bucket",left,parent.pos,parent.radius,get);
        buckets.scoutAway = true;
        return buckets;
    }

    private static FluidStack accepted(IFluidHandler tank,ItemStack stack) {
        var fluid = FluidUtil.getFluidContained(stack.copy()).orElse(FluidStack.EMPTY);
        if (fluid.getAmount()!=FluidType.BUCKET_VOLUME
                || !ItemStack.isSameItemSameComponents(stack,FluidUtil.getFilledBucket(fluid))
                || tank.fill(fluid,FluidAction.SIMULATE)!=fluid.getAmount()) return FluidStack.EMPTY;
        return fluid;
    }

    private static FluidStack offered(IFluidHandler tank,Predicate<ItemStack> filter) {
        for (int t=0;t<tank.getTanks();t++) {
            var stored = tank.getFluidInTank(t);
            if (stored.getAmount()<FluidType.BUCKET_VOLUME) continue;
            var amount = stored.copyWithAmount(FluidType.BUCKET_VOLUME);
            var filled = FluidUtil.getFilledBucket(amount);
            if (!filled.isEmpty() && filter.test(filled)
                    && FluidStack.matches(amount,FluidUtil.getFluidContained(filled.copy()).orElse(FluidStack.EMPTY))
                    && FluidStack.matches(amount,tank.drain(amount,FluidAction.SIMULATE))) return amount;
        }
        return FluidStack.EMPTY;
    }

    private static int carried(BotPlayer bot,IFluidHandler tank,Predicate<ItemStack> filter,boolean deposit) {
        var inv = bot.getInventory();
        for (int i=0;i<net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE;i++) {
            var stack = inv.getItem(i);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            if (deposit) {
                if (!filter.test(stack) || stack.getCount()!=1) continue;
                var fluid = accepted(tank,stack);
                if (fluid.isEmpty()) continue;
                if (tank.fill(fluid,FluidAction.EXECUTE)!=FluidType.BUCKET_VOLUME) return 0;
                inv.setItem(i,new ItemStack(Items.BUCKET));
            } else {
                if (!stack.is(Items.BUCKET)) continue;
                var amount = offered(tank,filter);
                if (amount.isEmpty()) return 0;
                var filled = FluidUtil.getFilledBucket(amount);
                if (stack.getCount()>1 && Packs.room(inv,filled)==0) continue;
                if (!FluidStack.matches(amount,tank.drain(amount,FluidAction.EXECUTE))) return 0;
                if (stack.getCount()==1) inv.setItem(i,filled);
                else {
                    stack.shrink(1);
                    inv.placeItemBackInInventory(filled);
                }
            }
            inv.setChanged();
            return 1;
        }
        return 0;
    }
}
