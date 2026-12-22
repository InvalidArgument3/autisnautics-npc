package dev.autisnautics.npc.sort;

import dev.autisnautics.npc.compat.Ae2StorageCompat;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.level.BlockEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The world side of sorting: what counts as a container, a double chest being one container, and who may
 * configure it. {@link SortRegistry} only remembers what was set at which position.
 */
public final class SortContainers {
    private SortContainers() {}

    /** The other half of a double chest, or null. */
    @Nullable
    private static BlockPos partner(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return null;
        BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
        return level.isLoaded(other) && level.getBlockState(other).is(state.getBlock()) ? other : null;
    }

    /** Every block of the container at {@code pos}, the one its settings are kept under first. */
    public static List<BlockPos> halves(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return List.of(pos);
        BlockPos other = partner(level, pos);
        if (other == null) return List.of(pos);
        return other.asLong() < pos.asLong() ? List.of(other, pos) : List.of(pos, other);
    }

    public static boolean isContainer(ServerLevel level, BlockPos pos) {
        return level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) != null
            || Ae2StorageCompat.isAvailable() && Ae2StorageCompat.isGridHost(level, pos);
    }

    /** The settings in force at {@code pos}. If both halves of a double chest have some, the first half's count. */
    @Nullable
    public static SortFilter.ContainerEntry entry(ServerLevel level, BlockPos pos) {
        SortRegistry reg = SortRegistry.get(level);
        String dim = level.dimension().location().toString();
        for (BlockPos half : halves(level, pos)) {
            SortFilter.ContainerEntry e = reg.get(dim, half);
            if (e != null) return e;
        }
        return null;
    }

    /**
     * An owner's containers in this level, one entry per container, keyed by the position to use. Entries whose
     * block has since become something that holds nothing are forgotten.
     */
    public static List<SortFilter.ContainerEntry> owned(ServerLevel level, UUID owner) {
        SortRegistry reg = SortRegistry.get(level);
        String dim = level.dimension().location().toString();
        Map<Long, SortFilter.ContainerEntry> out = new LinkedHashMap<>();
        for (SortFilter.ContainerEntry e : reg.forOwner(owner, dim)) {
            BlockPos pos = BlockPos.of(e.posLong());
            if (level.isLoaded(pos) && !level.getBlockState(pos).hasBlockEntity() && !isContainer(level, pos)) {
                reg.remove(dim, pos);
                continue;
            }
            BlockPos first = halves(level, pos).getFirst();
            if (first.equals(pos)) out.put(first.asLong(), e);
            else out.putIfAbsent(first.asLong(), new SortFilter.ContainerEntry(dim, first.asLong(), owner, e.role(), e.rules(), e.smartMatch()));
        }
        return new ArrayList<>(out.values());
    }

    /**
     * Why {@code player} may not set up sorting on the container at {@code pos}, or null if they may. Asked again for
     * every request a client sends: loaded chunk, reach, spawn protection, claims, locks, and who set it up.
     */
    @Nullable
    public static Component deny(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) return Component.translatable("autisnautics_npc.sort.not_loaded");
        List<BlockPos> halves = halves(level, pos);
        if (halves.stream().noneMatch(p -> player.canInteractWithBlock(p, 1.0))) return Component.translatable("autisnautics_npc.sort.too_far");
        if (!isContainer(level, pos)) return Component.translatable("autisnautics_npc.staff.sort_no_container");
        String dim = level.dimension().location().toString();
        for (BlockPos half : halves) {
            if (player.isSpectator() || !level.mayInteract(player, half) || !Protection.canUse(player, half) || refused(player, half))
                return Component.translatable("autisnautics_npc.sort.protected");
            // canOpen tells the player itself that the container is locked
            if (level.getBlockEntity(half) instanceof BaseContainerBlockEntity c && !c.canOpen(player))
                return Component.translatable("autisnautics_npc.sort.protected");
            SortFilter.ContainerEntry e = SortRegistry.get(level).get(dim, half);
            if (e != null && !e.owner().equals(player.getUUID()) && !player.hasPermissions(2))
                return Component.translatable("autisnautics_npc.sort.not_yours");
        }
        return null;
    }

    /** Claim and protection mods answer a right click; ask them the same way. */
    private static boolean refused(ServerPlayer player, BlockPos pos) {
        var hit = new BlockHitResult(Vec3.atCenterOf(pos), player.getDirection().getOpposite(), pos, false);
        var event = CommonHooks.onRightClickBlock(player, InteractionHand.MAIN_HAND, pos, hit);
        return event.isCanceled() || event.getUseBlock() == TriState.FALSE;
    }

    /**
     * Save settings for the whole container at {@code pos}. The caller has checked {@link #deny}.
     * False when the owner already has too many containers.
     */
    public static boolean put(ServerPlayer player, BlockPos pos, SortFilter.Role role, List<String> rules, boolean smart) {
        ServerLevel level = player.serverLevel();
        SortRegistry reg = SortRegistry.get(level);
        String dim = level.dimension().location().toString();
        SortFilter.ContainerEntry old = entry(level, pos);
        UUID owner = old != null ? old.owner() : player.getUUID(); // an operator's edit does not take it over
        List<BlockPos> halves = halves(level, pos);
        for (BlockPos half : halves.subList(1, halves.size())) reg.remove(dim, half);
        return reg.put(dim, halves.getFirst(), owner, role, rules, smart);
    }

    /** A broken container takes its settings with it; a surviving half of a double chest keeps them. */
    public static void onBreak(BlockEvent.BreakEvent e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        SortRegistry reg = SortRegistry.get(level);
        String dim = level.dimension().location().toString();
        SortFilter.ContainerEntry old = reg.get(dim, e.getPos());
        if (old == null) return;
        BlockPos other = partner(level, e.getPos());
        reg.remove(dim, e.getPos());
        if (other != null && reg.get(dim, other) == null)
            reg.put(dim, other, old.owner(), old.role(), old.rules().stream().map(SortFilter.Rule::raw).toList(), old.smartMatch());
    }

    /** Whatever is newly placed must not inherit the settings of what stood there before. */
    public static void onPlace(BlockEvent.EntityPlaceEvent e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        SortRegistry.get(level).remove(level.dimension().location().toString(), e.getPos());
    }
}
