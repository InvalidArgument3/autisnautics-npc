package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.sweenus.simplyswords.api.AwakeningApi;

@PrefixGameTestTemplate(false)
public final class SwordAbilityTests {
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swords")
    public static void awakenedStormsEdge(GameTestHelper h) {
        fight(h, "storms_edge", true);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swords")
    public static void dormantStormsEdge(GameTestHelper h) {
        fight(h, "storms_edge", false);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 100, batch = "npc_swords")
    public static void holdsAndReleasesStormbringer(GameTestHelper h) {
        fight(h, "stormbringer", true);
    }

    private static void fight(GameTestHelper h, String name, boolean awaken) {
        for (int x = 2; x <= 7; x++) for (int z = 1; z <= 5; z++) h.setBlock(x, 4, z, Blocks.STONE);
        var bot = NpcGameTests.spawn(h, 3, 5, 3);
        var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse("simplyswords:" + name)).orElseThrow();
        var stack = awaken ? AwakeningApi.initializeFullyAwakened(new ItemStack(item))
                : AwakeningApi.initializeNaturalDrop(new ItemStack(item));
        h.assertTrue(AwakeningApi.isAbilityUnlocked(stack) == awaken, "unexpected awakening state");
        bot.getInventory().setItem(0, stack);
        var zombie = NpcGameTests.target(h, bot, 5);
        zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
        zombie.setHealth(200);
        if (name.equals("stormbringer")) {
            int[] start = {-1};
            h.onEachTick(() -> {
                if (bot.isUsingItem()) {
                    h.assertTrue(bot.brain.combat.busy(), "held weapon did not lock combat");
                    if (start[0] < 0) start[0] = bot.tickCount;
                } else if (start[0] >= 0 && !bot.brain.combat.busy()) {
                    int elapsed = bot.tickCount - start[0];
                    h.assertTrue(elapsed == Math.min(stack.getUseDuration(bot), 60), "held for " + elapsed);
                    NpcGameTests.done(bot);
                    h.succeed();
                }
            });
            return;
        }
        h.onEachTick(() -> {
            boolean cooldown = bot.getCooldowns().isOnCooldown(item);
            if (!awaken) h.assertTrue(!cooldown, "dormant ability fired");
            if (awaken ? !cooldown : zombie.getLastHurtByMob() != bot || zombie.getHealth() >= 200) return;
            NpcGameTests.done(bot);
            h.succeed();
        });
    }
}
