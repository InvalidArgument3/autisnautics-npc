package dev.autisnautics.npc.item;

import dev.autisnautics.npc.ai.Formation;
import dev.autisnautics.npc.ai.Formations;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.sort.SortContainers;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Command Staff, after Warhost's / Ancient Warfare 2's command baton: right-click your bots to select them,
 * sneak + right-click to change the order, right-click a block or creature to give the order to the
 * selection (or to all your bots nearby if none are selected).
 */
public class CommandStaffItem extends Item {
    public enum Mode { FOLLOW, STAY, MOVE, GUARD, SIT, ATTACK, GATHER, CRAFT, DEPOSIT, WITHDRAW, CLEAR_SELECTION, FORMATION, GROUP, SELECT, SUPPLY, PROTECT, SORT }

    private static final double RANGE = 64;
    private static final int GUARD_RADIUS = 8;

    public CommandStaffItem(Properties props) {
        super(props.stacksTo(1));
    }

    // ------------------------------------------------------------------ stack data

    public static Mode mode(ItemStack stack) {
        String m = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("mode");
        try {
            return m.isEmpty() ? Mode.FOLLOW : Mode.valueOf(m);
        } catch (IllegalArgumentException e) {
            return Mode.FOLLOW;
        }
    }

    private static Formation shape(ItemStack stack) {
        String name = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("shape");
        try {
            return name.isEmpty() ? Formation.BLOCK : Formation.valueOf(name);
        } catch (IllegalArgumentException e) {
            return Formation.BLOCK;
        }
    }

    private static int group(ItemStack stack) {
        int group = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getInt("group");
        return group >= 1 && group <= 9 ? group : 1;
    }

