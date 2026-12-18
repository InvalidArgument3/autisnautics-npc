package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class FarmTests {
    private static BotPlayer farmer(GameTestHelper h) {
        for (int x=0; x<18; x++) for (int z=0; z<16; z++) h.setBlock(x,0,z,Blocks.DIRT);
        return NpcGameTests.spawn(h,8,1,8);
    }

    @GameTest(template="arena", batch="npc_scout_cow", timeoutTicks=1000)
    public static void findsCowBeyondLocalFarmAndReturns(GameTestHelper h) {
        BotPlayer bot = farmer(h);
        BlockPos home = bot.blockPosition();
        bot.getInventory().add(new ItemStack(Items.BUCKET));
        var cow = h.spawnWithNoFreeWill(EntityType.COW, new BlockPos(16,1,8));
        bot.brain.accept(Order.craft("minecraft:milk_bucket",1,home,4,Order.stay(home)));
        h.succeedWhen(() -> {
            h.assertTrue(bot.getInventory().countItem(Items.MILK_BUCKET)==1, "no milk: " + bot.brain.debugAction());
            h.assertTrue(bot.record.order.type == Order.Type.STAY && bot.blockPosition().closerThan(home,4), "not back at post");
            h.assertTrue(cow.isAlive(),"cow was harmed");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_cake", timeoutTicks=2600)
    public static void bakesCakeFromFarm(GameTestHelper h) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        BotPlayer bot = farmer(h);
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.IRON_INGOT,9));
        inv.add(new ItemStack(Items.WHEAT_SEEDS,12));
        inv.add(new ItemStack(Items.BONE_MEAL,32));
        h.setBlock(7,1,8,Blocks.CRAFTING_TABLE);
        h.setBlock(9,0,6,Blocks.WATER);
        for (int x=7; x<10; x++) h.setBlock(new BlockPos(x,0,5),Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        for (int y=1; y<=3; y++) h.setBlock(10,y,6,Blocks.SUGAR_CANE);
        var cow = h.spawnWithNoFreeWill(EntityType.COW,new BlockPos(10,1,9));
        var hen = h.spawn(EntityType.CHICKEN,new BlockPos(9,1,10));
        hen.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        hen.eggTime = 100;
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var source = h.getLevel().getServer().createCommandSourceStack().withPermission(2);
        int ordered = source.getServer().getCommands().getDispatcher().execute("npc bake " + bot.record.name + " cake", source);
        h.assertTrue(ordered == 1, "cake command failed");
        h.succeedWhen(() -> {
            h.assertTrue(inv.countItem(Items.CAKE)==1,"no cake: "+bot.brain.debugAction()+" "+bot.record.order.describe().getString());
            h.assertTrue(inv.countItem(Items.BUCKET)==3,"missing returned buckets");
            h.assertTrue(bot.record.order.type==Order.Type.STAY,"still working");
            h.assertBlockPresent(Blocks.SUGAR_CANE,new BlockPos(10,1,6));
            h.assertTrue(cow.isAlive() && hen.isAlive(),"animal lost");
            h.assertTrue(java.util.stream.IntStream.range(7,10).anyMatch(x -> h.getBlockState(new BlockPos(x,1,5)).is(Blocks.WHEAT)),"no replanted wheat");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_tank_cakes", timeoutTicks=2200)
    public static void bakesWithTankMilk(GameTestHelper h) { tankCake(h,0,6000); }

    @GameTest(template="arena", batch="npc_partial_buckets", timeoutTicks=2200)
    public static void craftsOnlyMissingBuckets(GameTestHelper h) { tankCake(h,2,6000); }

    @GameTest(template="arena", batch="npc_empty_tank", timeoutTicks=2200)
    public static void emptyTankUsesCow(GameTestHelper h) { tankCake(h,3,0); }

    private static void tankCake(GameTestHelper h,int buckets,int volume) {
        tankCake(h,buckets,volume,"create:fluid_tank");
    }

    @GameTest(template="arena",batch="npc_milk_jar",timeoutTicks=1200)
    public static void milkJarCakes(GameTestHelper h) { tankCake(h,0,6000,"cookingforblockheads:milk_jar"); }

    @GameTest(template="arena",batch="npc_cow_jar",timeoutTicks=1200)
    public static void cowJarCakes(GameTestHelper h) { tankCake(h,0,6000,"cookingforblockheads:cow_jar"); }

    private static void tankCake(GameTestHelper h,int buckets,int volume,String id) {
        if (!net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) { h.succeed(); return; }
        var bot = farmer(h);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(new ItemStack(Items.IRON_INGOT,9));
        if (buckets>0) inv.add(new ItemStack(Items.BUCKET,buckets));
        if (volume==0) h.spawnWithNoFreeWill(EntityType.COW,new BlockPos(10,1,9));
        inv.add(new ItemStack(Items.WHEAT,6));
        inv.add(new ItemStack(Items.EGG,2));
        inv.add(new ItemStack(Items.SUGAR,4));
        h.setBlock(7,1,8,Blocks.CRAFTING_TABLE);
        var pos = new BlockPos(14,1,8);
        h.setBlock(pos,net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
            net.minecraft.resources.ResourceLocation.parse(id)));
        var at = h.absolutePos(pos);
        var tank = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,
            at,net.minecraft.core.Direction.WEST);
        var milk = net.neoforged.neoforge.fluids.FluidUtil.getFluidContained(new ItemStack(Items.MILK_BUCKET));
        h.assertTrue(tank!=null && milk.isPresent() && tank.fill(milk.get().copyWithAmount(volume),
            net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE)==volume,"milk tank setup");
        h.assertTrue(bot.record.supplies.set(h.getLevel().dimension().location(),at,"minecraft:milk_bucket"),"milk supply");
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft("minecraft:cake",2,bot.blockPosition(),8,home));
        h.succeedWhen(() -> {
            h.assertTrue(inv.countItem(Items.CAKE)==2 && bot.record.order==home,"tank cakes "+bot.brain.debugAction());
            h.assertTrue(inv.countItem(Items.BUCKET)==3 && inv.countItem(Items.IRON_INGOT)==3*buckets
                && tank.getFluidInTank(0).getAmount() < (id.endsWith(":cow_jar") ? 1000 : 1),"bucket or milk accounting");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_cake_batch", timeoutTicks=1600)
    public static void reusesEmptyBucketsAcrossCakes(GameTestHelper h) {
        BotPlayer bot = farmer(h);
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.BUCKET, 3));
        inv.add(new ItemStack(Items.WHEAT, 6));
        inv.add(new ItemStack(Items.EGG, 2));
        inv.add(new ItemStack(Items.SUGAR, 4));
        h.setBlock(7,1,8,Blocks.CRAFTING_TABLE);
        h.spawnWithNoFreeWill(EntityType.COW,new BlockPos(10,1,9));
        bot.brain.accept(Order.craft("minecraft:cake",2,bot.blockPosition(),8,Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(inv.countItem(Items.CAKE)==2,"did not finish both cakes");
            h.assertTrue(inv.countItem(Items.BUCKET)==3,"lost or duplicated buckets");
            h.assertTrue(bot.record.order.type==Order.Type.STAY,"still working");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_till", timeoutTicks=1200)
    public static void tillsAndGrowsWheat(GameTestHelper h) { wheat(h,false); }

    @GameTest(template="arena", batch="npc_seed_pouch", timeoutTicks=1200)
    public static void seedPouchWheat(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("quark")) { h.succeed(); return; }
        wheat(h,true);
    }

    private static void wheat(GameTestHelper h,boolean packed) {
        BotPlayer bot = farmer(h);
        if (packed) bot.getInventory().clearContent();
        h.setBlock(10,0,8,Blocks.WATER);
        h.setBlock(6,1,8,Blocks.CRAFTING_TABLE);
        bot.getInventory().add(new ItemStack(Items.OAK_PLANKS,6));
        bot.getInventory().add(new ItemStack(Items.WHEAT_SEEDS,3));
        bot.getInventory().add(new ItemStack(Items.BONE_MEAL,8));
        if (packed) {
            var pouch = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("quark:seed_pouch"));
            var inv = bot.getInventory();
            inv.add(new ItemStack(pouch));
            inv.add(new ItemStack(Items.WHEAT_SEEDS,64));
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.WHEAT_SEEDS))==67,"bulk seeds");
            h.assertTrue(Packs.contents(bot).stream().filter(s -> s.is(Items.WHEAT_SEEDS)).mapToInt(ItemStack::getCount).sum()==67,"lost seeds "+Packs.contents(bot)+" "+inv.items);
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.BONE_MEAL))==0,"mixed contents "+Packs.contents(bot)+" "+inv.items);
            h.assertTrue(Packs.fetch(bot,s -> s.is(Items.WHEAT_SEEDS),65)==65,"bulk extraction");
            inv.clearOrCountMatchingItems(s -> s.is(Items.WHEAT_SEEDS),65,inv);
            h.assertTrue(inv.countItem(Items.WHEAT_SEEDS)==0,"loose seeds");
            inv.add(new ItemStack(pouch));
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.BONE_MEAL))==8,"fertilizer");
        }
        bot.brain.accept(Order.craft("minecraft:wheat",1,bot.blockPosition(),8,Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(bot.getInventory().countItem(Items.WHEAT)>0,"wheat missing: "+bot.brain.debugAction());
            h.assertTrue(bot.getInventory().countItem(Items.WOODEN_HOE)>0,"no crafted hoe");
            if (packed) {
                h.assertTrue(Packs.contents(bot).stream().filter(s -> s.is(Items.BONE_MEAL))
                    .mapToInt(ItemStack::getCount).sum()<8,"unused fertilizer");
                h.assertTrue(BlockPos.betweenClosedStream(new BlockPos(0,1,0),new BlockPos(17,1,15))
                    .anyMatch(pos -> h.getBlockState(pos).is(Blocks.WHEAT)),"no replanted wheat");
            }
            h.assertTrue(bot.record.order.type==Order.Type.STAY,"still working");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_pineapple", timeoutTicks=900)
    public static void replantsPineapple(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("fruitsdelight")) { h.succeed(); return; }
        var bot = farmer(h);
        var home = Order.stay(bot.blockPosition());
        var crop = dev.autisnautics.npc.craft.FieldCrop.PINEAPPLE;
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(crop.product()));
        h.setBlock(10,0,8,Blocks.COARSE_DIRT);
        h.setBlock(9,0,8,Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        bot.getInventory().add(new ItemStack(crop.seed(),2));
        bot.getInventory().add(new ItemStack(Items.BONE_MEAL,24));
        bot.brain.accept(Order.craft(crop.product(),1,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            var state = h.getBlockState(new BlockPos(10,1,8));
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(item)==1
                && state.is(crop.block())
                && (crop != dev.autisnautics.npc.craft.FieldCrop.HEMP || ((net.minecraft.world.level.block.CropBlock)crop.block()).isMaxAge(state))
                && bot.getInventory().countItem(crop.seed())==0,
                "pineapple "+state+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_blueberry_crate", timeoutTicks=1600)
    public static void packsFreshBlueberries(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("fruitsdelight")) { h.succeed(); return; }
        var bot = farmer(h);
        var home = Order.stay(bot.blockPosition());
        var orchard = dev.autisnautics.npc.craft.Orchard.PRODUCTS.get("fruitsdelight:blueberry");
        var ripe = orchard.block().getStateDefinition().getPossibleStates().stream().filter(orchard::ripe).findFirst().orElseThrow();
        for (int z=4; z<=12; z++) h.setBlock(11,1,z,ripe);
        h.setBlock(7,1,8,Blocks.CRAFTING_TABLE);
        h.onEachTick(() -> {
            for (int z=4; z<=12; z++) {
                var state = h.getBlockState(new BlockPos(11,1,z));
                h.assertTrue(state.is(orchard.block()),"lost bush at "+z+" replaced by "+state+" "+bot.brain.debugAction());
            }
        });
        String id = "fruitsdelight:blueberry_crate";
        var crate = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
        bot.brain.accept(Order.craft(id,1,bot.blockPosition(),8,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(crate)==1,"crate "+bot.brain.debugAction());
            for (int z=4; z<=12; z++) {
                var state = h.getBlockState(new BlockPos(11,1,z));
                h.assertTrue(state.is(orchard.block()),"lost bush at "+z+" replaced by "+state);
            }
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_orchard", timeoutTicks=3000)
    public static void harvestsOrchard(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("fruitsdelight")) { h.succeed(); return; }
        var bot = farmer(h);
        var home = Order.stay(bot.blockPosition());
        var seq = h.startSequence();
        var plot = new BlockPos(11,2,8);
        var decoration = new BlockPos(9,2,8);
        h.setBlock(plot.east(),Blocks.OAK_LOG);
        bot.getInventory().add(new ItemStack(Items.BONE_MEAL,48));
        for (String fruit : java.util.List.of("apple","mango","peach","orange","pear","kiwi","lychee",
                "fig","hawberry","bayberry","mangosteen","persimmon","blueberry","cranberry")) {
            String id = fruit.equals("apple") ? "minecraft:apple" : "fruitsdelight:" + fruit;
            var orchard = dev.autisnautics.npc.craft.Orchard.PRODUCTS.get(id);
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
            var pos = orchard.tree() ? plot : plot.below();
            String phase = fruit.equals("peach") ? "fruits" : "flowers";
            var start = orchard.block().getStateDefinition().getPossibleStates().stream().filter(orchard::matches)
                .filter(s -> dev.autisnautics.npc.craft.CraftPlanning.matches(s, orchard.tree()
                    ? "[type="+phase+",distance=1,waterlogged=false]" : "[age=3]")).findFirst().orElseThrow();
            seq.thenExecute(() -> {
                h.setBlock(plot,Blocks.AIR);
                h.setBlock(pos,start);
                if (orchard.tree()) h.setBlock(decoration,start.setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT,true));
                bot.brain.accept(Order.craft(id,1,bot.blockPosition(),6,home));
            }).thenWaitUntil(() -> {
                var state = h.getBlockState(pos);
                h.assertTrue(bot.record.order == home && bot.getInventory().countItem(item)>0
                    && state.is(orchard.block()) && !orchard.ripe(state),id+" "+state+" "+bot.brain.debugAction());
                if (orchard.tree()) h.assertTrue(h.getBlockState(decoration).is(orchard.block())
                    && dev.autisnautics.npc.craft.CraftPlanning.matches(h.getBlockState(decoration),"[type="+phase+"]"),"decorative leaves changed");
            });
        }
        seq.thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena", batch="npc_roots_soil_choice", timeoutTicks=1600)
    public static void elementalSoilChoice(GameTestHelper h) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("roots") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var bot = farmer(h);
        var blocks = net.minecraft.core.registries.BuiltInRegistries.BLOCK;
        var product = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("roots:cloud_berry"));
        var plant = dev.autisnautics.npc.craft.FieldCrop.of(product).block();
        var near = new BlockPos(9,1,8);
        var far = new BlockPos(13,1,8);
        h.setBlock(near.below(),Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        h.setBlock(near,plant);
        h.setBlock(far.below(),blocks.get(net.minecraft.resources.ResourceLocation.parse("roots:caelic_soil")));
        NpcGameTests.packGear(h,bot,new ItemStack(product),new ItemStack(Items.BONE_MEAL,32));
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var server = h.getLevel().getServer();
        h.assertTrue(server.getCommands().getDispatcher().execute("npc harvest "+bot.record.name+" roots:cloud_berry 2",
                server.createCommandSourceStack().withPermission(2))==1,"harvest command");
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && bot.getInventory().countItem(product)>=2
                    && h.getBlockState(far).is(plant) && h.getBlockState(near).is(plant),
                    "elemental field "+h.getBlockState(far)+" near "+h.getBlockState(near)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_roots_aubergine", timeoutTicks=1100)
    public static void growAubergine(GameTestHelper h) { fieldCrop(h,"roots:aubergine",null); }

    @GameTest(template="arena", batch="npc_roots_moonglow", timeoutTicks=1100)
    public static void growMoonglow(GameTestHelper h) { fieldCrop(h,"roots:moonglow",null); }

    @GameTest(template="arena", batch="npc_roots_spiritleaf", timeoutTicks=1100)
    public static void growSpiritleaf(GameTestHelper h) { fieldCrop(h,"roots:spiritleaf",null); }

    @GameTest(template="arena", batch="npc_roots_wildewheet", timeoutTicks=1100)
    public static void growWildewheet(GameTestHelper h) { fieldCrop(h,"roots:wildewheet",null); }

    @GameTest(template="arena", batch="npc_roots_pereskia", timeoutTicks=1100)
    public static void growPereskia(GameTestHelper h) { fieldCrop(h,"roots:pereskia",null); }

    @GameTest(template="arena", batch="npc_roots_wildroot", timeoutTicks=1100)
    public static void growWildroot(GameTestHelper h) { fieldCrop(h,"roots:wildroot",null); }

    @GameTest(template="arena", batch="npc_roots_cloud_berry", timeoutTicks=1100)
    public static void growCloudBerry(GameTestHelper h) { fieldCrop(h,"roots:cloud_berry","roots:caelic_soil"); }

    @GameTest(template="arena", batch="npc_roots_dewgonia", timeoutTicks=1100)
    public static void growDewgonia(GameTestHelper h) { fieldCrop(h,"roots:dewgonia","roots:aqueous_soil"); }

    @GameTest(template="arena", batch="npc_roots_inferno_bulb", timeoutTicks=1100)
    public static void growInfernoBulb(GameTestHelper h) { fieldCrop(h,"roots:inferno_bulb","roots:magmatic_soil"); }

    @GameTest(template="arena", batch="npc_roots_stalicripe", timeoutTicks=1100)
    public static void growStalicripe(GameTestHelper h) { fieldCrop(h,"roots:stalicripe","roots:terran_soil"); }

    @GameTest(template="arena", batch="npc_hemp_regrow", timeoutTicks=1100)
    public static void regrowHemp(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("immersiveengineering")) { h.succeed(); return; }
        var bot = farmer(h);
        var crop = dev.autisnautics.npc.craft.FieldCrop.HEMP;
        var hemp = (net.minecraft.world.level.block.CropBlock)crop.block();
        var product = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(crop.product()));
        var root = new BlockPos(9,1,8);
        h.setBlock(10,0,8,Blocks.WATER);
        h.setBlock(root.below(),Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        h.setBlock(root,hemp.getStateForAge(hemp.getMaxAge()));
        bot.getInventory().add(new ItemStack(Items.BONE_MEAL,32));
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft(crop.product(),5,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            var state = h.getBlockState(root);
            h.assertTrue(bot.record.order==home && bot.getInventory().countItem(product)>=5
                    && state.is(hemp) && hemp.isMaxAge(state),
                    "repeat hemp "+state+" output "+bot.getInventory().countItem(product)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_hemp", timeoutTicks=1100)
    public static void growHemp(GameTestHelper h) { fieldCrop(h,"immersiveengineering:hemp_fiber",null); }

    @GameTest(template="arena", batch="npc_flax", timeoutTicks=1100)
    public static void growFlax(GameTestHelper h) { fieldCrop(h,"supplementaries:flax",null); }

    private static void fieldCrop(GameTestHelper h, String name) {
        fieldCrop(h,"farmersdelight:"+name,null);
    }

    private static void fieldCrop(GameTestHelper h,String id,String soil) {
        if (!net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) { h.succeed(); return; }
        var bot = farmer(h);
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
        var crop = dev.autisnautics.npc.craft.FieldCrop.of(item);
        h.setBlock(10,0,8,Blocks.WATER);
        h.setBlock(9,0,8,Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
        if (soil!=null) h.setBlock(9,0,8,net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse(soil)));
        bot.getInventory().add(new ItemStack(crop.seed(),1));
        bot.getInventory().add(new ItemStack(Items.BONE_MEAL,32));
        int initial = bot.getInventory().countItem(item);
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft(id,initial+1,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            var state = h.getBlockState(new BlockPos(9,1,8));
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(item)>initial
                && state.is(crop.block())
                && (crop != dev.autisnautics.npc.craft.FieldCrop.HEMP || ((net.minecraft.world.level.block.CropBlock)crop.block()).isMaxAge(state))
                && bot.getInventory().countItem(Items.BONE_MEAL)<32,
                id+" field "+state+" output "+bot.getInventory().countItem(item)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_rice_corner", timeoutTicks=500)
    public static void picksUpCornerPanicle(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) { h.succeed(); return; }
        var bot = farmer(h);
        var id = dev.autisnautics.npc.craft.FieldCrop.RICE.product();
        var product = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(id));
        var corner = h.absolutePos(new BlockPos(13,1,9));
        var drop = new net.minecraft.world.entity.item.ItemEntity(h.getLevel(),
                corner.getX(),corner.getY(),corner.getZ(),new ItemStack(product));
        drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        h.getLevel().addFreshEntity(drop);
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft(id,1,bot.blockPosition(),7,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && !drop.isAlive() && bot.getInventory().countItem(product)==1,
                    "corner pickup "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_paddy", timeoutTicks=1200)
    public static void plantsAndHarvestsRice(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) { h.succeed(); return; }
        var bot = farmer(h);
        var crop = dev.autisnautics.npc.craft.FieldCrop.RICE;
        var product = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(crop.product()));
        BlockPos paddy = new BlockPos(10,0,8);
        h.setBlock(paddy.below(),Blocks.DIRT);
        h.setBlock(paddy,Blocks.WATER);
        bot.getInventory().add(new ItemStack(crop.seed()));
        bot.getInventory().add(new ItemStack(Items.BONE_MEAL,32));
        var home = Order.stay(bot.blockPosition());
        bot.brain.accept(Order.craft(crop.product(),2,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(product)>=2
                && h.getBlockState(paddy).is(crop.block()) && h.getBlockState(paddy).getFluidState().isSource(),
                "rice "+h.getBlockState(paddy)+" "+h.getBlockState(paddy.above())+" harvested "
                +bot.getInventory().countItem(product)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_cabbage", timeoutTicks=900)
    public static void growsCabbage(GameTestHelper h) { fieldCrop(h,"cabbage"); }

    @GameTest(template="arena", batch="npc_tomato", timeoutTicks=900)
    public static void picksTomatoes(GameTestHelper h) { fieldCrop(h,"tomato"); }

    @GameTest(template="arena", batch="npc_onion", timeoutTicks=900)
    public static void growsOnions(GameTestHelper h) { fieldCrop(h,"onion"); }

    @GameTest(template="arena", batch="npc_breed_gazelle", timeoutTicks=900)
    public static void breedsPackedGazelles(GameTestHelper h) throws Exception {
        feedPair(h,"alexsmobs:gazelle","alexsmobs:acacia_blossom",false);
    }

    @GameTest(template="arena", batch="npc_breed_mixed", timeoutTicks=900)
    public static void mixedGazelleFeed(GameTestHelper h) throws Exception {
        feedPair(h,"alexsmobs:gazelle","alexsmobs:acacia_blossom",false,true);
    }

    @GameTest(template="arena", batch="npc_breed_bison", timeoutTicks=1100)
    public static void breedsSuppliedBison(GameTestHelper h) throws Exception {
        feedPair(h,"alexsmobs:bison","minecraft:wheat",true);
    }

    @GameTest(template="arena", batch="npc_breed_pigs", timeoutTicks=900)
    public static void breedsPackedPigs(GameTestHelper h) throws Exception {
        feedPair(h,"pig","minecraft:potato",false);
    }

    @GameTest(template="arena", batch="npc_breed_rabbit", timeoutTicks=1200)
    public static void suppliedRabbitFood(GameTestHelper h) throws Exception {
        feedPair(h,"minecraft:rabbit","minecraft:dandelion",true);
    }

    private static void feedPair(GameTestHelper h,String species,String food,boolean supply) throws Exception {
        feedPair(h,species,food,supply,false);
    }

    private static void feedPair(GameTestHelper h,String species,String food,boolean supply,boolean mixed) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (species.startsWith("alexsmobs:") && !mods.isLoaded("alexsmobs")
                || !supply && !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var bot = farmer(h);
        var type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(net.minecraft.resources.ResourceLocation.parse(species));
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(food));
        var a = (net.minecraft.world.entity.animal.Animal)h.spawn(type,new BlockPos(9,1,9));
        var b = (net.minecraft.world.entity.animal.Animal)h.spawn(type,new BlockPos(11,1,9));
        for (int x=5;x<=13;x++) for (int z=6;z<=12;z++) if (x==5 || x==13 || z==6 || z==12)
            h.setBlock(x,1,z,Blocks.OAK_FENCE);
        var inv = bot.getInventory();
        inv.clearContent();
        var pos = new BlockPos(6,1,7);
        if (supply) {
            h.setBlock(pos,Blocks.BARREL);
            net.minecraft.world.Container barrel = h.getBlockEntity(pos);
            barrel.setItem(0,new ItemStack(item,6));
            h.assertTrue(bot.record.supplies.set(h.getLevel().dimension().location(),h.absolutePos(pos),food),"feed supply");
        } else NpcGameTests.packGear(h,bot,new ItemStack(item,6));
        var reserve = new ItemStack(item,3);
        reserve.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Reserve"));
        inv.add(reserve.copy());
        boolean empty = species.equals("minecraft:rabbit");
        if (!empty) inv.add(new ItemStack(mixed ? Items.WHEAT : item));
        bot.brain.accept(Order.stay(bot.blockPosition()));
        var server = h.getLevel().getServer();
        h.assertTrue(server.getCommands().getDispatcher().execute("npc breed "+bot.record.name+" "+species,
                server.createCommandSourceStack().withPermission(2))==1,"breed command");
        h.succeedWhen(() -> {
            h.assertTrue(a.getAge()>0 && b.getAge()>0 && bot.record.order.type==Order.Type.STAY,
                    "pair "+a.getAge()+" "+b.getAge()+" "+bot.brain.debugAction());
            int left = supply ? ((net.minecraft.world.Container)h.getBlockEntity(pos)).countItem(item)
                    : Packs.contents(bot).stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
            h.assertTrue(left==(empty ? 4 : 5) && (!mixed || inv.countItem(Items.WHEAT)==0) && inv.countItem(item)==3 && inv.items.stream().anyMatch(s -> ItemStack.matches(s,reserve)),
                    "feed left "+left+" carried "+inv.countItem(item));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena", batch="npc_breed", timeoutTicks=600)
    public static void breedsCows(GameTestHelper h) {
        BotPlayer bot = farmer(h);
        var a = h.spawn(EntityType.COW,new BlockPos(9,1,9));
        var b = h.spawn(EntityType.COW,new BlockPos(10,1,9));
        bot.getInventory().add(new ItemStack(Items.WHEAT,2));
        bot.brain.accept(Order.breed("cow",bot.blockPosition(),Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(a.getAge()>0 && b.getAge()>0,"pair did not breed");
            h.assertTrue(bot.getInventory().countItem(Items.WHEAT)==0,"feed not consumed");
            h.assertTrue(bot.record.order.type==Order.Type.STAY,"still working");
            NpcGameTests.done(bot);
        });
    }
}
