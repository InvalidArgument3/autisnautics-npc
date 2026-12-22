package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import xaero.pac.common.parties.party.member.PartyMemberRank;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.NeoForge;
import xaero.pac.common.event.api.v2.OPACServerAddonRegisterEvent;
import xaero.pac.common.server.api.OpenPACServerAPI;
import xaero.pac.common.server.claims.protection.api.IChunkProtectionAPI;
import xaero.pac.common.server.claims.protection.override.api.ChunkAccessOverride;
import xaero.pac.common.server.claims.protection.override.api.ChunkAccessOverrideType;
import xaero.pac.common.server.claims.protection.override.api.IChunkAccessOverriderAPI;
import xaero.pac.common.server.parties.party.api.IPartyManagerAPI;
import xaero.pac.common.server.parties.party.api.IServerPartyAPI;
import xaero.pac.common.server.player.config.api.v2.IPlayerConfigAPI;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Open Parties and Claims: a bot has exactly its owner's rights. OPAC identifies players by UUID and a bot has
 * its own, so without this every bot would be a stranger, even in its owner's claims.
 * <p>
 * Two hooks: the access overrider below (OPAC's addon API) answers "does this bot have access to this claim"
 * with the owner's answer, and {@code OpacGroupMixin} does the same for OPAC's finer per-claim exceptions
 * ("party members may open doors"), which the API has no hook for. A bot never gets more than its owner: there
 * is no full pass anywhere. Only loaded when OPAC is installed.
 */
final class OpacCompat implements Protection.Rules, Teams.Friends, IChunkAccessOverriderAPI, LandClaims.Provider {
    private static final ChunkAccessOverride PASS = new ChunkAccessOverride(ChunkAccessOverrideType.PASS);
    private static final ChunkAccessOverride ALLOW = new ChunkAccessOverride(ChunkAccessOverrideType.ALLOW);
    private static final ChunkAccessOverride PROTECT = new ChunkAccessOverride(ChunkAccessOverrideType.PROTECT);

    static void init() {
        OpacCompat c = new OpacCompat();
        NeoForge.EVENT_BUS.addListener((OPACServerAddonRegisterEvent e) -> e.getContext().getChunkAccessOverriderManagerAPI().register(c));
        Protection.install(c);
        LandClaims.install(c);
        Teams.add(c);
    }

    @Override
    public LandClaims.Claim at(ServerLevel level, int cx, int cz) {
        var claim = OpenPACServerAPI.get(level.getServer()).getServerClaimsManager().get(level.dimension().location(), cx, cz);
        return claim == null ? null : new LandClaims.Claim(claim.getPlayerId(), claim.getSubConfigIndex());
    }

    @Override
    public boolean partyManages(ServerPlayer player, LandClaims.Claim claim) {
        IServerPartyAPI p = OpenPACServerAPI.get(player.server).getPartyManager().getPartyByOwner(claim.owner());
        var member = p == null ? null : p.getMemberInfo(player.getUUID());
        return member != null && (member.getRank() == PartyMemberRank.ADMIN || member.getRank() == PartyMemberRank.MODERATOR);
    }

    @Override
    public boolean counts(MinecraftServer server, UUID player, UUID other) {
        IPartyManagerAPI parties = OpenPACServerAPI.get(server).getPartyManager();
        IServerPartyAPI p = parties.getPartyByMember(player);
        if (p == null) return false;
        if (p.getMemberInfo(other) != null) return true;
        IServerPartyAPI o = parties.getPartyByMember(other);
        return o != null && p.isAlly(o.getId());
    }

    @Override
    public Collection<UUID> members(MinecraftServer server, UUID player) {
        IServerPartyAPI p = OpenPACServerAPI.get(server).getPartyManager().getPartyByMember(player);
        return p == null ? List.of() : p.getMemberInfoStream().map(m -> m.getUUID()).toList();
    }

    @Nonnull
    @Override
    public String getName() {
        return "autisnautics_npc:bots_have_owner_rights";
    }

    @Nonnull
    @Override
    public ChunkAccessOverride overrideChunkAccess(@Nullable ResourceLocation dim, int cx, int cz, @Nonnull IPlayerConfigAPI claim,
                                                   @Nullable Entity accessor, @Nonnull UUID accessorId, @Nonnull MinecraftServer server,
                                                   @Nonnull ChunkAccessOverride current) {
        BotRecord bot = botRecord(accessor, accessorId);
        if (bot == null) return PASS;
        if (current.getType() == ChunkAccessOverrideType.PROTECT) return current; // another addon refused it: keep that
        if (claim.getPlayerId() != null && LandClaims.barred(bot.owner, new LandClaims.Claim(claim.getPlayerId(), claim.getSubIndex()))) return PROTECT;
        IChunkProtectionAPI p = OpenPACServerAPI.get(server).getChunkProtection();
        ServerPlayer owner = server.getPlayerList().getPlayer(bot.owner); // online: their party, admin mode etc. count too
        boolean ok;
        if (dim == null) ok = owner != null ? p.hasChunkAccess(claim, owner) : p.hasChunkAccess(claim, bot.owner);
        else ok = owner != null ? p.hasChunkAccess(claim, owner, dim, cx, cz) : p.hasChunkAccess(claim, bot.owner, dim, cx, cz);
        return ok ? ALLOW : PROTECT;
    }

    @Nullable
    private static BotRecord botRecord(@Nullable Entity e, UUID id) {
        if (e instanceof BotPlayer b) return b.record;
        BotManager m = BotManager.getOrNull();
        return m == null ? null : m.registry.get(id); // e.g. an arrow whose shooter is asleep
    }

    private static IChunkProtectionAPI api(BotPlayer bot) {
        return OpenPACServerAPI.get(bot.server).getChunkProtection();
    }

    @Override
    public boolean fullAccess(BotPlayer bot, int cx, int cz) {
        return api(bot).hasChunkAccess(bot, bot.level().dimension().location(), cx, cz);
    }

    // OPAC's on...() methods return true when the action is refused; the last flags are "send messages" (no) and
    // "consider what block or entity it is" (yes).

    @Override
    public boolean canBreak(BotPlayer bot, BlockPos pos) {
        return !api(bot).onBlockInteraction(bot, InteractionHand.MAIN_HAND, bot.getMainHandItem(), bot.serverLevel(), pos, Direction.UP, true, false, true);
    }

    @Override
    public boolean canPlace(BotPlayer bot, BlockPos pos) {
        return !api(bot).onEntityPlaceBlock(bot, bot.serverLevel(), pos);
    }

    @Override
    public boolean canUse(BotPlayer bot, BlockPos pos) {
        return !api(bot).onBlockInteraction(bot, InteractionHand.MAIN_HAND, bot.getMainHandItem(), bot.serverLevel(), pos, Direction.UP, false, false, true);
    }

    @Override
    public boolean canUse(ServerPlayer player, BlockPos pos) {
        return !OpenPACServerAPI.get(player.server).getChunkProtection().onBlockInteraction(player, InteractionHand.MAIN_HAND,
            player.getMainHandItem(), player.serverLevel(), pos, Direction.UP, false, false, true);
    }

    @Override
    public boolean canAttack(BotPlayer bot, Entity target) {
        return !api(bot).onEntityInteraction(null, bot, target, bot.getMainHandItem(), InteractionHand.MAIN_HAND, true, false, true);
    }
}
