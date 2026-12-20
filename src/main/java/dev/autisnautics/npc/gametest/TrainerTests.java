package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.compat.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import dev.autisnautics.npc.bot.*;
import net.minecraft.world.level.block.Blocks;

@PrefixGameTestTemplate(false)
public final class TrainerTests {
    static Object add(BotPlayer bot,String spec) throws Exception {
        var cls=Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonProperties");
        var parser=cls.getField("Companion").get(null);
        var mon=cls.getMethod("create").invoke(parser.getClass().getMethod("parse",String.class).invoke(parser,spec));
        var party=Cobble.team(bot);
        party.getClass().getMethod("add",mon.getClass()).invoke(party,mon);
        return mon;
    }
    private static BotPlayer spawn(GameTestHelper h,String spec) throws Exception {
        h.setBlock(4,0,4,Blocks.STONE);
        var bot=NpcGameTests.spawn(h,4,1,4);
        add(bot,spec);
        return bot;
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_resume")
    public static void trainerResume(GameTestHelper h) throws Exception {
        var b=spawn(h,"squirtle level=5");
        var trainer=b.brain.training.trainer;
        trainer.command(b,"train","auto");
        var loaded=BotRecord.load(b.record.save());
        h.assertTrue(loaded.trainingPlan.equals("train auto") && loaded.trainingHome.equals(b.blockPosition()),"lost goal");
        trainer.cancel();
        h.assertTrue(trainer.tick(b) && b.record.trainingPlan.equals("train auto"),"resume");
        trainer.command(b,"train","stop");
        h.assertTrue(!trainer.tick(b) && b.record.trainingPlan.isEmpty(),"stop");
        var target=add(b,"pikachu level=12");
        trainer.command(b,"train","ev 2 speed");
        loaded=BotRecord.load(b.record.save());
        h.assertTrue(loaded.trainingMember.equals(target.getClass().getMethod("getUuid").invoke(target)),"lost trainee");
        trainer.cancel();
        var team=Cobble.team(b);
        team.getClass().getMethod("swap",int.class,int.class).invoke(team,0,1);
        h.assertTrue(trainer.tick(b) && b.record.trainingMember.equals(loaded.trainingMember)
            && team.iterator().next()==target,"trainee changed after reorder");
        NpcGameTests.done(b); h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_stone",timeoutTicks=400)
    public static void trainerStone(GameTestHelper h) throws Exception {
        var b=spawn(h,"pikachu level=22");
        var stone=BuiltInRegistries.ITEM.get(ResourceLocation.parse("cobblemon:thunder_stone"));
        b.getInventory().add(new ItemStack(stone,2));
        var wrong=b.brain.training.trainer.command(b,"team","evolve 1 cobblemon:water_stone");
        h.assertTrue(wrong.startsWith("Missing"),wrong);
        String result=b.brain.training.trainer.command(b,"team","evolve 1 cobblemon:thunder_stone");
        h.succeedWhen(()->{
            h.assertTrue(Cobble.roster(b).contains("Raichu") && b.getInventory().countItem(stone)==1,result+Cobble.roster(b));
            NpcGameTests.done(b);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_trade",timeoutTicks=400)
    public static void trainerTrade(GameTestHelper h) throws Exception {
        var b=spawn(h,"kadabra level=30");
        h.setBlock(6,0,4,Blocks.STONE);
        var peer=NpcGameTests.spawn(h,6,1,4);
        var peerMon=add(peer,"squirtle level=6");
        var set=peerMon.getClass().getMethod("setTradeable",boolean.class);
        set.invoke(peerMon,false);
        String blocked=b.brain.training.trainer.command(b,"team","trade 1 "+peer.record.name+" 1");
        h.assertTrue(blocked.contains("tradeable") && Cobble.roster(b).contains("Kadabra"),blocked);
        set.invoke(peerMon,true);
        String result=b.brain.training.trainer.command(b,"team","trade 1 "+peer.record.name+" 1");
        h.succeedWhen(()->{
            h.assertTrue(Cobble.roster(peer).contains("Alakazam") && Cobble.roster(b).contains("Squirtle"),result+Cobble.roster(peer)+Cobble.roster(b));
            NpcGameTests.done(b); NpcGameTests.done(peer);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_optimize")
    public static void trainerOptimize(GameTestHelper h) throws Exception {
        var b=spawn(h,"charizard level=65 moves=ember,scratch,growl,smokescreen");
        var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse("cobblemon:leftovers"));
        b.getInventory().add(new ItemStack(item,2));
        var result=b.brain.training.trainer.command(b,"team","optimize");
        var mon=Cobble.team(b).iterator().next();
        h.assertTrue(!result.contains("Optimized 0") && result.contains("equipped 1") && b.getInventory().countItem(item)==1 &&
            ((ItemStack)mon.getClass().getMethod("heldItem").invoke(mon)).is(item),result+" "+b.getInventory().countItem(item));
        NpcGameTests.done(b); h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_land",timeoutTicks=400)
    public static void rideLand(GameTestHelper h) throws Exception { ride(h,false); }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_water",timeoutTicks=400)
    public static void rideWater(GameTestHelper h) throws Exception { ride(h,true); }

    private static void ride(GameTestHelper h,boolean water) throws Exception {
        for(int x=1;x<=22;x++) for(int z=1;z<=9;z++) {
            h.setBlock(x,0,z,water && x>=7 && x<=16?Blocks.WATER:Blocks.STONE);
            for(int y=1;y<=6;y++) h.setBlock(x,y,z,Blocks.AIR);
        }
        var b=spawn(h,water?"lapras level=60":"arcanine level=60");
        var end=h.absolutePos(new net.minecraft.core.BlockPos(20,1,4));
        boolean[] mounted={false};
        h.onEachTick(()->{ if(b.isPassenger() && b.blockPosition().closerThan(end,10)) mounted[0]=true; });
        h.runAfterDelay(10,()->b.brain.accept(dev.autisnautics.npc.ai.Order.goTo(end)));
        h.succeedWhen(()->{
            h.assertTrue(mounted[0] && !b.isPassenger() && b.onGround() && b.blockPosition().closerThan(end,2),
                "ride "+mounted[0]+" "+b.blockPosition().subtract(end)+" "+b.brain.debugAction());
            NpcGameTests.done(b);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_friend",timeoutTicks=500)
    public static void trainerFriendship(GameTestHelper h) throws Exception {
        var b=spawn(h,"eevee level=25");
        var mon=Cobble.team(b).iterator().next();
        var trainer=b.brain.training.trainer;
        String target=b.level().isDay()?"espeon":"umbreon";
        var msg=trainer.command(b,"train","evolve 1 "+target);
        h.assertTrue(trainer.tick(b) && !b.record.trainingPlan.isEmpty(),"low friendship "+msg);
        // Set up a qualified fixture after checking the blocked branch.
        mon.getClass().getMethod("setFriendship",int.class,boolean.class).invoke(mon,220,false);
        h.succeedWhen(()->{
            h.assertTrue(Cobble.roster(b).toLowerCase(java.util.Locale.ROOT).contains(target),msg+Cobble.roster(b));
            NpcGameTests.done(b);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_life",timeoutTicks=500)
    public static void trainerLifestyle(GameTestHelper h) throws Exception {
        var b=spawn(h,"caterpie level=7");
        var trainer=b.brain.training.trainer;
        trainer.command(b,"train","auto");
        h.succeedWhen(()->{
            h.assertTrue(Cobble.roster(b).contains("Metapod") && b.record.trainingPlan.equals("train auto"),"no automatic evolution "+Cobble.roster(b));
            b.brain.accept(dev.autisnautics.npc.ai.Order.stay(b.blockPosition()));
            h.assertTrue(b.record.trainingPlan.isEmpty(),"did not yield to work");
            NpcGameTests.done(b);
        });
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_ability")
    public static void trainerAbility(GameTestHelper h) throws Exception {
        var b=spawn(h,"pikachu ability=static level=25");
        var trainer=b.brain.training.trainer;
        var item=BuiltInRegistries.ITEM.get(ResourceLocation.parse("cobblemon:ability_patch"));
        b.getInventory().add(new ItemStack(item,2));
        String msg=trainer.command(b,"team","ability 1 patch");
        h.assertTrue(trainer.command(b,"team","ability 1").equalsIgnoreCase("lightningrod") &&
            b.getInventory().countItem(item)==1,msg);
        NpcGameTests.done(b); h.succeed();
    }

    @GameTest(templateNamespace=NpcMod.MODID,template="arena",batch="trainer_ev",timeoutTicks=1400)
    public static void trainerEV(GameTestHelper h) throws Exception {
        for(int x=1;x<15;x++) for(int z=1;z<10;z++) h.setBlock(x,0,z,Blocks.STONE);
        var b=spawn(h,"pikachu level=25 moves=thunderbolt");
        var member=Cobble.team(b).iterator().next();
        var evs=member.getClass().getMethod("getEvs").invoke(member);
        var speed=Class.forName("com.cobblemon.mod.common.api.pokemon.stats.Stats").getField("SPEED").get(null);
        var read=evs.getClass().getMethod("getOrDefault",Class.forName("com.cobblemon.mod.common.api.pokemon.stats.Stat"));
        int before=(int)read.invoke(evs,speed);
        var cls=Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonProperties");
        var parser=cls.getField("Companion").get(null);
        var spec=parser.getClass().getMethod("parse",String.class).invoke(parser,"magikarp level=10");
        var fish=(net.minecraft.world.entity.Mob)cls.getMethod("createEntity",net.minecraft.world.level.Level.class).invoke(spec,h.getLevel());
        fish.setNoAi(true); fish.setPos(b.position().add(4,0,0)); h.getLevel().addFreshEntity(fish);
        h.runAfterDelay(10,()->b.brain.training.trainer.command(b,"train","ev 1 speed"));
        h.succeedWhen(()->{
            try {
                h.assertTrue((int)read.invoke(evs,speed)>before && !b.brain.training.active(),"no speed EV "+b.brain.debugAction());
            } catch(ReflectiveOperationException e) { throw new IllegalStateException(e); }
            NpcGameTests.done(b);
        });
    }
}
