package dev.autisnautics.npc.skill;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Last samples in arena-relative block coordinates. No names, IDs or chat. */
public record LifeTrace(String goal, List<List<Integer>> positions, String weapon, float health,
                        String death, List<String> actions, Map<String,Integer> delta, boolean missing) {
    public LifeTrace {
        positions = positions.stream().skip(Math.max(0, positions.size() - 16)).map(List::copyOf).toList();
        actions = List.copyOf(actions);
        delta = Map.copyOf(delta);
    }

    public int oscillations() {
        int count = 0;
        for (int i = 3; i < positions.size(); i++) {
            if (positions.get(i).equals(positions.get(i-2))
                    && positions.get(i-1).equals(positions.get(i-3))
                    && !positions.get(i).equals(positions.get(i-1))) count++;
        }
        return count;
    }

    public enum Label { undergeared_melee, oscillating_path, blocked_path, unknown }

    public Label classify() {
        if (missing) return Label.unknown;
        if (goal.equals("melee") && health <= 0 && death.equals("zombie")
                && (weapon.equals("wood") || weapon.equals("none"))) return Label.undergeared_melee;
        if (goal.equals("navigate")) {
            if (oscillations() > 0) return Label.oscillating_path;
            if (actions.contains("blocked")) return Label.blocked_path;
        }
        return Label.unknown;
    }

    public record Score(double confidence) {}
    public record Noul(boolean safeToRun) {}
    public record Choice(Label label, Score score, Noul guard) {}

    /** Retrieval confidence is zero when classification has no usable library entry. */
    public Choice retrieve(Map<Label,Skill> templates) {
        Choice choice = choose();
        Skill match = templates.get(choice.label());
        if (match == null || !match.status().equals("verified")
                || !match.id().equals(choice.label() == Label.undergeared_melee ? "combat" : "path"))
            return new Choice(choice.label(), new Score(0), new Noul(false));
        return choice;
    }

    public Choice choose() {
        Label label = classify();
        double confidence = switch (label) {
            case undergeared_melee, oscillating_path -> 1;
            case blocked_path -> 0.5;
            case unknown -> 0;
        };
        return new Choice(label, new Score(confidence), new Noul(!missing && confidence >= 0.8));
    }

    /** Offline proposal only. An absent template gives zero retrieval confidence. */
    public Optional<Skill> route(Map<Label, Skill> templates, Function<LifeTrace,String> fallback) {
        Choice choice = retrieve(templates);
        Label label = choice.label();
        Skill match = templates.get(label);
        if (choice.guard().safeToRun()) return Optional.of(match);
        if (missing || !goal.equals("navigate")) return Optional.empty();
        try {
            Skill proposal = Skill.parse(fallback.apply(this));
            if (proposal.id().equals("path") && proposal.status().equals("candidate"))
                return Optional.of(proposal);
        } catch (RuntimeException ignored) {
            // Invalid or unavailable inference leaves the baseline intact.
        }
        return Optional.empty();
    }
}
