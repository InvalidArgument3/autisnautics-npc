package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Teams;
import dev.autisnautics.npc.compat.Wearables;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.ISpellContainer;
import io.redspace.ironsspellbooks.registries.ItemRegistry;
import io.redspace.ironsspellbooks.registries.MobEffectRegistry;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

@PrefixGameTestTemplate(false)
public final class SpellTests {
    private static BotPlayer equipped(GameTestHelper h, boolean sword, AbstractSpell spell) {
        NpcGameTests.pit(h);
        var bot = NpcGameTests.spawn(h, 3, 5, 3);
        bot.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        var book = ItemRegistry.NETHERITE_SPELL_BOOK.get();
        var stack = new ItemStack(sword ? Items.IRON_SWORD : book);
        if (sword) {
            ISpellContainer.set(stack, ISpellContainer.createImbuedContainer(spell, 1, stack));
        } else {
            var spells = ISpellContainer.getOrCreate(stack).mutableCopy();
            spells.addSpell(spell, 1, false);
            ISpellContainer.set(stack, spells.toImmutable());
        }
        bot.getInventory().setItem(10, stack);
        if (!sword) h.assertTrue(!Wearables.equip(bot, s -> s.is(book)).isEmpty(), "book not worn");
        MagicData.getPlayerMagicData(bot).setMana(100);
        return bot;
    }

    private static void hit(GameTestHelper h, boolean sword) {
        var bot = equipped(h, sword, SpellRegistry.FIREBOLT_SPELL.get());
        var zombie = NpcGameTests.target(h, bot, 13);
        h.succeedWhen(() -> {
            h.assertTrue(zombie.getLastHurtByMob() == bot, "firebolt missed");
            NpcGameTests.done(bot);
        });
    }

