package dev.autisnautics.npc.item;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.UUID;

/**
 * Hiring Contract: right-click to hire a bot. Rename the contract in an anvil to choose the bot's name
 * (3-16 letters, digits or _), otherwise it picks one.
 */
public class HireContractItem extends Item {
    private static final String[] NAMES = {
        "Aldric", "Bram", "Cora", "Dunstan", "Edda", "Finn", "Greta", "Hollis", "Ilse", "Jory", "Kestrel", "Lorne",
        "Mara", "Nils", "Orla", "Piet", "Quill", "Rhosyn", "Sten", "Tamsin", "Ulf", "Vesna", "Wren", "Yorick"
    };

    public HireContractItem(Properties props) {
        super(props.stacksTo(16));
    }

    public static boolean isFilled(ItemStack stack) {
        return stack.has(NpcMod.BOT_DATA.get());
    }

    public static ItemStack createFilled(CompoundTag data) {
        ItemStack stack = new ItemStack(NpcMod.HIRE_CONTRACT.get());
        CompoundTag filled = data.copy();
        // the registry remembers a placed ticket, so copies of this contract stay dead
        if (!filled.hasUUID("Ticket")) filled.putUUID("Ticket", UUID.randomUUID());
        stack.set(NpcMod.BOT_DATA.get(), CustomData.of(filled));
        stack.set(DataComponents.MAX_STACK_SIZE, 1);
        return stack;
    }

    public static void packBot(ServerPlayer sp, InteractionHand hand, BotPlayer bot) {
        BotManager manager = BotManager.get();
        if (bot.isRemoved() || bot.record.entity != bot || manager.byId(bot.record.id) != bot.record) return;
        String name = bot.record.name;
        CompoundTag data = BotManager.get().packageBot(bot.record);
        ItemStack filled = createFilled(data);
        ItemStack held = sp.getItemInHand(hand);
        if (held.getCount() == 1) {
            sp.setItemInHand(hand, filled);
        } else {
            held.shrink(1);
            if (!sp.getInventory().add(filled)) sp.drop(filled, false);
        }
        sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.packed", name).withStyle(ChatFormatting.GREEN), false);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        CustomData custom = stack.get(NpcMod.BOT_DATA.get());
        if (custom != null) {
            CompoundTag tag = custom.copyTag();
            String botName = tag.getString("BotName");
            String ownerName = tag.getString("OwnerName");
            tooltip.add(Component.translatable("autisnautics_npc.contract.filled_name", botName).withStyle(ChatFormatting.GOLD));
            if (!ownerName.isEmpty()) {
                tooltip.add(Component.translatable("autisnautics_npc.contract.filled_owner", ownerName).withStyle(ChatFormatting.GRAY));
            }
            tooltip.add(Component.translatable("autisnautics_npc.contract.filled_hint").withStyle(ChatFormatting.DARK_GRAY));
        } else {
            tooltip.add(Component.translatable("autisnautics_npc.contract.help").withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        if (!(player instanceof ServerPlayer sp) || player instanceof BotPlayer) return InteractionResultHolder.pass(stack);
        BotManager m = BotManager.get();
        int max = m.maxBotsFor(sp.getUUID());

        CustomData custom = stack.get(NpcMod.BOT_DATA.get());
        if (custom != null) {
            CompoundTag tag = custom.copyTag();
            if (tag.hasUUID("Owner") && !sp.getUUID().equals(tag.getUUID("Owner"))) {
                sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.not_yours",
                    tag.getString("BotName"), tag.getString("OwnerName")).withStyle(ChatFormatting.RED), true);
                return InteractionResultHolder.fail(stack);
            }
            // A refused contract is kept as it is: it may be the only copy of the NPC's items.
            UUID bot = tag.getCompound("Record").getUUID("id");
            UUID ticket = tag.hasUUID("Ticket") ? tag.getUUID("Ticket") : null;
            boolean present = m.byId(bot) != null;
            if (present || ticket != null && m.registry.contractSpent(ticket)) {
                sp.displayClientMessage(Component.translatable(present
                    ? "autisnautics_npc.msg.already_placed" : "autisnautics_npc.msg.contract_spent",
                    tag.getString("BotName")).withStyle(ChatFormatting.RED), false);
                return InteractionResultHolder.fail(stack);
            }
            if (!sp.isCreative() && m.botsOf(sp.getUUID()).size() >= max) {
                sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.too_many", max).withStyle(ChatFormatting.RED), false);
                return InteractionResultHolder.fail(stack);
            }
            Vec3 eye = sp.getEyePosition();
            BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(sp.getViewVector(1f).scale(5)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, sp));
            Vec3 pos = hit.getType() == HitResult.Type.BLOCK
                ? Vec3.atBottomCenterOf(hit.getBlockPos().relative(hit.getDirection()))
                : sp.position();
            m.unpackBot(tag, (ServerLevel) level, pos);
            if (ticket != null && m.byId(bot) != null) m.registry.spendContract(ticket);
            // Consume the filled contract in both survival and creative; handing back an empty
            // contract let the next click hire a brand new NPC.
            sp.setItemInHand(hand, ItemStack.EMPTY);
            sp.getCooldowns().addCooldown(this, 20);
            sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.placed", tag.getString("BotName")).withStyle(ChatFormatting.GREEN), false);
            return InteractionResultHolder.consume(ItemStack.EMPTY);
        }

        if (!sp.isCreative() && m.botsOf(sp.getUUID()).size() >= max) {
            sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.too_many", max).withStyle(ChatFormatting.RED), false);
            return InteractionResultHolder.fail(stack);
        }
        String name;
        if (stack.has(DataComponents.CUSTOM_NAME)) {
            name = stack.getHoverName().getString().trim();
            Component err = m.validateNewName(name);
            if (err != null) {
                sp.displayClientMessage(err.copy().withStyle(ChatFormatting.RED), false);
                return InteractionResultHolder.fail(stack);
            }
        } else {
            name = pickName(m, level);
        }
        Vec3 eye = sp.getEyePosition();
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(sp.getViewVector(1f).scale(5)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, sp));
        Vec3 pos = hit.getType() == HitResult.Type.BLOCK
            ? Vec3.atBottomCenterOf(hit.getBlockPos().relative(hit.getDirection()))
            : sp.position();
        m.hire(sp.getUUID(), sp.getGameProfile().getName(), name, (ServerLevel) level, pos, null, false);
        if (!sp.isCreative()) stack.consume(1, sp);
        sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.hired", name).withStyle(ChatFormatting.GREEN), false);
        return InteractionResultHolder.consume(stack);
    }

    private static String pickName(BotManager m, Level level) {
        for (int tries = 0; tries < 50; tries++) {
            String n = NAMES[level.random.nextInt(NAMES.length)];
            if (tries > 10) n = n + (10 + level.random.nextInt(90));
            if (m.validateNewName(n) == null) return n;
        }
        return "Bot" + Long.toString(level.random.nextLong() & 0xFFFFFFL, 36);
    }
}