    private static void selectGroup(ServerPlayer sp, ItemStack stack, int group) {
        Set<UUID> members = new HashSet<>();
        for (BotRecord r : BotManager.get().botsOf(sp.getUUID())) {
            if (r.group == group) members.add(r.id);
        }
        write(stack, Mode.GROUP, members);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putInt("group", group);
            tag.putBoolean("groupSelection", true);
        });
        sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.group_selected", group, members.size()), true);
    }

    public static void choose(ItemStack staff,UUID id,boolean on) {
        var selected=selection(staff);
        if(on) selected.add(id); else selected.remove(id);
        chooseAll(staff,selected);
    }

    public static void chooseAll(ItemStack staff,java.util.Collection<UUID> ids) {
        write(staff,mode(staff),new HashSet<>(ids));
        // An explicitly empty selection never broadcasts to nearby bots.
        CustomData.update(DataComponents.CUSTOM_DATA,staff,t->t.putBoolean("groupSelection",true));
    }

    public static Set<UUID> selection(ItemStack stack) {
        Set<UUID> out = new HashSet<>();
        ListTag list = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getList("selected", Tag.TAG_INT_ARRAY);
        for (Tag t : list) out.add(NbtUtils.loadUUID(t));
        return out;
    }

    /** Writes just the mode (the wheel payload, S2); selection and other data stay as they are. */
    public static void setMode(ItemStack stack, Mode mode) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString("mode", mode.name()));
    }

    private static void write(ItemStack stack, Mode mode, Set<UUID> sel) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString("mode", mode.name());
            ListTag list = new ListTag();
            for (UUID id : sel) list.add(NbtUtils.createUUID(id));
            tag.put("selected", list);
        });
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("autisnautics_npc.staff.mode", Component.translatable("autisnautics_npc.staff.mode." + mode(stack).name().toLowerCase()))
            .withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("autisnautics_npc.staff.group", group(stack)).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("autisnautics_npc.staff.shape", shape(stack).name()).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("autisnautics_npc.staff.help0").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("autisnautics_npc.staff.help1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("autisnautics_npc.staff.help2").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("autisnautics_npc.staff.help3").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("autisnautics_npc.staff.help4").withStyle(ChatFormatting.GRAY));
    }

    // ------------------------------------------------------------------ clicks

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        if (player.level().isClientSide) return InteractionResult.SUCCESS; // the server decides what was clicked
        if (!(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand); // interactLivingEntity gets a copy in creative
        if (target instanceof BotPlayer bot && bot.record.isOwner(sp)) {
            if (mode(held) == Mode.GROUP) {
                bot.record.group = group(held);
                selectGroup(sp, held, bot.record.group);
                return InteractionResult.SUCCESS;
            }
            CustomData.update(DataComponents.CUSTOM_DATA, held, tag -> tag.remove("groupSelection"));
            Set<UUID> sel = selection(held);
            if (!sel.remove(bot.getUUID())) sel.add(bot.getUUID());
            write(held, mode(held), sel);
            sp.displayClientMessage(Component.translatable(sel.contains(bot.getUUID()) ? "autisnautics_npc.staff.selected" : "autisnautics_npc.staff.deselected",
                bot.getName(), sel.size()), true);
            return InteractionResult.SUCCESS;
        }
        if (mode(held) == Mode.ATTACK || mode(held) == Mode.GROUP) {
            order(sp, held, null, null, target);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /** Before the block gets the click: a chest must not open when it is pointed out to a bot. */
    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext ctx) {
        return useOn(ctx);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player == null) return InteractionResult.PASS;
        if (ctx.getLevel().isClientSide) return InteractionResult.SUCCESS;
        ServerPlayer sp = (ServerPlayer) player;
        ItemStack stack = ctx.getItemInHand();
        if (sp.isShiftKeyDown()) {
            cycle(sp, stack);
        } else {
            order(sp, stack, ctx.getClickedPos(), ctx.getClickedFace(), null);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        ServerPlayer sp = (ServerPlayer) player;
        if (sp.isShiftKeyDown()) {
            cycle(sp, stack);
            return InteractionResultHolder.success(stack);
        }
        // past block reach: look further along the view, like Warhost's baton does
        Vec3 eye = sp.getEyePosition();
        Vec3 end = eye.add(sp.getViewVector(1f).scale(RANGE));
        BlockHitResult block = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, sp));
        Vec3 stop = block.getType() == HitResult.Type.MISS ? end : block.getLocation();
        EntityHitResult ent = ProjectileUtil.getEntityHitResult(sp, eye, stop, new AABB(eye, stop).inflate(1),
            e -> e instanceof LivingEntity && e.isAlive() && e != sp, eye.distanceToSqr(stop));
        if (ent != null && ent.getEntity() instanceof LivingEntity le && !(le instanceof BotPlayer b && b.record.isOwner(sp))) {
            order(sp, stack, null, null, le);
        } else if (block.getType() == HitResult.Type.BLOCK) {
            order(sp, stack, block.getBlockPos(), block.getDirection(), null);
        } else {
            order(sp, stack, null, null, null);
        }
        return InteractionResultHolder.success(stack);
    }

    private void cycle(ServerPlayer sp, ItemStack stack) {
        Mode[] all = Mode.values();
        Mode next = all[(mode(stack).ordinal() + 1) % all.length];
        write(stack, next, selection(stack));
        sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.mode",
            Component.translatable("autisnautics_npc.staff.mode." + next.name().toLowerCase())).withStyle(ChatFormatting.GOLD), true);
    }

    // ------------------------------------------------------------------ orders

    private void order(ServerPlayer sp, ItemStack stack, @Nullable BlockPos block, @Nullable Direction face, @Nullable LivingEntity entity) {
        BotManager m = BotManager.get();
        Mode mode = mode(stack);
        if(mode==Mode.SELECT) {
            dev.autisnautics.npc.network.Roster.send(sp,sp.getOffhandItem()==stack);
            return;
        }
        if(mode==Mode.PROTECT) {
            if(block==null) {
                CustomData.update(DataComponents.CUSTOM_DATA,stack,t->t.remove("corner"));
                sp.displayClientMessage(Component.literal("Boundary selection cancelled."),true);
                return;
            }
            var data=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
            String dim=sp.level().dimension().location().toString();
            if(data.contains("corner") && dim.equals(data.getString("cornerDim")) && sp.getUUID().toString().equals(data.getString("creator"))) {
                var a=BlockPos.of(data.getLong("corner"));
                CustomData.update(DataComponents.CUSTOM_DATA,stack,t->t.remove("corner"));
                if(Ships.at(sp.level(),a)!=Ships.at(sp.level(),block)) {
                    sp.displayClientMessage(Component.literal("Pick both corners on the same craft or terrain."),true);
                    return;
                }
                sp.displayClientMessage(Component.literal(m.registry.zones.edit(sp,a,block)),true);
            } else {
                CustomData.update(DataComponents.CUSTOM_DATA,stack,t->{
                    t.putLong("corner",block.asLong());
                    t.putString("cornerDim",dim);
                    t.putString("creator",sp.getUUID().toString());
                });
                sp.displayClientMessage(Component.literal("First corner "+block.toShortString()+". Click the opposite corner."),true);
            }
            return;
        }
        if(mode==Mode.SORT) {
            // A container is set up; anything else (another block, a creature, the air) sends the bots off to sort.
            if(block!=null && SortContainers.isContainer(sp.serverLevel(),block)) {
                Component denied=SortContainers.deny(sp,block);
                if(denied!=null) sp.displayClientMessage(denied,true);
                else dev.autisnautics.npc.network.SortOpenPayload.send(sp,block);
                return;
            }
            List<BotRecord> sorters=targets(sp,stack,m);
            if(sorters.isEmpty()) {
                sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.no_bots"), true);
                return;
            }
            int started=0;
            for(var r:sorters) if(m.sort(r)) started++;
            sp.displayClientMessage(started==0 ? Component.translatable("autisnautics_npc.sort.no_inbox")
                : Component.translatable("autisnautics_npc.sort.started",started).withStyle(ChatFormatting.GREEN), true);
            return;
        }
        if(mode==Mode.SUPPLY) {
            if(block==null || selection(stack).isEmpty() || !sp.canInteractWithBlock(block,0.5) || !sp.level().mayInteract(sp,block)) {
                sp.displayClientMessage(Component.literal("Select your NPCs, then click an inventory within reach."),true);
                return;
            }
            var chosen=targets(sp,stack,m);
            // One click gives the whole selection the same mark: off only when every one of them has it.
            var dim=sp.level().dimension().location();
            boolean on=chosen.stream().anyMatch(r->!r.supplies.marked(dim,block));
            for(var r:chosen) sp.sendSystemMessage(Component.literal(r.name+" "+r.supplies.mark(sp.serverLevel(),block,on)));
            return;
        }
        if (mode == Mode.FORMATION) {
            Formation[] shapes = Formation.values();
            Formation next = shapes[(shape(stack).ordinal() + 1) % shapes.length];
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString("shape", next.name()));
            sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.shape", next.name()), true);
            return;
        }
        if (mode == Mode.GROUP) {
            selectGroup(sp, stack, group(stack) % 9 + 1);
            return;
        }
        if (mode == Mode.CLEAR_SELECTION) {
            CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.remove("groupSelection"));
            write(stack, mode, new HashSet<>());
            sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.cleared"), true);
            return;
        }
        List<BotRecord> bots = targets(sp, stack, m);
        if (bots.isEmpty()) {
            sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.no_bots"), true);
            return;
        }
        BlockPos stand = block == null ? null : (face == Direction.UP || face == null ? block.above() : block.relative(face));
        if (mode == Mode.GUARD || (mode == Mode.MOVE && stand != null)) {
            BlockPos targetPos = stand == null ? Ships.nativeBlock(sp) : stand;
            List<BotPlayer> awake = new ArrayList<>();
            for (BotRecord r : bots) {
                if (r.entity != null) awake.add(r.entity);
                else m.issueOrder(r, mode == Mode.GUARD ? Order.guard(targetPos, GUARD_RADIUS) : Order.goTo(targetPos));
            }
            if (!awake.isEmpty()) {
                Formations.issue(sp, awake, targetPos, shape(stack), mode == Mode.GUARD ? GUARD_RADIUS : 0);
            }
            return;
        }
        // the item in the other hand says which item is meant
        ItemStack other = sp.getMainHandItem() == stack ? sp.getOffhandItem() : sp.getMainHandItem();
        String held = other.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(other.getItem()).toString();
        Order lastOrder = null;
        for (BotRecord r : bots) {
            BlockPos botPos = r.entity != null ? Ships.nativeBlock(r.entity) : r.lastPos;
            Order o = switch (mode) {
                case FOLLOW -> Order.follow();
                case STAY -> Order.stay(botPos);
                case SIT -> Order.sit(block);
                case ATTACK -> entity == null ? null : Order.attack(entity.getUUID(), r.order);
                case GATHER -> block == null ? null
                    : Order.gather(BuiltInRegistries.BLOCK.getKey(sp.level().getBlockState(block).getBlock()).toString(), block, NpcConfig.CRAFT_SEARCH_RADIUS.get(), 0);
                case CRAFT -> held == null ? null
                    : Order.craft(held, 1, botPos, NpcConfig.CRAFT_SEARCH_RADIUS.get(), r.order.standing());
                case DEPOSIT -> block == null ? null : Order.deposit(block, held, 0, r.order.standing());
                case WITHDRAW -> block == null ? null : Order.withdraw(block, held, 0, r.order.standing());
                case MOVE, GUARD, FORMATION, GROUP, CLEAR_SELECTION, SELECT, SUPPLY, PROTECT, SORT -> null;
            };
            if (o == null) {
                sp.displayClientMessage(Component.translatable(mode == Mode.CRAFT ? "autisnautics_npc.staff.need_item" : "autisnautics_npc.staff.need_target"), true);
                return;
            }
            m.issueOrder(r, o);
            lastOrder = o;
        }
        sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.ordered", bots.size(), lastOrder.describe())
            .withStyle(ChatFormatting.GREEN), true);
    }

    /** Selected bots (including dormant/unloaded ones), or every awake bot of the player within range when nothing is selected. */
    private static List<BotRecord> targets(ServerPlayer sp, ItemStack stack, BotManager m) {
        Set<UUID> sel = selection(stack);
        List<BotRecord> out = new ArrayList<>();
        // An empty group must never turn into a nearby broadcast, even after pruning.
        if (sel.isEmpty() && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag().getBoolean("groupSelection")) return out;
        boolean pruned = false;
        for (BotRecord r : m.botsOf(sp.getUUID())) {
            BotPlayer b = r.entity;
            if (b != null && !b.isAlive()) continue;
            if (sel.isEmpty()) {
                if (b != null && b.level() == sp.level() && b.distanceToSqr(sp) <= RANGE * RANGE) out.add(r);
            } else if (sel.contains(r.id)) {
                out.add(r);
            }
        }
        for (UUID id : sel) {
            BotRecord r = m.registry.get(id);
            if (r == null || !r.owner.equals(sp.getUUID())) pruned = true;
        }
        if (pruned) {
            sel.removeIf(id -> m.registry.get(id) == null);
            write(stack, mode(stack), sel);
        }
        return out;
    }
}
