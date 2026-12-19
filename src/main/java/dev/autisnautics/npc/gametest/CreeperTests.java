package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class CreeperTests {
    private CreeperTests() {}

    private static void floor(GameTestHelper h, int x0, int x1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = 1; z <= 5; z++) {
                h.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
            }
        }
    }

    private static int arrows(BotPlayer bot) {
        int n = 0;
        for (int i = 0; i < bot.getInventory().getContainerSize(); i++) {
            ItemStack s = bot.getInventory().getItem(i);
            if (s.is(Items.ARROW)) n += s.getCount();
        }
        return n;
    }

    @GameTest(template = "arena", timeoutTicks = 220, batch = "npc_roots_bow")
    public static void wildwoodBow(GameTestHelper h) { quiverShot(h,"roots:wildwood_quiver"); }

    @GameTest(template = "arena", timeoutTicks = 220, batch = "npc_supp_bow")
    public static void supplementariesBow(GameTestHelper h) { quiverShot(h,"supplementaries:quiver"); }

    private static void quiverShot(GameTestHelper h,String id) {
        var key = net.minecraft.resources.ResourceLocation.parse(id);
        if (!net.neoforged.fml.ModList.get().isLoaded(key.getNamespace())) { h.succeed(); return; }
        floor(h,1,21);
        var bot = NpcGameTests.spawn(h,3,2,3);
        var inv = bot.getInventory();
        inv.clearContent();
        var quiver = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(key);
        inv.add(new ItemStack(quiver));
        dev.autisnautics.npc.compat.Wearables.equip(bot,s -> s.is(quiver));
        inv.add(new ItemStack(Items.ARROW,24));
        h.assertTrue(dev.autisnautics.npc.compat.Packs.stow(bot,s -> s.is(Items.ARROW))==24 && arrows(bot)==0,"quiver load "+id);
        inv.add(new ItemStack(Items.BOW));
        var target = h.spawnWithNoFreeWill(EntityType.CREEPER,new BlockPos(18,2,3));
        target.setNoAi(true);
        bot.brain.accept(Order.attack(target.getUUID(),Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            int left = arrows(bot)+dev.autisnautics.npc.compat.Packs.contents(bot).stream()
                .filter(s -> s.is(Items.ARROW)).mapToInt(ItemStack::getCount).sum();
            h.assertTrue(target.getLastHurtByMob()==bot && bot.getMainHandItem().is(Items.BOW)
                && bot.distanceTo(target)>=7.5 && left>0 && left<24,id+" ammo="+left+" "+bot.brain.debugAction());
            target.discard();
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 200, batch = "npc_packed_bow")
    public static void shootsWithPackedBowAndArrows(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        floor(h, 1, 21);
        BotPlayer bot = NpcGameTests.spawn(h, 3, 2, 3);
        NpcGameTests.packGear(h, bot, new ItemStack(Items.BOW), new ItemStack(Items.ARROW, 24));
        Creeper creeper = h.spawnWithNoFreeWill(EntityType.CREEPER, new BlockPos(18, 2, 3));
        creeper.setNoAi(true);
        bot.brain.accept(Order.attack(creeper.getUUID(), Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(creeper.getLastHurtByMob() == bot && bot.getMainHandItem().is(Items.BOW), "no bow hit");
            h.assertTrue(arrows(bot) < 8 && bot.distanceTo(creeper) >= 7.5, "wrong ammo or range");
            h.assertTrue(dev.autisnautics.npc.compat.Packs.contents(bot).stream().filter(s -> s.is(Items.ARROW))
                .mapToInt(ItemStack::getCount).sum() == 16, "unpacked excess arrows");
            creeper.discard();
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 400, batch = "npc_creeper_bow")
    public static void bowShootsCreeperAtRange(GameTestHelper h) {
        floor(h, 1, 21);
        BotPlayer bot = NpcGameTests.spawn(h, 3, 2, 3);
        bot.getInventory().setItem(0, new ItemStack(Items.BOW));
        bot.getInventory().setItem(1, new ItemStack(Items.ARROW, 16));
        Creeper creeper = h.spawnWithNoFreeWill(EntityType.CREEPER, new BlockPos(18, 2, 3));
        creeper.setNoAi(true);
        bot.brain.accept(Order.attack(creeper.getUUID(), Order.stay(bot.blockPosition())));
        h.runAfterDelay(70, () -> {
            h.assertTrue(arrows(bot) < 16, "expected arrow shot");
            h.assertTrue(bot.distanceTo(creeper) >= 7.5, "bot walked too close: " + bot.distanceTo(creeper));
            creeper.discard();
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 220, batch = "npc_creeper_sword")
    public static void swordStrikesThenClearsBlastBeforeReturning(GameTestHelper h) {
        floor(h, 1, 23);
        BotPlayer bot = NpcGameTests.spawn(h, 10, 2, 3);
        bot.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
        Creeper creeper = h.spawnWithNoFreeWill(EntityType.CREEPER, new BlockPos(15, 2, 3));
        bot.brain.accept(Order.attack(creeper.getUUID(), Order.stay(bot.blockPosition())));
        class Fight { float health = creeper.getHealth(); int hits; double maxDistance; }
        Fight fight = new Fight();
        h.onEachTick(() -> {
            if (creeper.getHealth() < fight.health) {
                fight.health = creeper.getHealth();
                if (++fight.hits == 2) {
                    h.assertTrue(fight.maxDistance >= 7.9, "second hit without clearance: " + fight.maxDistance);
                    creeper.discard();
                    NpcGameTests.done(bot);
                    h.succeed();
                }
            }
            if (fight.hits == 1) fight.maxDistance = Math.max(fight.maxDistance, bot.distanceTo(creeper));
        });
    }

    @GameTest(template = "arena", timeoutTicks = 240, batch = "npc_creeper_live")
    public static void duelsAPursuingCreeper(GameTestHelper h) {
        floor(h, 1, 23);
        BotPlayer bot = NpcGameTests.spawn(h, 13, 2, 3);
        bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        Creeper creeper = h.spawn(EntityType.CREEPER, new BlockPos(19, 2, 3));
        creeper.setTarget(bot);
        bot.brain.accept(Order.attack(creeper.getUUID(), Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(creeper.getHealth() <= 0, "creeper survived or exploded, health=" + creeper.getHealth());
            h.assertTrue(bot.isAlive() && bot.getHealth() == bot.getMaxHealth(), "bot took damage");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", timeoutTicks = 90, batch = "npc_creeper_escape")
    public static void fleesAnIgnitedCreeperWhileFightingAnotherEnemy(GameTestHelper h) {
        floor(h, 1, 23);
        BotPlayer bot = NpcGameTests.spawn(h, 12, 2, 3);
        bot.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
        bot.getInventory().setItem(1, new ItemStack(Items.SHIELD));
        var enemy = h.spawnWithNoFreeWill(EntityType.HUSK, new BlockPos(18, 2, 3));
        bot.brain.accept(Order.attack(enemy.getUUID(), Order.stay(bot.blockPosition())));
        Creeper bomb = h.spawnWithNoFreeWill(EntityType.CREEPER, new BlockPos(14, 2, 3));
        bomb.ignite();
        h.runAfterDelay(27, () -> {
            double distance = bot.distanceTo(bomb);
            bomb.discard();
            enemy.discard();
            NpcGameTests.done(bot);
            h.assertTrue(distance > 6.0, "still in blast radius before detonation: " + distance);
            h.succeed();
        });
    }

    @GameTest(template = "arena", timeoutTicks = 80, batch = "npc_creeper_swell")
    public static void swellingCreeperMakesSwordBotBackAway(GameTestHelper h) {
        floor(h, 1, 21);
        BotPlayer bot = NpcGameTests.spawn(h, 12, 2, 3);
        bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND_SWORD));
        Creeper creeper = h.spawnWithNoFreeWill(EntityType.CREEPER, new BlockPos(14, 2, 3));
        creeper.setSwellDir(1);
        double startDist = bot.distanceTo(creeper);
        bot.brain.accept(Order.attack(creeper.getUUID(), Order.stay(bot.blockPosition())));
        h.runAfterDelay(15, () -> {
            double dist = bot.distanceTo(creeper);
            h.assertTrue(dist > startDist + 0.5, "bot did not back away from swelling creeper: start=" + startDist + " now=" + dist);
            NpcGameTests.done(bot);
            h.succeed();
        });
    }
}
