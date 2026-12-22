package dev.autisnautics.npc.network;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.llm.KeyState;
import dev.autisnautics.npc.llm.LlmService;
import dev.autisnautics.npc.llm.LlmSettings;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * The server's model settings, for the in-game screen. Every read and write is checked here against the sender's
 * permission, the same level {@code /npc llm} needs. No packet has a field for a key or anything derived from one.
 */
public final class LlmAdmin {
    private LlmAdmin() {}

    private static final Logger LOG = LoggerFactory.getLogger(LlmAdmin.class);
    public static final int PERMISSION = 2;
    private static final int MAX_TEXT = 500;

    /** Why this state was sent. */
    public enum Outcome { CURRENT, SAVED, REFUSED, STALE, DENIED }

    /** Asks for the settings. */
    public record Query() implements CustomPacketPayload {
        public static final Type<Query> TYPE = payload("llm_query");
        public static final StreamCodec<FriendlyByteBuf, Query> CODEC = StreamCodec.unit(new Query());
        public Type<Query> type() { return TYPE; }
    }

    /**
     * All settings at once.
     *
     * @param revision the {@link State#revision} the form was filled from
     */
    public record Save(int revision, boolean enabled, String url, String model, String routineModel,
                       int maxTokensPerDay, int maxRequestsPerMinute, int perPlayerPerMinute) implements CustomPacketPayload {
        public static final Type<Save> TYPE = payload("llm_save");
        public static final StreamCodec<FriendlyByteBuf, Save> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeVarInt(p.revision);
                b.writeBoolean(p.enabled);
                b.writeUtf(p.url, LlmSettings.MAX_URL);
                b.writeUtf(p.model, LlmSettings.MAX_MODEL);
                b.writeUtf(p.routineModel, LlmSettings.MAX_MODEL);
                b.writeInt(p.maxTokensPerDay);
                b.writeInt(p.maxRequestsPerMinute);
                b.writeInt(p.perPlayerPerMinute);
            },
            b -> new Save(b.readVarInt(), b.readBoolean(), b.readUtf(LlmSettings.MAX_URL), b.readUtf(LlmSettings.MAX_MODEL),
                b.readUtf(LlmSettings.MAX_MODEL), b.readInt(), b.readInt(), b.readInt()));
        public Type<Save> type() { return TYPE; }
    }

    /**
     * The answer to both. A {@link Outcome#DENIED} one carries nothing else.
     *
     * @param refusal why a save was refused
     * @param offBecause why no model is in use; empty when one is
     * @param fileProblem why the file on disk is not what is running; empty when it is
     */
    public record State(Outcome outcome, String refusal, Save settings, String offBecause, String fileProblem,
                        KeyState key) implements CustomPacketPayload {
        public static final Type<State> TYPE = payload("llm_state");
        public static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of(
            (b, p) -> {
                b.writeEnum(p.outcome);
                b.writeUtf(p.refusal, MAX_TEXT);
                Save.CODEC.encode(b, p.settings);
                b.writeUtf(p.offBecause, MAX_TEXT);
                b.writeUtf(p.fileProblem, MAX_TEXT);
                b.writeEnum(p.key);
            },
            b -> new State(b.readEnum(Outcome.class), b.readUtf(MAX_TEXT), Save.CODEC.decode(b), b.readUtf(MAX_TEXT),
                b.readUtf(MAX_TEXT), b.readEnum(KeyState.class)));
        public Type<State> type() { return TYPE; }
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Query.TYPE, Query.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (c.player() instanceof ServerPlayer player) c.reply(query(player));
        }));
        registrar.playToServer(Save.TYPE, Save.CODEC, (p, c) -> c.enqueueWork(() -> {
            if (c.player() instanceof ServerPlayer player) c.reply(save(player, p));
        }));
        registrar.playToClient(State.TYPE, State.CODEC,
            (p, c) -> c.enqueueWork(() -> dev.autisnautics.npc.client.ServerSettingsClient.receive(p)));
    }

    public static State query(ServerPlayer player) {
        if (!player.hasPermissions(PERMISSION)) return denied();
        LlmService.poll();
        return current(Outcome.CURRENT, "");
    }

    public static State save(ServerPlayer player, Save save) {
        if (!player.hasPermissions(PERMISSION)) return denied();
        try {
            LlmSettings next = LlmSettings.checked(save.enabled, save.url, save.model, save.routineModel,
                save.maxTokensPerDay, save.maxRequestsPerMinute, save.perPlayerPerMinute);
            if (!LlmService.save(save.revision, next)) return current(Outcome.STALE, "");
            LOG.info("[autisnautics_npc] llm settings saved from the settings screen by {}", player.getGameProfile().getName());
            return current(Outcome.SAVED, "");
        } catch (LlmSettings.Invalid e) {
            return current(Outcome.REFUSED, e.getMessage());
        } catch (IOException e) {
            return current(Outcome.REFUSED, "could not write the settings file");
        }
    }

    private static State denied() {
        return new State(Outcome.DENIED, "", new Save(0, false, "", "", "", 0, 0, 0), "", "", KeyState.NONE);
    }

    private static State current(Outcome outcome, String refusal) {
        LlmService.Status s = LlmService.status();
        LlmSettings v = s.settings();
        String off = s.keyRejected() ? "the endpoint rejected the key" : s.offBecause() == null ? "" : s.offBecause();
        return new State(outcome, cut(refusal), new Save(s.revision(), v.enabled(), v.url(), v.model(), v.routineModel(),
            v.maxTokensPerDay(), v.maxRequestsPerMinute(), v.perPlayerPerMinute()),
            cut(off), cut(s.fileProblem() == null ? "" : s.fileProblem()), s.key());
    }

    private static String cut(String text) {
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> payload(String path) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, path));
    }
}
