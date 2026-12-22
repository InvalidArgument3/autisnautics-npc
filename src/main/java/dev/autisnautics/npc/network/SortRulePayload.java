package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.sort.SortFilter;
import dev.autisnautics.npc.sort.SortRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Syncs a container's Copper-Golem-style sort role, smart-match flag, and filter rules
 * from the compact client overlay to the server.
 * Server validates ownership, OPAC claim access, and rule syntax before persisting.
 */
public record SortRulePayload(
    String dimension,
    long posLong,
    String role,
    boolean smartMatch,
    List<String> rules
) implements CustomPacketPayload {

    public static final Type<SortRulePayload> TYPE =
        new Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "sort_rule"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SortRulePayload> STREAM_CODEC =
        StreamCodec.of((buf, p) -> {
            buf.writeUtf(p.dimension, 128);
            buf.writeLong(p.posLong);
            buf.writeUtf(p.role, 32);
            buf.writeBoolean(p.smartMatch);
            int count = Math.min(p.rules.size(), SortFilter.MAX_RULES_PER_CONTAINER);
            buf.writeVarInt(count);
            for (int i = 0; i < count; i++) {
                buf.writeUtf(p.rules.get(i), SortFilter.MAX_RULE_LENGTH);
            }
        }, buf -> {
            String dim = buf.readUtf(128);
            long pos = buf.readLong();
            String role = buf.readUtf(32);
            boolean smart = buf.readBoolean();
            int count = Math.min(Math.max(0, buf.readVarInt()), SortFilter.MAX_RULES_PER_CONTAINER);
            List<String> rules = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                rules.add(buf.readUtf(SortFilter.MAX_RULE_LENGTH));
            }
            return new SortRulePayload(dim, pos, role, smart, rules);
        });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** Server-side handler. Returns true if the rule was accepted and persisted. */
    public static boolean handle(SortRulePayload payload, ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        String playerDim = level.dimension().location().toString();
        if (!playerDim.equals(payload.dimension)) {
            player.sendSystemMessage(Component.literal("[NPC Sort] Wrong dimension."));
            return false;
        }
        BlockPos pos = BlockPos.of(payload.posLong);
        if (!level.isLoaded(pos)) return false;

        SortRegistry reg = SortRegistry.get(level);
        SortFilter.ContainerEntry existing = reg.get(playerDim, pos);
        if (existing != null && !existing.owner().equals(player.getUUID()) && !player.hasPermissions(2)) {
            player.sendSystemMessage(Component.literal("[NPC Sort] You do not own this container's sort rule."));
            return false;
        }

        SortFilter.Role role = SortFilter.Role.byName(payload.role);
        List<SortFilter.Rule> sanitized = SortFilter.sanitizeRules(payload.rules);
        List<String> rawSanitized = sanitized.stream().map(SortFilter.Rule::raw).toList();
        boolean ok = reg.put(playerDim, pos, player.getUUID(), role, rawSanitized, payload.smartMatch);
        if (!ok) {
            player.sendSystemMessage(Component.literal("[NPC Sort] Container limit reached."));
            return false;
        }
        player.sendSystemMessage(Component.literal(
            "[NPC Sort] Saved " + role.label + " at " + pos.toShortString() + " (" + rawSanitized.size() + " rules)"
        ));
        return true;
    }
}
