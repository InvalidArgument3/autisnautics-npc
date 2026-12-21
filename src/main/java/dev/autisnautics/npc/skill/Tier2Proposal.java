package dev.autisnautics.npc.skill;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.annotation.Nullable;
import java.util.Set;

/**
 * Path 2 — Strict tagged union for Tier 2 failure proposals.
 * Only 3 outcomes are allowed:
 * <ol>
 *   <li>{@code new_skill}: declarative Behavior-Tree JSON skill (status=candidate)</li>
 *   <li>{@code patch_skill}: bounded version bump patch to an existing declarative skill</li>
 *   <li>{@code primitive_gap}: structured report naming a missing low-level primitive hook</li>
 * </ol>
 * Free-form Java or KubeJS code is never accepted.
 */
public sealed interface Tier2Proposal permits Tier2Proposal.NewSkill, Tier2Proposal.PatchSkill, Tier2Proposal.PrimitiveGap {
    int MAX_BYTES = 2048;

    record NewSkill(Skill skill) implements Tier2Proposal {
    }

    record PatchSkill(String targetId, int fromVersion, Skill skill) implements Tier2Proposal {
    }

    record PrimitiveGap(String primitive, String reason) implements Tier2Proposal {
    }

    static Tier2Proposal parse(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_BYTES) {
            throw new IllegalArgumentException("Proposal empty or exceeds size limit");
        }
        JsonElement el;
        try {
            el = JsonParser.parseString(raw);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Malformed proposal JSON", e);
        }
        if (!el.isJsonObject()) throw new IllegalArgumentException("Proposal must be a JSON object");
        JsonObject obj = el.getAsJsonObject();
        String kind = reqString(obj, "kind");
        return switch (kind) {
            case "new_skill" -> {
                checkKeys(obj, Set.of("kind", "skill"));
                Skill skill = parseSkillField(obj);
                if (!"candidate".equals(skill.status())) {
                    throw new IllegalArgumentException("new_skill must have status=candidate");
                }
                yield new NewSkill(skill);
            }
            case "patch_skill" -> {
                checkKeys(obj, Set.of("kind", "targetId", "fromVersion", "skill"));
                String targetId = reqString(obj, "targetId");
                int fromVersion = reqInt(obj, "fromVersion");
                if (fromVersion < 1) throw new IllegalArgumentException("fromVersion must be >= 1");
                Skill skill = parseSkillField(obj);
                if (!"candidate".equals(skill.status())) {
                    throw new IllegalArgumentException("patch_skill must have status=candidate");
                }
                if (!skill.id().equals(targetId) || skill.version() != fromVersion + 1) {
                    throw new IllegalArgumentException("patch_skill must match targetId and bump version by 1");
                }
                yield new PatchSkill(targetId, fromVersion, skill);
            }
            case "primitive_gap" -> {
                checkKeys(obj, Set.of("kind", "primitive", "reason"));
                String primitive = reqString(obj, "primitive");
                String reason = reqString(obj, "reason");
                if (primitive.length() > 64 || !primitive.matches("[a-zA-Z0-9_.-]+")) {
                    throw new IllegalArgumentException("Invalid primitive name");
                }
                if (reason.length() > 240) {
                    throw new IllegalArgumentException("primitive_gap reason too long");
                }
                yield new PrimitiveGap(primitive, reason);
            }
            default -> throw new IllegalArgumentException("Disallowed proposal kind: " + kind);
        };
    }

    private static Skill parseSkillField(JsonObject obj) {
        JsonElement s = obj.get("skill");
        if (s == null || !s.isJsonObject()) throw new IllegalArgumentException("skill must be a JSON object");
        return Skill.parse(s.toString());
    }

    private static void checkKeys(JsonObject obj, Set<String> allowed) {
        if (!obj.keySet().equals(allowed)) {
            throw new IllegalArgumentException("Proposal keys must be exactly " + allowed);
        }
    }

    private static String reqString(JsonObject obj, String key) {
        @Nullable JsonElement e = obj.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        String val = e.getAsString();
        if (val.isBlank()) throw new IllegalArgumentException(key + " must not be blank");
        return val;
    }

    private static int reqInt(JsonObject obj, String key) {
        @Nullable JsonElement e = obj.get(key);
        if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        double d = e.getAsDouble();
        if (Math.floor(d) != d || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(key + " must be a whole integer");
        }
        return (int) d;
    }
}
