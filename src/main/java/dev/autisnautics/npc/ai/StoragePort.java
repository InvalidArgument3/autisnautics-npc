package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.NpcTags;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Ships;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/** Automation ports only. Never fall back to automation to get around a locked menu. */
final class StoragePort {
    static Direction side(BotPlayer bot, BlockPos pos) {
        return Direction.getNearest(Ships.toLocal(Ships.at(bot.level(), pos), bot.getEyePosition()).subtract(Vec3.atCenterOf(pos)));
    }

    static boolean turtle(net.minecraft.resources.ResourceLocation id) {
        return id.getNamespace().equals("computercraft")
            && (id.getPath().equals("turtle_normal") || id.getPath().equals("turtle_advanced"));
    }

    static boolean supports(BotPlayer bot, BlockPos pos) {
        var state = bot.level().getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        // Never expose a cable bus as a generic automation port. Other faces can host
        // terminals, import/export buses or unrelated configuration parts.
        if (id.toString().equals("ae2:cable_bus")) {
            var face = CableFace.find(bot.level(), pos, side(bot, pos));
            return face != null && face.buffer();
        }
        return turtle(id) || BucketPort.supports(id) || state.is(NpcTags.PORTS) || id.getNamespace().equals("functionalstorage")
            && (id.getPath().matches(".*_[124]") || id.getPath().equals("storage_controller"));
    }

    /** A configured drawer can use the ordinary capability from any side. */
    static Target drawerFront(BotPlayer bot, BlockPos pos) {
        var state = bot.level().getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (!id.getNamespace().equals("functionalstorage") || !id.getPath().contains("compacting")
                || !(state.getBlock().getStateDefinition().getProperty("subfacing") instanceof
                    net.minecraft.world.level.block.state.properties.DirectionProperty facing)) return null;
        Direction front = state.getValue(facing);
        Vec3 eye = Ships.toLocal(Ships.at(bot.level(), pos), bot.getEyePosition());
        if (eye.subtract(Vec3.atCenterOf(pos)).dot(Vec3.atLowerCornerOf(front.getNormal())) > 0.5) return null;
        if (configured(bot.level().getBlockEntity(pos))) return null;
        return Target.feet(Vec3.atBottomCenterOf(pos.relative(front)), 0.65);
    }

    // Compacting drawers need a front-face click to select the first material.
    // Use an exact amount, and never place a block against the drawer on a missed click.
    private static int primeDrawer(BotPlayer bot, BlockPos pos, ItemStack stack, int count) {
        var state = bot.level().getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        var orientation = state.getBlock().getStateDefinition().getProperty("subfacing");
        if (!id.getNamespace().equals("functionalstorage") || !id.getPath().contains("compacting")
                || !(orientation instanceof net.minecraft.world.level.block.state.properties.DirectionProperty facing)
                || bot.isShiftKeyDown() || bot.isCreative()) return 0;
        if (configured(bot.level().getBlockEntity(pos))) return 0;
        Direction front = state.getValue(facing);
        Vec3 eye = Ships.toLocal(Ships.at(bot.level(), pos), bot.getEyePosition());
        if (eye.subtract(Vec3.atCenterOf(pos)).dot(Vec3.atLowerCornerOf(front.getNormal())) <= 0.5) return 0;
        // Titanium uses the previous tick's look vector and the actual drawer slot geometry.
        net.minecraft.world.phys.BlockHitResult hit = null;
        try {
            var block = state.getBlock();
            var shapes = (java.util.Collection<?>)block.getClass().getMethod("getHitShapes", net.minecraft.world.level.block.state.BlockState.class)
                .invoke(block, state);
            var getHit = block.getClass().getMethod("getHit", net.minecraft.world.level.block.state.BlockState.class,
                net.minecraft.world.level.Level.class, net.minecraft.world.entity.player.Player.class);
            for (Object shape : shapes) {
                var box = ((net.minecraft.world.phys.shapes.VoxelShape)shape).bounds();
                Vec3 point = box.getCenter().add(Vec3.atLowerCornerOf(pos));
                Vec3 world = Ships.toWorld(bot.level(), point);
                Look.at(bot, world.x, world.y, world.z);
                bot.xRotO = bot.getXRot();
                bot.yHeadRotO = bot.getYHeadRot();
                if (!(bot.pick(5, 0, false) instanceof net.minecraft.world.phys.BlockHitResult ray)) continue;
                int slot = (int)getHit.invoke(block, state, bot.level(), bot);
                if (slot >= 0 && ray.getBlockPos().equals(pos) && ray.getDirection() == front) {
                    hit = ray;
                    break;
                }
            }
        } catch (ReflectiveOperationException ignored) {
            if (NpcDebug.ON) NpcDebug.log("drawer lookup failed {}", ignored.toString());
            return 0;
        }
        if (hit == null) return 0;
        var inv = bot.getInventory();
        InventoryHelper.select(bot, inv.items.indexOf(stack));
        ItemStack reserve = stack.split(stack.getCount() - count);
        try {
            bot.gameMode.useItemOn(bot, bot.serverLevel(), stack, net.minecraft.world.InteractionHand.MAIN_HAND,
                hit);
            Clicks.close(bot);
            // Functional Storage replaces the held stack with its remainder.
            ItemStack remaining = bot.getMainHandItem();
            return remaining.isEmpty() ? count : Math.max(0, count - remaining.getCount());
        } finally {
            if (!reserve.isEmpty()) {
                inv.add(reserve);
                if (!reserve.isEmpty()) bot.drop(reserve, false);
            }
            inv.setChanged();
        }
    }

