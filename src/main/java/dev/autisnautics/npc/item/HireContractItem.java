package dev.autisnautics.npc.item;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.config.NpcConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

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

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("autisnautics_npc.contract.help").withStyle(ChatFormatting.GRAY));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        if (!(player instanceof ServerPlayer sp) || player instanceof BotPlayer) return InteractionResultHolder.pass(stack);
        BotManager m = BotManager.get();
        int max = NpcConfig.MAX_BOTS_PER_PLAYER.get();
        if (m.botsOf(sp.getUUID()).size() >= max) {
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
        stack.consume(1, sp);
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
