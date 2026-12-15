package dev.autisnautics.npc.item;

import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.bot.BotRecord;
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
    public enum Mode { FOLLOW, STAY, MOVE, GUARD, ATTACK, GATHER, CRAFT, DEPOSIT, WITHDRAW, CLEAR_SELECTION }

    private static final double RANGE = 64;
    private static final int GUARD_RADIUS = 8;
    private static final int GATHER_RADIUS = 16;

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

    private static Set<UUID> selection(ItemStack stack) {
        Set<UUID> out = new HashSet<>();
        ListTag list = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getList("selected", Tag.TAG_INT_ARRAY);
        for (Tag t : list) out.add(NbtUtils.loadUUID(t));
        return out;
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
            Set<UUID> sel = selection(held);
            if (!sel.remove(bot.getUUID())) sel.add(bot.getUUID());
            write(held, mode(held), sel);
            sp.displayClientMessage(Component.translatable(sel.contains(bot.getUUID()) ? "autisnautics_npc.staff.selected" : "autisnautics_npc.staff.deselected",
                bot.getName(), sel.size()), true);
            return InteractionResult.SUCCESS;
        }
        if (mode(held) == Mode.ATTACK) {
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
        if (mode == Mode.CLEAR_SELECTION) {
            write(stack, mode, new HashSet<>());
            sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.cleared"), true);
            return;
        }
        List<BotPlayer> bots = targets(sp, stack, m);
        if (bots.isEmpty()) {
            sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.no_bots"), true);
            return;
        }
        BlockPos stand = block == null ? null : (face == Direction.UP || face == null ? block.above() : block.relative(face));
        // the item in the other hand says which item is meant
        ItemStack other = sp.getMainHandItem() == stack ? sp.getOffhandItem() : sp.getMainHandItem();
        String held = other.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(other.getItem()).toString();
        int i = 0;
        for (BotPlayer bot : bots) {
            Order o = switch (mode) {
                case FOLLOW -> Order.follow();
                case STAY -> Order.stay(Ships.nativeBlock(bot));
                case MOVE -> stand == null ? null : Order.goTo(formation(stand, i));
                case GUARD -> Order.guard(stand != null ? formation(stand, i) : Ships.nativeBlock(sp), GUARD_RADIUS);
                case ATTACK -> entity == null ? null : Order.attack(entity.getUUID(), bot.record.order);
                case GATHER -> block == null ? null
                    : Order.gather(BuiltInRegistries.BLOCK.getKey(sp.level().getBlockState(block).getBlock()).toString(), block, GATHER_RADIUS, 0);
                case CRAFT -> held == null ? null
                    : Order.craft(held, 1, Ships.nativeBlock(bot), NpcConfig.CRAFT_SEARCH_RADIUS.get(), bot.record.order.standing());
                case DEPOSIT -> block == null ? null : Order.deposit(block, held, 0, bot.record.order.standing());
                case WITHDRAW -> block == null ? null : Order.withdraw(block, held, 0, bot.record.order.standing());
                case CLEAR_SELECTION -> null;
            };
            if (o == null) {
                sp.displayClientMessage(Component.translatable(mode == Mode.CRAFT ? "autisnautics_npc.staff.need_item" : "autisnautics_npc.staff.need_target"), true);
                return;
            }
            bot.brain.accept(o);
            i++;
        }
        sp.displayClientMessage(Component.translatable("autisnautics_npc.staff.ordered", bots.size(), bots.get(0).record.order.describe())
            .withStyle(ChatFormatting.GREEN), true);
    }

    /** Selected bots, or every awake bot of the player within range when nothing is selected. */
    private static List<BotPlayer> targets(ServerPlayer sp, ItemStack stack, BotManager m) {
        Set<UUID> sel = selection(stack);
        List<BotPlayer> out = new ArrayList<>();
        boolean pruned = false;
        for (BotRecord r : m.botsOf(sp.getUUID())) {
            BotPlayer b = r.entity;
            if (sel.isEmpty()) {
                if (b != null && b.level() == sp.level() && b.distanceToSqr(sp) <= RANGE * RANGE) out.add(b);
            } else if (sel.contains(r.id) && b != null) {
                out.add(b);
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

    /** Spread bots on a small square spiral around the target so they do not all stand on one block. */
    static BlockPos formation(BlockPos center, int i) {
        if (i == 0) return center;
        int ring = 1;
        while ((2 * ring + 1) * (2 * ring + 1) <= i) ring++;
        int k = i - (2 * ring - 1) * (2 * ring - 1);
        int side = k / (2 * ring), off = k % (2 * ring);
        int x, z;
        switch (side) {
            case 0 -> { x = -ring + off; z = -ring; }
            case 1 -> { x = ring; z = -ring + off; }
            case 2 -> { x = ring - off; z = ring; }
            default -> { x = -ring; z = ring - off; }
        }
        return center.offset(x * 2, 0, z * 2);
    }
}
