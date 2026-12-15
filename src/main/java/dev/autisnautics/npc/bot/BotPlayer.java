package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.ai.BotBrain;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.menu.BotInventoryMenu;
import dev.autisnautics.npc.think.Metrics;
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
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * A bot is a real {@link ServerPlayer}: it is in the server's player list (but not shown in the tab list), clients render it as a player, and it acts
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
    private boolean far;          // nobody near to see it, and nothing going on that needs every tick
    private boolean looks = true; // scans for items and entities around it this tick
    private int alertUntil;       // was hurt: full attention until then

    public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, BotRecord record) {
        super(server, level, profile, CLIENT_INFO);
        this.record = record;
        this.brain = new BotBrain(this);
    }

    @Override
    public void tick() {
        Metrics m = BotManager.get().metrics;
        if ((tickCount + getId()) % 10 == 0) far = isFar();
        int rest = far && idle() ? NpcConfig.FAR_IDLE_INTERVAL.get() : 1;
        m.botTick(far);
        if (tickCount % rest != 0) return; // by its own clock, so that what happens every 20 ticks still does
        looks = !far || rest > 1 || tickCount % NpcConfig.FAR_SCAN_INTERVAL.get() == 0;
        long t = System.nanoTime();
        Ships.tick(this, super::tick); // game mode (block breaking), open menu, criteria
        t = m.part(Metrics.Part.PLAYER, t);
        if (!isRemoved() && isAlive()) {
            brain.tick(rest); // sets movement inputs, attacks, uses items
        }
        t = m.part(Metrics.Part.BRAIN, t);
        doTick(); // Player.tick: physics, item pickup, food, attack cooldown, item use
        t = m.part(Metrics.Part.BODY, t);
        long section = SectionPos.asLong(blockPosition());
        if (section != lastSection || ++moveTick >= 40) {
            // a client's move packet would do this; it updates entity tracking for the bot
            lastSection = section;
            moveTick = 0;
            serverLevel().getChunkSource().move(this);
        }
        m.part(Metrics.Part.TRACKING, t);
    }

    // ------------------------------------------------------------------ less work for those nobody sees

    private boolean isFar() {
        int d = NpcConfig.FULL_DETAIL_DISTANCE.get();
        if (d < 0 || tickCount < alertUntil || brain.fighting() || isPassenger() || isVehicle() || isUsingItem() || isInWater() || isInLava() || isOnFire()
            || containerMenu != inventoryMenu) return false;
        for (ServerPlayer p : BotManager.get().realPlayers()) if (p.level() == level() && p.distanceToSqr(this) <= (double) d * d) return false;
        return true;
    }

    /** Stands around, and would go on doing just that. Anything that pushes it, hurts it or affects it ends this at once. */
    private boolean idle() {
        Vec3 v = getDeltaMovement();
        return tickCount >= alertUntil && brain.idle() && onGround() && v.x * v.x + v.z * v.z < 1.0e-6 && v.y > -0.1 && v.y <= 0 && getHealth() >= getMaxHealth()
            && !isInWater() && !isInLava() && !isOnFire() && getActiveEffects().isEmpty() && !isPassenger() && !isUsingItem() && isAlive() && !isSleeping();
    }

    /** Whether this is a tick in which it looks for items to pick up, and for changes in its inventory. */
    public boolean looksAround() {
        return looks;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        alertUntil = tickCount + 200;
        far = false;
        return super.hurt(source, amount);
    }

    @Override
    protected void pushEntities() {
        if (looks) super.pushEntities();
    }

    @Override
    public void move(MoverType type, Vec3 by) {
        super.move(type, by);
        Ships.moved(this);
    }

    /** Off in the config: the bot keeps everything, and other mods' death drops (Curios) are not asked either. */
    @Override
    protected void dropAllDeathLoot(ServerLevel level, DamageSource source) {
        if (NpcConfig.DROP_ITEMS_ON_DEATH.get()) super.dropAllDeathLoot(level, source);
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
        viewer.openMenu(new SimpleMenuProvider((id, inv, p) -> BotInventoryMenu.open(id, inv, this),
            Component.translatable("autisnautics_npc.gui.inventory", getName())));
    }

    @Override
    public void sendSystemMessage(Component message, boolean overlay) {
        Teams.Parties parties = Teams.parties();
        if (parties != null && !overlay) parties.onMessage(this, message);
        super.sendSystemMessage(message, overlay);
    }

    // Bots keep no statistics: no file churn, no scoreboard criteria noise.
    @Override
    public void awardStat(Stat<?> stat, int amount) {
    }

    @Override
    public void resetStat(Stat<?> stat) {
    }
}
