package dev.autisnautics.npc.bot;

import com.mojang.authlib.GameProfile;
import dev.autisnautics.npc.ai.BotBrain;
import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.item.HireContractItem;
import dev.autisnautics.npc.menu.BotInventoryMenu;
import dev.autisnautics.npc.think.Metrics;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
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
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;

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
    public final dev.autisnautics.npc.compat.Jetpacks jetpacks = new dev.autisnautics.npc.compat.Jetpacks();
    private final dev.autisnautics.npc.ai.ElytraLanding wings = new dev.autisnautics.npc.ai.ElytraLanding();
    private final dev.autisnautics.npc.compat.Gliders gliders = new dev.autisnautics.npc.compat.Gliders();
    public final dev.autisnautics.npc.compat.ArtifactActions artifacts = new dev.autisnautics.npc.compat.ArtifactActions();
    public final BotBrain brain;
    private long lastSection = Long.MIN_VALUE;
    private int moveTick;
    private boolean deathHandled;
    private boolean far;          // nobody near to see it, and nothing going on that needs every tick
    private boolean looks = true; // scans for items and entities around it this tick
    private int alertUntil;       // was hurt: full attention until then
    @Nullable private ServerLevel pendingSpawnLevel;
    @Nullable private Vec3 pendingSpawnPos;
    private float pendingSpawnYRot;
    private float pendingSpawnXRot;
    private boolean pendingRespawnReset;

    public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, BotRecord record) {
        super(server, level, profile, CLIENT_INFO);
        this.record = record;
        this.brain = new BotBrain(this);
        // Marker any pack script or mod can check (player.getTags().contains("autisnautics_npc:bot"))
        // to skip first-join player grants such as the pack's starter items.
        addTag(BotRecord.BOT_PROPERTY);
    }

    void setPendingSpawn(ServerLevel level, Vec3 pos, float yRot, float xRot, boolean respawnReset) {
        this.pendingSpawnLevel = level;
        this.pendingSpawnPos = pos;
        this.pendingSpawnYRot = yRot;
        this.pendingSpawnXRot = xRot;
        this.pendingRespawnReset = respawnReset;
    }

    public boolean hasPendingSpawn() {
        return pendingSpawnLevel != null && pendingSpawnPos != null;
    }

    @Nullable
    public ServerLevel pendingSpawnLevel() {
        return pendingSpawnLevel;
    }

    public boolean isPendingRespawnReset() {
        return pendingRespawnReset;
    }

    public void applyPendingSpawn() {
        if (pendingSpawnPos != null) {
            setPosRaw(pendingSpawnPos.x, pendingSpawnPos.y, pendingSpawnPos.z);
            setYRot(pendingSpawnYRot);
            setXRot(pendingSpawnXRot);
            setYHeadRot(pendingSpawnYRot);
            setYBodyRot(pendingSpawnYRot);
            setOldPosAndRot();
            reapplyPosition();
        }
        clearPendingSpawn();
    }

    void clearPendingSpawn() {
        pendingSpawnLevel = null;
        pendingSpawnPos = null;
        pendingRespawnReset = false;
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        // PlayerList starts tracking during login. A RemotePlayer that sees zero health first
        // can retain its death animation even after receiving the restored health.
        if (isDeadOrDying() || pendingRespawnReset) {
            resetDeathState();
        }
    }

    /** Cleanly resets death, damage, hunger, air, fire, freeze, and potion state before tracking starts. */
    public void resetDeathState() {
        clearAllEffectsSafely();
        // LivingEntity.remove(KILLED) clears activeEffects without removing their attribute modifiers,
        // so strip stale modifiers (preserving base values, like ServerPlayer.restoreFrom) before restoring health.
        for (var holder : BuiltInRegistries.ATTRIBUTE.holders().toList()) {
            if (getAttributes().hasAttribute(holder)) {
                AttributeInstance instance = getAttribute(holder);
                if (instance != null) instance.removeModifiers();
            }
        }
        setHealth(getMaxHealth());
        foodData = new FoodData();
        foodData.setFoodLevel(BotRespawn.RESTORED_FOOD);
        foodData.setSaturation(BotRespawn.RESTORED_SATURATION);
        foodData.setExhaustion(BotRespawn.RESTORED_EXHAUSTION);
        setAirSupply(getMaxAirSupply());
        clearFire();
        setSharedFlagOnFire(false);
        setTicksFrozen(0);
        setAbsorptionAmount(0f);
        deathTime = 0;
        dead = false;
        deathHandled = false;
        hurtTime = 0;
        hurtDuration = 0;
        invulnerableTime = 0;
        resetFallDistance();
        setSharedFlag(7, false);
        setDeltaMovement(Vec3.ZERO);
        setPose(Pose.STANDING);
        setPortalCooldown(0);
        setArrowCount(0);
        setStingerCount(0);
        stopUsingItem();
        setLastHurtByMob(null);
        setLastHurtMob(null);
        getCombatTracker().recheckStatus();
        boolean dropItems = NpcConfig.DROP_ITEMS_ON_DEATH.get();
        boolean keepInventory = level().getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
        if (BotRespawn.shouldResetExperience(dropItems, keepInventory)) {
            experienceLevel = 0;
            totalExperience = 0;
            experienceProgress = 0f;
        }
    }

    private void clearAllEffectsSafely() {
        removeAllEffects();
        if (!getActiveEffects().isEmpty()) {
            for (MobEffectInstance effect : new ArrayList<>(getActiveEffects())) {
                effect.getEffect().value().removeAttributeModifiers(getAttributes());
            }
            getActiveEffectsMap().clear();
        }
    }

    @Override
    protected void onEffectRemoved(MobEffectInstance effect) {
        if (connection != null) {
            super.onEffectRemoved(effect);
            return;
        }
        effect.getEffect().value().removeAttributeModifiers(getAttributes());
    }

    /** Advances vanilla's death animation when the death chunk is no longer entity-ticking. */
    void tickDeadAnimation() {
        if (!isRemoved() && isDeadOrDying()) {
            tickDeath();
        }
    }

    /** Last place outside every claim that keeps this bot out; {@link LandGuards#keepOut} sends it back there. */
    net.minecraft.world.phys.Vec3 freePos;
    net.minecraft.world.level.Level freeLevel;

    @Override
    public void tick() {
        if (isRemoved() || !BotManager.get().ownerAllowsAwake(record)) return;
        if (isDeadOrDying()) {
            tickDeath();
            return;
        }
        Metrics m = BotManager.get().metrics;
        if ((tickCount + getId()) % 10 == 0) far = isFar();
        // Distant idle bots skip brain updates but still need their fuel reserve.
        if (tickCount % 20 == 0) dev.autisnautics.npc.compat.HarnessFuel.maintain(this);
        int rest = far && idle() ? NpcConfig.FAR_IDLE_INTERVAL.get() : 1;
        m.botTick(far);
        if (tickCount % rest != 0) return; // by its own clock, so that what happens every 20 ticks still does
        looks = !far || rest > 1 || tickCount % NpcConfig.FAR_SCAN_INTERVAL.get() == 0;
        long t = System.nanoTime();
        Ships.tick(this, super::tick); // game mode (block breaking), open menu, criteria
        t = m.part(Metrics.Part.PLAYER, t);
        if (!isRemoved() && isAlive()) {
            gliders.tick(this);
            artifacts.tick(this);
            if (!dev.autisnautics.npc.skill.OceanLab.controls(this)) brain.tick(rest); // sets movement inputs, attacks, uses items
            brain.guardExpeditionEdge();
            wings.tick(this);
            dev.autisnautics.npc.compat.AirSwim.brake(this);
            jetpacks.tick(this);
            // Teleports can re-arm LogProt. Match its rotation packet threshold.
            if (Math.abs(getXRot() - xRotO) > 0.1f || Math.abs(getYRot() - yRotO) > 0.1f)
                dev.autisnautics.npc.compat.LoginProtection.ready(this);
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
        return !brain.training.active() && tickCount >= alertUntil && brain.idle() && onGround() && v.x * v.x + v.z * v.z < 1.0e-6 && v.y > -0.1 && v.y <= 0 && getHealth() >= getMaxHealth()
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
        boolean hit = super.hurt(source, amount);
        if (hit && source.getDirectEntity() instanceof net.minecraft.world.entity.projectile.AbstractArrow)
            brain.combat.arrowHit();
        return hit;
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
        if (deathHandled) return;
        super.die(source);
        if (isDeadOrDying()) {
            deathHandled = true;
            record.pendingRespawn = true;
            BotManager.get().areas.release(record);
            brain.onDeath();
        }
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
    if (!(player instanceof ServerPlayer sp) || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
    if (isRemoved() || record.entity != this || BotManager.get().byId(record.id) != record) return InteractionResult.PASS; // already gone (e.g. packed twice in one tick)
    if (sp.getMainHandItem().getItem() instanceof CommandStaffItem) return InteractionResult.PASS; // staff handles it
        // The client sees only a remote player here, so the same click also sends "use item". That would
        // place the NPC just packed, or hire another from the stack: rest the contracts for a second.
        if (sp.getMainHandItem().getItem() instanceof HireContractItem contract
                && !HireContractItem.isFilled(sp.getMainHandItem())) {
            sp.getCooldowns().addCooldown(contract, 20);
        }
        if (!record.isOwner(sp)) {
            sp.displayClientMessage(Component.translatable("autisnautics_npc.msg.not_yours", getName(), record.ownerName), true);
            return InteractionResult.SUCCESS;
        }
        if (sp.getMainHandItem().isEmpty()) {
            openInventoryFor(sp);
            return InteractionResult.SUCCESS;
        }
        if (sp.getMainHandItem().getItem() instanceof HireContractItem && !HireContractItem.isFilled(sp.getMainHandItem())) {
            HireContractItem.packBot(sp, hand, this);
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    public void openInventoryFor(ServerPlayer viewer) {
        viewer.openMenu(new SimpleMenuProvider((id, inv, p) -> BotInventoryMenu.open(id, inv, this),
            Component.translatable("autisnautics_npc.gui.inventory", getName())),
            buf -> BotInventoryMenu.writeExtraData(buf, this));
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
