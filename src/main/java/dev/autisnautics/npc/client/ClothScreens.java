package dev.autisnautics.npc.client;

import dev.autisnautics.npc.llm.LlmSettings;
import dev.autisnautics.npc.llm.PersonalSettings;
import dev.autisnautics.npc.llm.Providers;
import dev.autisnautics.npc.network.LlmAdmin;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigCategory;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Optional;
import java.util.function.Consumer;

/** The only class that names Cloth Config. Load it only when {@link SettingsScreen#cloth} is true. */
final class ClothScreens {
    private ClothScreens() {}

    private static final String LANG = "autisnautics_npc.screen.";

    /** The values being edited: Cloth hands each back through its own consumer before the save runs. */
    private static final class Form {
        boolean enabled;
        String url, model, routineModel;
        int tokens, rate, perPlayer;
    }

    /**
     * @param shown the values to fill in: the server's, or the player's own after a refused save
     * @param note what came of the last save, or null
     */
    static Screen server(SettingsScreen menu, LlmAdmin.State state, LlmAdmin.Save shown, @Nullable Component note) {
        ConfigBuilder builder = ConfigBuilder.create().setParentScreen(menu).setTitle(text("llm.title"));
        ConfigEntryBuilder entries = builder.entryBuilder();
        ConfigCategory page = builder.getOrCreateCategory(text("llm.title"));
        if (note != null) page.addEntry(entries.startTextDescription(note).build());
        page.addEntry(entries.startTextDescription(state.offBecause().isEmpty()
            ? text("llm.on", state.settings().model()) : text("llm.off", state.offBecause())).build());
        page.addEntry(entries.startTextDescription(text("llm.key." + state.key().name().toLowerCase(java.util.Locale.ROOT))).build());
        if (!state.fileProblem().isEmpty())
            page.addEntry(entries.startTextDescription(text("llm.file_problem", state.fileProblem())).build());

        Form form = new Form();
        var d = LlmSettings.DEFAULTS;
        page.addEntry(entries.startBooleanToggle(text("llm.enabled"), shown.enabled())
            .setDefaultValue(d.enabled()).setTooltip(text("llm.enabled.tooltip"))
            .setSaveConsumer(v -> form.enabled = v).build());
        string(page, entries, "llm.url", shown.url(), d.url(), LlmSettings.MAX_URL, v -> form.url = v);
        string(page, entries, "llm.model", shown.model(), d.model(), LlmSettings.MAX_MODEL, v -> form.model = v);
        string(page, entries, "llm.routineModel", shown.routineModel(), d.routineModel(), LlmSettings.MAX_MODEL,
            v -> form.routineModel = v);
        number(page, entries, "llm.maxTokensPerDay", shown.maxTokensPerDay(), d.maxTokensPerDay(), 0, LlmSettings.MAX_TOKENS,
            v -> form.tokens = v);
        number(page, entries, "llm.maxRequestsPerMinute", shown.maxRequestsPerMinute(), d.maxRequestsPerMinute(), 0,
            LlmSettings.MAX_RATE, v -> form.rate = v);
        number(page, entries, "llm.perPlayerPerMinute", shown.perPlayerPerMinute(), d.perPlayerPerMinute(), 0,
            LlmSettings.MAX_RATE, v -> form.perPlayer = v);
        // One packet with everything, so the server applies it as one change.
        builder.setSavingRunnable(() -> ServerSettingsClient.save(menu, new LlmAdmin.Save(state.settings().revision(),
            form.enabled, form.url, form.model, form.routineModel, form.tokens, form.rate, form.perPlayer)));
        return builder.build();
    }

    private static final class Mine {
        String npc, url, model, personality;
        Providers provider;
        int tokens;
    }

    /** The F8 screen's remembered fields. Read from and written to this computer only. */
    static Screen personal(Screen parent) {
        var file = PersonalScreen.settingsFile();
        var saved = PersonalSettings.load(file);
        var d = PersonalSettings.DEFAULTS;
        ConfigBuilder builder = ConfigBuilder.create().setParentScreen(parent).setTitle(text("personal.title"));
        ConfigEntryBuilder entries = builder.entryBuilder();
        ConfigCategory page = builder.getOrCreateCategory(text("personal.title"));
        page.addEntry(entries.startTextDescription(text("personal.about")).build());

        Mine form = new Mine();
        page.addEntry(entries.startStrField(text("personal.npc"), saved.npc())
            .setDefaultValue(d.npc()).setTooltip(text("personal.npc.tooltip"))
            .setErrorSupplier(v -> v.strip().matches("[A-Za-z0-9_]{1,16}|[*]") ? Optional.empty()
                : Optional.of(text("personal.npc.error")))
            .setSaveConsumer(v -> form.npc = v.strip().toLowerCase(java.util.Locale.ROOT)).build());
        page.addEntry(entries.startEnumSelector(text("personal.provider"), Providers.class, saved.provider())
            .setDefaultValue(d.provider()).setTooltip(text("personal.provider.tooltip"))
            .setEnumNameProvider(v -> Component.literal(v.name()))
            .setSaveConsumer(v -> form.provider = v).build());
        page.addEntry(entries.startStrField(text("personal.url"), saved.url())
            .setDefaultValue(d.url()).setTooltip(text("personal.url.tooltip"))
            .setErrorSupplier(v -> {
                if (v.isBlank()) return Optional.empty();
                if (v.length() > 350) return Optional.of(text("too_long", 350));
                try {
                    Providers.validate(v.strip());
                    return Optional.empty();
                } catch (IllegalArgumentException e) {
                    return Optional.of(text("personal.url.error"));
                }
            })
            .setSaveConsumer(v -> form.url = v.strip()).build());
        string(page, entries, "personal.model", saved.model(), d.model(), 120, v -> form.model = v.strip());
        string(page, entries, "personal.personality", saved.personality(), d.personality(), 160, v -> form.personality = v);
        number(page, entries, "personal.tokensPerDay", saved.tokensPerDay(), d.tokensPerDay(), 100, 1_000_000,
            v -> form.tokens = v);
        builder.setSavingRunnable(() -> {
            String url = form.provider == Providers.CUSTOM ? form.url : form.provider.endpoint;
            try {
                new PersonalSettings(form.npc, form.provider, url, form.model, form.personality, form.tokens).save(file);
            } catch (IOException e) {
                LoggerFactory.getLogger(ClothScreens.class).warn("[autisnautics_npc] could not save {}", file, e);
            }
        });
        return builder.build();
    }

    private static void string(ConfigCategory page, ConfigEntryBuilder entries, String key, String value, String fallback,
                               int max, Consumer<String> save) {
        page.addEntry(entries.startStrField(text(key), value)
            .setDefaultValue(fallback).setTooltip(text(key + ".tooltip"))
            .setErrorSupplier(v -> v.length() > max ? Optional.of(text("too_long", max)) : Optional.empty())
            .setSaveConsumer(save).build());
    }

    private static void number(ConfigCategory page, ConfigEntryBuilder entries, String key, int value, int fallback,
                               int min, int max, Consumer<Integer> save) {
        page.addEntry(entries.startIntField(text(key), value)
            .setDefaultValue(fallback).setMin(min).setMax(max).setTooltip(text(key + ".tooltip"))
            .setSaveConsumer(save).build());
    }

    private static Component text(String key, Object... args) {
        return Component.translatable(LANG + key, args);
    }
}
