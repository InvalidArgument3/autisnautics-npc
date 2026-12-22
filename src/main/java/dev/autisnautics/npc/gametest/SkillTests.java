package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.skill.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import java.util.List;
import java.util.Map;

@PrefixGameTestTemplate(false)
public final class SkillTests {
    private static BotPlayer setup(GameTestHelper h) {
        NpcGameTests.lane(h, 1, 9, 4);
        return NpcGameTests.spawn(h, 3, 5, 3);
    }

    private static boolean move(BotPlayer bot, int dx, int dz) {
        BlockPos expected = bot.blockPosition().offset(dx, 0, dz);
        bot.move(MoverType.SELF, new Vec3(dx, 0, dz));
        return bot.blockPosition().equals(expected);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "skills")
    public static void skillDetour(GameTestHelper h) {
        var bot = setup(h);
        try {
            for (int y = 5; y <= 7; y++) h.setBlock(4, y, 3, Blocks.STONE);
            h.assertTrue(!move(bot, 1, 0), "baseline crossed wall");
            var history = new java.util.ArrayList<List<Integer>>();
            for (int dx : new int[]{-1,1,-1,1}) {
                h.assertTrue(move(bot, dx, 0), "sample movement failed");
                var pos = bot.blockPosition().subtract(h.absolutePos(BlockPos.ZERO));
                history.add(List.of(pos.getX(),pos.getY(),pos.getZ()));
            }
            var trace = new LifeTrace("navigate", history, "none", bot.getHealth(), "",
                    List.of("blocked"), Map.of(), false);
            System.out.println("Skill trace " + new com.google.gson.Gson().toJson(trace));
            Skill card = SkillRegistry.SHARED.select(trace).orElseThrow();
            h.assertTrue(card.execute(new Skill.Arena() {
                int x() { return bot.blockPosition().getX() - h.absolutePos(BlockPos.ZERO).getX(); }
                public boolean check(String key) {
                    return switch (key) {
                        case "stuck" -> trace.oscillations() > 0;
                        case "unsafe" -> !bot.isAlive();
                        case "safe" -> bot.isAlive();
                        case "arrived" -> x() == 7;
                        default -> false;
                    };
                }
                public boolean perform(String step) {
                    return switch (step) {
                        case "backoff" -> move(bot,-1,0);
                        case "detour" -> x() < 3 && move(bot,0,-1);
                        case "advance" -> {
                            for (int i = 0; x() < 7 && i < 7; i++) if (!move(bot,1,0)) break;
                            yield x() == 7;
                        }
                        default -> false;
                    };
                }
            }), "detour failed");
        } finally {
            NpcGameTests.done(bot);
        }
        h.succeed();
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "skills", timeoutTicks = 220)
    public static void skillRetreat(GameTestHelper h) {
        var first = setup(h);
        // A full-health distant idle bot skips ServerPlayer ticks, including spawn protection.
        first.setHealth(1);
        first.getFoodData().setFoodLevel(12);
        h.runAfterDelay(90, () -> encounter(h, first));
    }

    private static void encounter(GameTestHelper h, BotPlayer first) {
        first.getInventory().setItem(0, new ItemStack(Items.WOODEN_SWORD));
        first.setHealth(1);
        first.invulnerableTime = 0;
        var attacker = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4,5,3));
        boolean hit = attacker.doHurtTarget(first);
        h.assertTrue(!first.isAlive(), "baseline survived: hit=" + hit + " hp=" + first.getHealth()
                + " ticks=" + first.tickCount + " invulnerable=" + first.getAbilities().invulnerable);
        var trace = new LifeTrace("melee", List.of(List.of(3,5,3)), "wood", first.getHealth(),
                "zombie", List.of("hit"), Map.of(), false);
        System.out.println("Skill trace " + new com.google.gson.Gson().toJson(trace));
        attacker.discard();
        NpcGameTests.done(first);
        var bot = setup(h);
        bot.setHealth(1);
        bot.getFoodData().setFoodLevel(12);
        h.runAfterDelay(90, () -> replay(h, bot, trace));
    }

    private static void replay(GameTestHelper h, BotPlayer bot, LifeTrace trace) {
        bot.getInventory().setItem(0, new ItemStack(Items.WOODEN_SWORD));
        var supply = new ItemStack(Items.STONE_SWORD);
        var target = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(4,5,3));
        target.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        Skill card = SkillRegistry.SHARED.select(trace).orElseThrow();
        h.assertTrue(card.execute(new Skill.Arena() {
            boolean ready;
            boolean engaged;
            public boolean check(String key) {
                return switch (key) {
                    case "undergeared" -> trace.classify() == LifeTrace.Label.undergeared_melee;
                    case "unsafe" -> !bot.isAlive();
                    case "safe" -> bot.isAlive();
                    case "engaged" -> engaged;
                    default -> false;
                };
            }
            public boolean perform(String step) {
                return switch (step) {
                    case "retreat" -> {
                        ready = move(bot,-1,0);
                        if (bot.distanceTo(target) < 1.5) target.doHurtTarget(bot);
                        yield ready;
                    }
                    case "acquire" -> ready && bot.getInventory().add(supply);
                    case "equip" -> {
                        InventoryHelper.select(bot, InventoryHelper.bestWeapon(bot));
                        yield bot.getMainHandItem().is(Items.STONE_SWORD);
                    }
                    case "engage" -> {
                        if (!bot.getMainHandItem().is(Items.STONE_SWORD)) yield false;
                        bot.brain.accept(Order.attack(target.getUUID(), Order.stay(bot.blockPosition())));
                        yield engaged = true;
                    }
                    default -> false;
                };
            }
        }), "retreat failed");
        h.succeedWhen(() -> {
            h.assertTrue(bot.isAlive() && target.getLastHurtByMob() == bot, "no stone hit");
            NpcGameTests.done(bot);
        });
    }
}
