package dev.autisnautics.npc.skill;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SkillExperimentTest {
    @TempDir Path dir;
    static final Gson JSON = new Gson();
    static final Skill COMBAT = new Skill("combat",1,"candidate","undergeared",
            List.of(Map.of("guard","safe"), Map.of("sequence",List.of("retreat","acquire","equip","engage"))),
            "unsafe","engaged");
    static final Skill PATH = new Skill("path",1,"candidate","stuck",
            List.of("backoff","detour","advance"),"unsafe","arrived");

    /** Scripted melee exchange and one-lane wall. Seed varies zombie HP and goal distance. */
    static class Trial implements Skill.Arena {
        final int seed;
        final boolean combat;
        int hp = 20, x = 3, z = 3, cost, ticks;
        boolean stone, equipped, won;
        final List<String> actions = new ArrayList<>();
        final List<List<Integer>> positions = new ArrayList<>();

        Trial(boolean combat, int seed) {
            this.combat = combat;
            this.seed = seed;
            if (combat) positions.add(List.of(x,5,z));
            else for (int i : new int[]{2,3,2,3}) positions.add(List.of(i,5,z));
        }

        public boolean check(String key) {
            return switch (key) {
                case "unsafe" -> hp <= 0 || ticks > 8 || x < 1 || z < 2;
                case "safe" -> hp > 0;
                case "undergeared" -> combat && !equipped;
                case "stuck" -> !combat && trace().oscillations() > 0;
                case "engaged" -> won;
                case "arrived" -> x == 7 + seed;
                default -> false;
            };
        }

        public boolean perform(String step) {
            ticks++;
            boolean ok = switch (step) {
                case "retreat", "backoff" -> --x >= 1;
                case "acquire" -> {
                    if (x != 2 || stone) yield false;
                    cost++;
                    yield stone = true;
                }
                case "equip" -> equipped = stone;
                case "engage" -> {
                    int enemy = 20 + seed;
                    while (enemy > 0 && hp > 0) {
                        enemy -= equipped ? 5 : 4;
                        if (enemy > 0) hp -= 5;
                    }
                    yield won = hp > 0;
                }
                case "detour" -> x < 3 && --z >= 2;
                case "advance" -> {
                    if (z == 3) yield false;
                    x = 7 + seed;
                    yield true;
                }
                default -> false;
            };
            actions.add(ok ? step : combat ? "failed" : "blocked");
            if (ok) positions.add(List.of(x,5,z));
            return ok;
        }

        LifeTrace trace() {
            return new LifeTrace(combat ? "melee" : "navigate", positions,
                    combat ? equipped ? "stone" : "wood" : "none", hp, hp <= 0 ? "zombie" : "",
                    actions, stone ? Map.of("stone_sword",1) : Map.of(), false);
        }
    }

    static LifeTrace baseline(boolean combat, int seed) {
        Trial trial = new Trial(combat,seed);
        assertFalse(trial.perform(combat ? "engage" : "advance"));
        return trial.trace();
    }

    static boolean gate(Skill card) {
        boolean combat = card.id().equals("combat");
        for (int seed : combat ? new int[]{0,-1,-2} : new int[]{0,1,2}) {
            baseline(combat,seed);
            Trial t = new Trial(combat,seed);
            if (!card.trial(t) || t.cost > 1 || t.ticks > (combat ? 4 : 3)
                    || card.trial(new Trial(!combat,seed))) return false;
        }
        return true;
    }

    @Test void lifecycle() throws Exception {
        assertFalse(new SkillRegistry(null).promote(COMBAT, SkillExperimentTest::gate));
        for (Skill template : List.of(COMBAT,PATH)) {
            boolean combat = template == COMBAT;
            String file = dir.resolve(template.id()).toString();
            var writer = new SkillRegistry(file);
            var reader = new SkillRegistry(file);
            var trace = baseline(combat,0);
            Skill bad = new Skill(template.id(),1,"candidate",template.preconditions(),
                    List.of(combat ? "engage" : "advance"),"unsafe",template.postconditions());
            assertFalse(writer.promote(bad,SkillExperimentTest::gate));
            assertFalse(template.execute(new Trial(combat,0)));
            assertTrue(writer.promote(template,SkillExperimentTest::gate));
            assertTrue(reader.reload());
            Skill verified = reader.active(template.id()).orElseThrow();
            var label = combat ? LifeTrace.Label.undergeared_melee : LifeTrace.Label.oscillating_path;
            assertEquals(label,trace.classify());
            var selected = trace.route(Map.of(label,verified), t -> fail("inference")).orElseThrow();
            assertTrue(selected.execute(new Trial(combat,0)));
            assertFalse(writer.promote(template,SkillExperimentTest::gate));
            var v2 = Skill.parse(JSON.toJson(template).replace("\"version\":1","\"version\":2"));
            assertTrue(writer.promote(v2,SkillExperimentTest::gate));
            assertEquals(2,new SkillRegistry(file).active(template.id()).orElseThrow().version());
            assertTrue(writer.rollback(template.id()));
            assertEquals(verified,new SkillRegistry(file).active(template.id()).orElseThrow());
            assertTrue(writer.rollback(template.id()));
            assertTrue(new SkillRegistry(file).active(template.id()).isEmpty());
            baseline(combat,0);
            Files.writeString(Path.of(file),"{");
            assertFalse(reader.reload());
            assertEquals(verified,reader.active(template.id()).orElseThrow());
        }
    }

    @Test void strictAndReactive() {
        String card = JSON.toJson(PATH);
        for (String bad : List.of(card+"{}",card.replace("{","{\"id\":\"path\","),
                card.replace("{","{\"command\":\"run\","),card.replace("advance","exec"),
                card.replace(":1,",":1.0,"),card.replace("unsafe","ignore")," ".repeat(1025)))
            assertThrows(IllegalArgumentException.class, () -> Skill.parse(bad));
        Skill selector = Skill.parse(card.replace("\"backoff\"","{\"fallback\":[\"advance\",\"backoff\"]}"));
        assertTrue(selector.trial(new Trial(false,0)));
        var unsafe = new Trial(false,0);
        unsafe.hp = 0;
        assertFalse(selector.trial(unsafe));
        assertEquals(0,unsafe.ticks);
        LifeTrace blocked = new LifeTrace("navigate",List.of(),"none",20,"",List.of("blocked"),Map.of(),false);
        assertFalse(blocked.choose().guard().safeToRun());
        assertTrue(blocked.route(Map.of(),t -> "invalid").isEmpty());
        assertEquals(PATH,blocked.route(Map.of(),t -> card).orElseThrow());
        var gap = new LifeTrace("navigate",List.of(),"none",20,"",List.of("blocked"),Map.of(),true);
        assertEquals(LifeTrace.Label.unknown,gap.classify());
        assertTrue(gap.route(Map.of(),t -> fail("missing primitive")).isEmpty());
        assertEquals(0,baseline(false,0).retrieve(Map.of()).score().confidence());
    }

    private static void measure(LifeTrace trace, Skill winner) {
        boolean combat = winner.id().equals("combat");
        var templates = Map.of(trace.classify(),winner);
        var control = new Skill(winner.id(),1,"candidate",winner.preconditions(),
                List.of(combat ? "engage" : "advance"),"unsafe",winner.postconditions());
        for (int i=0; i<3; i++) {
            int seed = combat ? -i : i;
            for (String mode : List.of("baseline","skill","negative")) {
                Trial trial = new Trial(combat,seed);
                boolean ok = switch (mode) {
                    case "baseline" -> trial.perform(combat ? "engage" : "advance");
                    case "skill" -> winner.execute(trial);
                    default -> control.trial(trial);
                };
                assertEquals(mode.equals("skill"),ok);
                System.out.println(winner.id()+" "+mode+" seed="+seed+" success="+ok+" actions="+trial.ticks
                        +" cost="+trial.cost+" oscillations="+trial.trace().oscillations()+" "+JSON.toJson(trial.trace()));
            }
        }
        long[] samples = new long[1000];
        for (int i=-1000; i<samples.length; i++) {
            long start = System.nanoTime();
            var selected = trace.route(templates,t -> fail("inference"));
            long elapsed = System.nanoTime()-start;
            assertEquals(winner,selected.orElseThrow());
            if (i>=0) samples[i] = elapsed;
        }
        Arrays.sort(samples);
        System.out.println(winner.id()+" route ns median="+samples[499]+" p95="+samples[949]);
    }

    @Test void evidence() throws Exception {
        String folder = System.getProperty("skillEvidence");
        if (folder == null) return;
        Path out = Path.of(folder);
        Files.createDirectories(out);
        System.out.println("JVM "+Runtime.version());
        LifeTrace trace = baseline(false,0);
        Files.writeString(out.resolve("trace.json"),JSON.toJson(trace));
        Path file = dir.resolve("active.jsonl");
        var registry = new SkillRegistry(file.toString());
        LifeTrace death = baseline(true,0);
        var proposals = Map.of(LifeTrace.Label.undergeared_melee,COMBAT);
        assertTrue(registry.promote(proposals.get(death.choose().label()),SkillExperimentTest::gate));
        try (var files = Files.list(out)) {
            for (Path f : files.sorted().filter(p -> p.getFileName().toString().matches("model-[0-9]+.json")).toList()) {
                JsonObject row = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
                assertEquals(JSON.toJsonTree(trace),row.get("trace"));
                var candidate = trace.route(Map.of(), t -> row.get("proposal").getAsString());
                boolean valid = candidate.isPresent() && candidate.get().version() == 1
                        && candidate.get().steps().stream().allMatch(String.class::isInstance);
                boolean passed = valid && gate(candidate.get());
                System.out.println(f.getFileName()+" valid="+valid+" passed="+passed);
                if (passed && registry.active("path").isEmpty())
                    assertTrue(registry.promote(candidate.get(),SkillExperimentTest::gate));
            }
        }
        if (registry.active("path").isEmpty()) assertTrue(registry.promote(PATH,SkillExperimentTest::gate));
        Files.copy(file,out.resolve("active.jsonl"),StandardCopyOption.REPLACE_EXISTING);
        for (var t : List.of(death,trace)) {
            var card = registry.select(t).orElseThrow();
            measure(t,card);
            var memory = Map.of("failure",t.choose(),"lesson",t == death ? "zombie: retreat before resupply" :
                    "wall: make turning clearance","winner",card);
            Files.writeString(out.resolve(card.id()+".json"),JSON.toJson(memory));
            var saved = JsonParser.parseString(Files.readString(out.resolve(card.id()+".json"))).getAsJsonObject();
            var retrieved = Skill.parse(saved.get("winner").toString());
            assertEquals(card,t.route(Map.of(t.classify(),retrieved), ignored -> fail("inference")).orElseThrow());
            System.out.println(JSON.toJson(memory));
        }
    }
}
