package dev.autisnautics.npc.skill;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/** One trusted local writer. Each immutable snapshot is a bounded JSON Lines history. */
public final class SkillRegistry {
    public static final SkillRegistry SHARED = new SkillRegistry(
            System.getProperty("autisnautics_npc.skills"));
    private final Path path;
    private List<Skill> history = List.of();

    public SkillRegistry(String file) {
        path = file == null || file.isBlank() ? null : Path.of(file).toAbsolutePath();
        reload();
    }

    /** Explicit hot reload between attempts. In-flight actions keep their old card. */
    public synchronized boolean reload() {
        if (path == null) return false;
        try {
            if (Files.notExists(path)) {
                history = List.of();
                return true;
            }
            byte[] data;
            try (var in = Files.newInputStream(path)) {
                data = in.readNBytes(65537);
            }
            if (data.length > 65536) return false;
            List<Skill> next = new ArrayList<>();
            for (String line : new String(data, StandardCharsets.UTF_8).lines().toList()) {
                Skill card = Skill.parse(line);
                if (!card.status().equals("verified") || card.version() != 1 + next.stream()
                        .filter(s -> s.id().equals(card.id())).count()) return false;
                next.add(card);
            }
            if (next.isEmpty()) return false;
            history = List.copyOf(next);
            return true;
        } catch (IOException | RuntimeException bad) {
            return false;
        }
    }

    public synchronized Optional<Skill> active(String id) {
        return history.reversed().stream().filter(s -> s.id().equals(id)).findFirst();
    }

    /** Runtime boundary. One bounded reload per failure event, never per movement tick. */
    public synchronized Optional<Skill> select(LifeTrace trace) {
        reload();
        var templates = new EnumMap<LifeTrace.Label,Skill>(LifeTrace.Label.class);
        active("combat").ifPresent(s -> templates.put(LifeTrace.Label.undergeared_melee,s));
        active("path").ifPresent(s -> templates.put(LifeTrace.Label.oscillating_path,s));
        LifeTrace.Choice choice = trace.retrieve(templates);
        return choice.guard().safeToRun() ? Optional.of(templates.get(choice.label())) : Optional.empty();
    }

    /** Only trusted offline evaluation supplies the isolated scenario gate. */
    public synchronized boolean promote(Skill s, Predicate<Skill> gate) throws IOException {
        if (path == null || !s.status().equals("candidate")
                || s.version() != active(s.id()).map(Skill::version).orElse(0) + 1 || !gate.test(s)) return false;
        List<Skill> next = new ArrayList<>(history);
        next.add(new Skill(s.id(), s.version(), "verified", s.preconditions(), s.steps(),
                s.abort_if(), s.postconditions()));
        save(next);
        return true;
    }

    public synchronized boolean rollback(String id) throws IOException {
        var current = active(id);
        if (current.isEmpty()) return false;
        List<Skill> next = new ArrayList<>(history);
        next.remove(current.get());
        save(next);
        return true;
    }

    private void save(List<Skill> next) throws IOException {
        if (next.isEmpty()) Files.deleteIfExists(path);
        else {
            Gson gson = new Gson();
            StringBuilder data = new StringBuilder();
            for (Skill card : next) data.append(gson.toJson(card)).append('\n');
            if (data.length() > 65536) throw new IOException("Registry full");
            Files.createDirectories(path.getParent());
            Path tmp = Files.createTempFile(path.getParent(), "skills", ".tmp");
            try {
                Files.writeString(tmp, data);
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        history = List.copyOf(next);
    }
}
