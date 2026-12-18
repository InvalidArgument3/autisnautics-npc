package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.compat.Packs;
import io.redspace.irons_artifice.item.BulletContainerItem;
import dev.autisnautics.npc.bot.BotPlayer;
import io.redspace.irons_artifice.item.GunItem;
import io.redspace.irons_artifice.registry.ItemRegistry;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class GunTests {
    private static BotPlayer equipped(GameTestHelper h) {
        NpcGameTests.pit(h);
        BotPlayer bot = NpcGameTests.spawn(h, 3, 5, 3);
        bot.getInventory().setItem(10, new ItemStack(ItemRegistry.BLACKPOWDER_REVOLVER.get()));
        bot.getInventory().setItem(11, new ItemStack(ItemRegistry.BULLET.get(), 32));
        return bot;
    }

    private static Zombie target(GameTestHelper h, BotPlayer bot) {
        Zombie zombie = NpcGameTests.target(h, bot, 15);
        zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
        zombie.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(1);
        zombie.setHealth(200);
        return zombie;
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 300, batch = "npc_artifice")
    public static void shootsAndReloads(GameTestHelper h) {
        BotPlayer bot = equipped(h);
        var zombie = target(h, bot);
        h.succeedWhen(() -> {
            h.assertTrue(zombie.getHealth() < 120, "remaining health " + zombie.getHealth());
            h.assertTrue(bot.getInventory().countItem(ItemRegistry.BULLET.get()) <= 26, "inventory unchanged");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 360, batch = "npc_gun_fallback")
    public static void emptyRevolverFallback(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        NpcGameTests.pit(h);
        var bot = NpcGameTests.spawn(h,3,5,3);
        var gun = ItemRegistry.BLACKPOWDER_REVOLVER.get();
        var empty = new ItemStack(gun);
        GunItem.setMagazine(empty,io.redspace.irons_artifice.item.MagazineContents.EMPTY);
        NpcGameTests.packGear(h,bot,empty,new ItemStack(Items.BOW),new ItemStack(Items.ARROW,24));
        var zombie = target(h,bot);
        h.succeedWhen(() -> {
            h.assertTrue(zombie.getLastHurtByMob()==bot && bot.getMainHandItem().is(Items.BOW),"no fallback hit");
            h.assertTrue(Packs.contents(bot).stream().anyMatch(s -> s.is(gun))
                    && bot.getInventory().countItem(gun)==0,"unpacked empty gun "+Packs.contents(bot)+" inv="+bot.getInventory().items.stream().filter(s -> !s.isEmpty()).toList());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 450, batch = "npc_gun_pack")
    public static void packedRevolver(GameTestHelper h) { packed(h,false); }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 450, batch = "npc_gun_box")
    public static void packedBulletBox(GameTestHelper h) { packed(h,true); }

    private static void packed(GameTestHelper h,boolean box) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var bot = equipped(h);
        var inv = bot.getInventory();
        var registry = net.minecraft.core.registries.BuiltInRegistries.ITEM;
        var pack = registry.get(net.minecraft.resources.ResourceLocation.parse("sophisticatedbackpacks:backpack"));
        inv.items.clear();
        inv.add(new ItemStack(pack));
        var gun = ItemRegistry.BLACKPOWDER_REVOLVER.get();
        var bullet = ItemRegistry.BULLET.get();
        var revolver = new ItemStack(gun);
        GunItem.setMagazine(revolver,io.redspace.irons_artifice.item.MagazineContents.EMPTY);
        inv.add(revolver);
        var ammo = new ItemStack(bullet,32);
        if (box) {
            inv.add(new ItemStack(registry.get(net.minecraft.resources.ResourceLocation.parse("irons_artifice:bullet_box"))));
            h.assertTrue(BulletContainerItem.storeInPouches(inv,ammo)==32,"fill bullet box");
        } else inv.add(ammo);
        h.assertTrue(Packs.stow(bot,s -> s.is(gun) || s.is(bullet) || s.getItem() instanceof BulletContainerItem)
                ==(box ? 2 : 33),"stow gun and ammunition");
        h.assertTrue(Packs.contents(bot).stream().anyMatch(s -> s.is(gun) && GunItem.getMagazine(s).isEmpty()),"expected empty revolver");
        var zombie = target(h,bot);
        h.succeedWhen(() -> {
            var held = inv.items.stream().filter(s -> s.is(gun)).findFirst().orElse(ItemStack.EMPTY);
            int left = inv.countItem(bullet) + inv.items.stream().filter(s -> s.getItem() instanceof BulletContainerItem)
                    .mapToInt(BulletContainerItem::count).sum() + Packs.contents(bot).stream()
                    .filter(s -> s.is(bullet)).mapToInt(ItemStack::getCount).sum();
            h.assertTrue(!held.isEmpty() && zombie.getHealth()<120 && left>0 && left<=20,
                    "health "+zombie.getHealth()+" remaining "+left+" "+bot.brain.debugAction());
            h.assertTrue(inv.countItem(gun)==1 && (box ? Packs.contents(bot).isEmpty()
                    : Packs.contents(bot).stream().allMatch(s -> s.is(bullet))),"lost or duplicated gun");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", timeoutTicks = 300, batch = "npc_artifice_hand")
    public static void keepsTheGunInHandWhileReloading(GameTestHelper h) {
        BotPlayer bot = equipped(h);
        bot.getInventory().setItem(1, new ItemStack(Items.IRON_SWORD));
        var zombie = target(h, bot);
        ItemStack gun = bot.getInventory().getItem(10);
        boolean[] started = {false};
        h.onEachTick(() -> {
            if (!started[0]) {
                if (!GunItem.isReloading(gun)) return;
                started[0] = true;
                // Make melee win the next selection if the reload does not hold the slot.
                zombie.setPos(bot.getX() + 2, bot.getY(), bot.getZ());
            }
            if (GunItem.isReloading(gun)) {
                h.assertTrue(bot.getMainHandItem() == gun, "switched during reload");
            } else {
                h.assertTrue(!GunItem.getMagazine(gun).isEmpty(), "reload interrupted");
                NpcGameTests.done(bot);
                h.succeed();
            }
        });
    }
}
