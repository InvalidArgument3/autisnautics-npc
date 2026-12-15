package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.ai.BotBrain;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.menu.BotInventoryMenu;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stat;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.entity.player.Player;

/**
 * A bot is a real {@link ServerPlayer}: it is in the player list, clients render it as a player, and it acts
 * only through the calls a client's packets would trigger. That is what makes other mods' items work for it.
 * <p>
 * Differences from a client-driven player: the connection is a dummy, the brain sets the movement inputs a
 * client would, and physics run here in {@link #tick()} (a real player's run from its connection tick).
 */
public final class BotPlayer extends ServerPlayer {
    /** Bots render all skin layers and use the minimum view distance, so the server tracks little for them. */
    public static final ClientInformation CLIENT_INFO =
        new ClientInformation("en_us", 2, ChatVisiblity.SYSTEM, false, 0x7F, HumanoidArm.RIGHT, false, true);

    public final BotRecord record;
    public final BotBrain brain;
    private long lastSection = Long.MIN_VALUE;
    private int moveTick;

    public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, BotRecord record) {
        super(server, level, profile, CLIENT_INFO);
        this.record = record;
        this.brain = new BotBrain(this);
    }

    @Override
    public void tick() {
        super.tick(); // game mode (block breaking), open menu, criteria
        if (!isRemoved() && isAlive()) {
            brain.tick(); // sets movement inputs, attacks, uses items
        }
        doTick(); // Player.tick: physics, item pickup, food, attack cooldown, item use
        long section = SectionPos.asLong(blockPosition());
        if (section != lastSection || ++moveTick >= 40) {
            // a client's move packet would do this; it updates entity tracking for the bot
            lastSection = section;
            moveTick = 0;
            serverLevel().getChunkSource().move(this);
        }
    }

    @Override
    public void die(DamageSource source) {
        super.die(source);
        brain.onDeath(source);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (!(player instanceof ServerPlayer sp) || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
        if (sp.getMainHandItem().getItem() instanceof CommandStaffItem) return InteractionResult.PASS; // staff handles it
        if (!record.isOwner(sp)) {
            sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.not_yours", getName(), record.ownerName), true);
            return InteractionResult.SUCCESS;
        }
        if (sp.getMainHandItem().isEmpty()) {
            openInventoryFor(sp);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    public void openInventoryFor(ServerPlayer viewer) {
        viewer.openMenu(new SimpleMenuProvider((id, inv, p) -> new BotInventoryMenu(id, inv, this),
            Component.translatable("autisnautics_npc.gui.inventory", getName())));
    }

    // Bots keep no statistics: no file churn, no scoreboard criteria noise.
    @Override
    public void awardStat(Stat<?> stat, int amount) {
    }

    @Override
    public void resetStat(Stat<?> stat) {
    }
}
