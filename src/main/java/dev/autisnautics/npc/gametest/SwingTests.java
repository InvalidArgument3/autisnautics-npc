package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotPlayer;
import net.bettercombat.api.CombatFlags;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class SwingTests {
    private static BotPlayer fighter(GameTestHelper h) {
        for (int x = 2; x <= 7; x++) for (int z = 1; z <= 5; z++) h.setBlock(x, 4, z, Blocks.STONE);
        BotPlayer bot = NpcGameTests.spawn(h, 3, 5, 3);
        bot.getInventory().setItem(12, new ItemStack(Items.IRON_SWORD));
        return bot;
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swings")
    public static void sweepsTwoZombies(GameTestHelper h) {
        BotPlayer bot = fighter(h);
        Zombie first = NpcGameTests.target(h, bot, 5);
        Zombie second = h.spawnWithNoFreeWill(EntityType.ZOMBIE, new BlockPos(5, 5, 4));
        second.setNoAi(true);
        second.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        int[] start = {-1};
        h.onEachTick(() -> {
            if (bot.brain.combat.busy() && start[0] < 0) start[0] = bot.tickCount;
            if (first.getLastHurtByMob() != bot) return;
            h.assertTrue(start[0] >= 0 && bot.tickCount - start[0] >= 3, "missing iron sword wind-up");
            h.assertTrue(second.getLastHurtByMob() == bot && second.getHealth() < 18, "no second full hit");
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swings")
    public static void sparesTheSheepBesideTheZombie(GameTestHelper h) {
        BotPlayer bot = fighter(h);
        Zombie zombie = NpcGameTests.target(h, bot, 5);
        var sheep = h.spawnWithNoFreeWill(EntityType.SHEEP, new BlockPos(5, 5, 4));
        h.succeedWhen(() -> {
            h.assertTrue(zombie.getLastHurtByMob() == bot, "zombie untouched");
            h.assertTrue(sheep.getHealth() == sheep.getMaxHealth(), "swept the sheep");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swings")
    public static void recoversBetweenSwingsWithoutFood(GameTestHelper h) {
        BotPlayer bot = fighter(h);
        bot.setHealth(5);
        bot.getFoodData().setFoodLevel(12);
        Zombie zombie = NpcGameTests.target(h, bot, 5);
        zombie.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        int[] firstHit = {-1};
        float[] health = {zombie.getHealth()};
        h.onEachTick(() -> {
            if (zombie.getHealth() >= health[0]) return;
            h.assertTrue(zombie.getLastHurtByMob() == bot, "unexpected damage");
            if (firstHit[0] == -1) {
                firstHit[0] = bot.tickCount;
                health[0] = zombie.getHealth();
                return;
            }
            h.assertTrue(bot.tickCount - firstHit[0] >= 15, "skipped recharge or wind-up");
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swings")
    public static void cancelsDisabledSwing(GameTestHelper h) {
        BotPlayer bot = fighter(h);
        Zombie zombie = NpcGameTests.target(h, bot, 5);
        boolean[] disabled = {false}, resumed = {false};
        h.onEachTick(() -> {
            if (disabled[0] || !bot.brain.combat.busy()) return;
            disabled[0] = true;
            CombatFlags.setAttacksDisabled(bot, true);
            h.runAfterDelay(20, () -> {
                h.assertFalse(bot.brain.combat.busy(), "still winding up");
                h.assertTrue(zombie.getHealth() == zombie.getMaxHealth(), "hit while disabled");
                CombatFlags.setAttacksDisabled(bot, false);
                resumed[0] = true;
            });
        });
        h.succeedWhen(() -> {
            h.assertTrue(resumed[0] && zombie.getLastHurtByMob() == bot, "never resumed");
            NpcGameTests.done(bot);
        });
    }
}
