package dev.autisnautics.npc.skill;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Coordinates Path 2: event-triggered Tier 2 proposal when Tier 0 records a {@link LifeTrace}
 * failure and Tier 1 ({@link LifeTrace.Choice}) returns {@code unknown} or confidence below threshold.
 * Zero LLM calls happen when a verified skill matches or when Tier 2 is disabled.
 */
public final class Tier2Router {
    private static final Logger LOG = LoggerFactory.getLogger(Tier2Router.class);
    public static final double DEFAULT_THRESHOLD = 0.8;

    public enum Status {
        TIER1_MATCH,
        DISABLED,
        PROMOTED,
        PRIMITIVE_GAP,
        REJECTED
    }

    public record Outcome(Status status, @Nullable Skill skill, @Nullable Tier2Proposal.PrimitiveGap gap,
                          @Nullable String reason) {
    }

    private Tier2Router() {
    }

    public static Outcome handle(LifeTrace trace, Map<LifeTrace.Label, Skill> templates,
                                 SkillRegistry registry, Predicate<Skill> gate,
                                 @Nullable Function<LifeTrace, String> tier2Invoker) {
        return handle(trace, templates, registry, gate, tier2Invoker, DEFAULT_THRESHOLD);
    }

    public static Outcome handle(LifeTrace trace, Map<LifeTrace.Label, Skill> templates,
                                 SkillRegistry registry, Predicate<Skill> gate,
                                 @Nullable Function<LifeTrace, String> tier2Invoker, double threshold) {
        return handle(trace, templates, registry, gate, tier2Invoker, threshold, () -> {}, () -> {});
    }

    public static Outcome handle(LifeTrace trace, Map<LifeTrace.Label, Skill> templates,
                                 SkillRegistry registry, Predicate<Skill> gate,
                                 @Nullable Function<LifeTrace, String> tier2Invoker, double threshold,
                                 Runnable onThinkingStart, Runnable onThinkingEnd) {
        LifeTrace.Choice choice = trace.retrieve(templates);
        if (choice.guard().safeToRun() && choice.score().confidence() >= threshold) {
            return new Outcome(Status.TIER1_MATCH, templates.get(choice.label()), null, null);
        }
        if (tier2Invoker == null) {
            return new Outcome(Status.DISABLED, null, null, "tier2 disabled");
        }
        String raw;
        onThinkingStart.run();
        try {
            raw = tier2Invoker.apply(trace);
        } catch (RuntimeException e) {
            LOG.warn("[autisnautics_npc] tier2 invocation failed: {}", e.getMessage());
            return new Outcome(Status.REJECTED, null, null, "invocation failed: " + e.getMessage());
        } finally {
            onThinkingEnd.run();
        }
        Tier2Proposal proposal;
        try {
            proposal = Tier2Proposal.parse(raw);
        } catch (IllegalArgumentException e) {
            LOG.warn("[autisnautics_npc] tier2 proposal rejected: {}", e.getMessage());
            return new Outcome(Status.REJECTED, null, null, e.getMessage());
        }
        return switch (proposal) {
            case Tier2Proposal.NewSkill ns -> promote(registry, ns.skill(), gate, "new_skill");
            case Tier2Proposal.PatchSkill ps -> {
                Optional<Skill> current = registry.active(ps.targetId());
                if (current.isEmpty() || current.get().version() != ps.fromVersion()) {
                    String why = "patch_skill version mismatch for " + ps.targetId();
                    LOG.warn("[autisnautics_npc] {}", why);
                    yield new Outcome(Status.REJECTED, null, null, why);
                }
                yield promote(registry, ps.skill(), gate, "patch_skill");
            }
            case Tier2Proposal.PrimitiveGap gap -> {
                LOG.info("[autisnautics_npc] tier2 primitive_gap: {} ({})", gap.primitive(), gap.reason());
                yield new Outcome(Status.PRIMITIVE_GAP, null, gap, null);
            }
        };
    }

    private static Outcome promote(SkillRegistry registry, Skill skill, Predicate<Skill> gate, String kind) {
        try {
            if (registry.promote(skill, gate)) {
                return new Outcome(Status.PROMOTED, skill, null, null);
            }
            String why = kind + " rejected by validation gate or version check";
            LOG.warn("[autisnautics_npc] {}", why);
            return new Outcome(Status.REJECTED, null, null, why);
        } catch (IOException e) {
            String why = kind + " promotion IO error: " + e.getMessage();
            LOG.warn("[autisnautics_npc] {}", why);
            return new Outcome(Status.REJECTED, null, null, why);
        }
    }
}