    private static ItemStack book(AbstractSpell spell) {
        var stack = new ItemStack(ItemRegistry.NETHERITE_SPELL_BOOK.get());
        var spells = ISpellContainer.getOrCreate(stack).mutableCopy();
        spells.addSpell(spell,1,false);
        ISpellContainer.set(stack,spells.toImmutable());
        return stack;
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_book_pack", timeoutTicks = 220)
    public static void packedAttackBook(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        NpcGameTests.pit(h);
        var bot = NpcGameTests.spawn(h,3,5,3);
        bot.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        NpcGameTests.packGear(h,bot,book(SpellRegistry.HEAL_SPELL.get()),book(SpellRegistry.FIREBOLT_SPELL.get()));
        MagicData.getPlayerMagicData(bot).setMana(100);
        bot.record.autoEquip = false;
        var zombie = NpcGameTests.target(h,bot,13);
        h.runAtTickTime(25,() -> {
            h.assertTrue(dev.autisnautics.npc.compat.Packs.contents(bot).size()==2,"auto-equipped while disabled");
            bot.record.autoEquip = true;
        });
        h.succeedWhen(() -> {
            h.assertTrue(zombie.getLastHurtByMob()==bot && dev.autisnautics.npc.compat.Packs.contents(bot).size()==1,
                    "no packed firebolt "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_book_gather", timeoutTicks = 500)
    public static void packedHealGather(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=1;x<=20;x++) for (int z=2;z<=6;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,3,1,4);
        NpcGameTests.packGear(h,bot,book(SpellRegistry.FIREBOLT_SPELL.get()),book(SpellRegistry.HEAL_SPELL.get()));
        bot.getInventory().add(new ItemStack(Items.IRON_SHOVEL));
        bot.getFoodData().setFoodLevel(15);
        bot.setHealth(6);
        MagicData.getPlayerMagicData(bot).setMana(100);
        bot.record.autoEquip = true;
        var clay = new net.minecraft.core.BlockPos(17,1,4);
        h.setBlock(clay,net.minecraft.world.level.block.Blocks.CLAY);
        var job = dev.autisnautics.npc.ai.Order.gather("minecraft:clay",h.absolutePos(clay),4,1);
        bot.brain.accept(job);
        boolean[] healed = {false};
        h.onEachTick(() -> {
            if (bot.record.order==job && bot.getHealth()>10 && bot.getInventory().countItem(Items.CLAY_BALL)==0) healed[0]=true;
        });
        h.succeedWhen(() -> {
            h.assertTrue(healed[0] && bot.getInventory().countItem(Items.CLAY_BALL)>0,
                    "heal before gathering "+bot.getHealth()+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_book")
    public static void castsFromABook(GameTestHelper h) {
        hit(h, false);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_imbued")
    public static void castsFromASword(GameTestHelper h) {
        hit(h, true);
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_spell_friend")
    public static void doesNotCastThroughAFriend(GameTestHelper h) {
        var bot = equipped(h, false, SpellRegistry.FIREBOLT_SPELL.get());
        var friend = NpcGameTests.spawn(h, 6, 5, 3);
        var zombie = NpcGameTests.target(h, bot, 13);
        h.runAtTickTime(40, () -> {
            h.assertTrue(MagicData.getPlayerMagicData(bot).getMana() >= 100, "cast through friend");
            h.assertTrue(zombie.getHealth() == zombie.getMaxHealth(), "hit behind friend");
            NpcGameTests.done(friend);
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_self", timeoutTicks = 200)
    public static void healsItself(GameTestHelper h) {
        var bot = equipped(h, false, SpellRegistry.HEAL_SPELL.get());
        bot.getFoodData().setFoodLevel(15);
        bot.setHealth(6);
        h.succeedWhen(() -> {
            h.assertTrue(bot.getHealth() > 10, "heal only reached " + bot.getHealth());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_oakskin", timeoutTicks = 220)
    public static void protectsItself(GameTestHelper h) { protect(h,false); }

    private static BotPlayer packedSupport(GameTestHelper h,AbstractSpell spell) {
        NpcGameTests.pit(h);
        var bot = NpcGameTests.spawn(h,3,5,3);
        bot.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        NpcGameTests.packGear(h,bot,book(SpellRegistry.HEAL_SPELL.get()),book(spell));
        MagicData.getPlayerMagicData(bot).setMana(100);
        bot.record.autoEquip = true;
        return bot;
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_book_protect", timeoutTicks = 200)
    public static void packedOakskin(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        protect(h,true);
    }

    private static void protect(GameTestHelper h,boolean packed) {
        var bot = packed ? packedSupport(h,SpellRegistry.OAKSKIN_SPELL.get()) : equipped(h, false, SpellRegistry.OAKSKIN_SPELL.get());
        bot.getFoodData().setFoodLevel(15);
        bot.setHealth(15);
        if (packed) bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        h.runAtTickTime(packed ? 90 : 30, () -> {
            if (packed) h.assertTrue(dev.autisnautics.npc.compat.Packs.contents(bot).size()==2,"chose a book while idle");
            h.assertTrue(!bot.hasEffect(MobEffectRegistry.OAKSKIN), "protected without a threat");
            bot.setHealth(bot.getMaxHealth() * .7f);
            NpcGameTests.target(h, bot, 13).setTarget(bot);
        });
        h.succeedWhen(() -> {
            h.assertTrue(bot.hasEffect(MobEffectRegistry.OAKSKIN), "missing oakskin, hp=" + bot.getHealth()
                + " mana=" + MagicData.getPlayerMagicData(bot).getMana() + " action=" + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_book_party", timeoutTicks = 210)
    public static void packedPartyBook(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        party(h,SpellRegistry.BLESSING_OF_LIFE_SPELL.get(),true);
    }

    private static void party(GameTestHelper h, AbstractSpell spell) { party(h,spell,false); }

    private static void party(GameTestHelper h, AbstractSpell spell,boolean packed) {
        var bot = packed ? packedSupport(h,spell) : equipped(h, false, spell);
        var member = BotManager.get().hire(UUID.randomUUID(), "gametest", "Party" + System.nanoTime() % 100000,
                h.getLevel(), h.absoluteVec(new Vec3(5.5, 5, 3.5)), null, true).entity;
        member.getFoodData().setFoodLevel(15);
        member.setHealth(6);
        Teams.Friends party = new Teams.Friends() {
            public boolean counts(MinecraftServer server, UUID player, UUID other) {
                return members(server, player).contains(other);
            }

            public List<UUID> members(MinecraftServer server, UUID player) {
                return player.equals(bot.record.owner) ? List.of(player, member.getUUID()) : List.of();
            }
        };
        Teams.add(party);
        h.runAtTickTime(190, () -> {
            Teams.remove(party);
            float health = member.getHealth();
            float mana = MagicData.getPlayerMagicData(bot).getMana();
            NpcGameTests.done(member);
            NpcGameTests.done(bot);
            h.assertTrue(health > 6, "party health " + health + ", mana " + mana);
            h.succeed();
        });
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_blessing_of_life", timeoutTicks = 200)
    public static void healsTheParty(GameTestHelper h) {
        party(h, SpellRegistry.BLESSING_OF_LIFE_SPELL.get());
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_healing_circle", timeoutTicks = 200)
    public static void circleParty(GameTestHelper h) {
        party(h, SpellRegistry.HEALING_CIRCLE_SPELL.get());
    }

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_cloud_of_regeneration", timeoutTicks = 200)
    public static void cloudParty(GameTestHelper h) {
        party(h, SpellRegistry.CLOUD_OF_REGENERATION_SPELL.get());
    }
}