    static int transfer(BotPlayer bot, BlockPos pos, Predicate<ItemStack> filter, boolean deposit, int limit) {
        var level = bot.serverLevel();
        if (limit <= 0 || !bot.canInteractWithBlock(pos, 0) || !level.mayInteract(bot, pos)
                || !level.getWorldBorder().isWithinBounds(pos) || !supports(bot, pos)) return 0;
        if(turtle(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()))
                && (!(level.getBlockEntity(pos) instanceof net.minecraft.world.Container cargo) || !cargo.stillValid(bot)
                    || !dev.autisnautics.npc.compat.Protection.canUse(bot,pos))) return 0;
        Direction side = side(bot, pos);
        if (BucketPort.supports(BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock())))
            return BucketPort.transfer(bot,BucketPort.accessibleTank(bot,pos),filter,deposit);
        var port = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, side);
        if (port == null) return 0;
        var inv = bot.getInventory();
        if (deposit) {
            // A category can span several materials, but a configured drawer may accept only one.
            int moved = insert(bot, pos, filter, limit, port);
            if (moved > 0) return moved;
            for (ItemStack packed : Packs.contents(bot)) {
                if (packed.isEmpty() || !filter.test(packed)) continue;
                int count = Math.min(limit, Math.min(packed.getCount(), packed.getMaxStackSize()));
                int accepted = count - ItemHandlerHelper.insertItemStacked(port, packed.copyWithCount(count), true).getCount();
                // An empty compacting drawer can only be initialized by a front-face click.
                if (accepted <= 0) {
                    var id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
                    if (!id.getNamespace().equals("functionalstorage") || !id.getPath().contains("compacting")
                            || configured(level.getBlockEntity(pos))) continue;
                    accepted = count;
                }
                ItemStack sample = packed.copyWithCount(1);
                Predicate<ItemStack> same = s -> ItemStack.isSameItemSameComponents(s, sample);
                int fetched = Packs.retrieve(bot, sample, accepted);
                if (fetched > 0) return insert(bot, pos, same, fetched, port);
            }
            return 0;
        } else {
            for (int i = 0; i < port.getSlots(); i++) {
                ItemStack offered = port.extractItem(i, Math.min(limit, 64), true);
                if (offered.isEmpty() || !filter.test(offered)) continue;
                int room = Packs.room(inv, offered);
                if (room <= 0) {
                    if (!Packs.freeOneSlot(bot)) continue;
                    room = Packs.room(inv, offered);
                    if (room <= 0) continue;
                }
                ItemStack taken = port.extractItem(i, Math.min(room, offered.getCount()), false);
                int n = taken.getCount();
                inv.add(taken);
                if (!taken.isEmpty()) bot.drop(taken, false);
                if (n > 0) return n;
            }
        }
        return 0;
    }

    private static boolean configured(net.minecraft.world.level.block.entity.BlockEntity drawer) {
        if (drawer == null) return true;
        try {
            var handler = drawer.getClass().getMethod("getHandler").invoke(drawer);
            return (boolean)handler.getClass().getMethod("isSetup").invoke(handler);
        } catch (ReflectiveOperationException ignored) { return true; }
    }

    private static int insert(BotPlayer bot, BlockPos pos, Predicate<ItemStack> filter, int limit,
                              net.neoforged.neoforge.items.IItemHandler port) {
        var inv = bot.getInventory();
        for (ItemStack s : inv.items) {
            if (s.isEmpty() || !filter.test(s)) continue;
            int count = Math.min(limit, s.getCount());
            ItemStack rest = ItemHandlerHelper.insertItemStacked(port, s.copyWithCount(count), false);
            int n = count - rest.getCount();
            if (n > 0) {
                s.shrink(n);
                inv.setChanged();
                return n;
            }
            int primed = primeDrawer(bot, pos, s, count);
            if (primed > 0) return primed;
        }
        return 0;
    }
}
