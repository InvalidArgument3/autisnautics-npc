package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.compat.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public final class IntegrationTests {
    @GameTest(template="arena",batch="npc_inventory_labels",timeoutTicks=100)
    public static void inventoryLabels(GameTestHelper h) {
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot=NpcGameTests.spawn(h,4,1,4);
        var buf=new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(),h.getLevel().registryAccess());
        try {
            var server=dev.autisnautics.npc.menu.BotInventoryMenu.open(1,bot.getInventory(),bot);
            dev.autisnautics.npc.menu.BotInventoryMenu.writeExtraData(buf,bot);
            var client=dev.autisnautics.npc.menu.BotInventoryMenu.fromNetwork(1,bot.getInventory(),buf);
            h.assertTrue(!buf.isReadable() && server.slots.size()==client.slots.size(),"menu data mismatch");
            for (var a:server.slots) {
                var b=client.getSlot(a.index);
                h.assertTrue(a.x==b.x && a.y==b.y && !client.slotLabel(a.index).isBlank()
                        && client.slotLabel(a.index).equals(server.slotLabel(a.index)),"slot "+a.index);
                for (var c:client.slots) if (c.index!=a.index)
                    h.assertTrue(Math.abs(c.x-a.x)>=18 || Math.abs(c.y-a.y)>=18,"overlapping slots");
            }
            h.assertTrue(client.slotLabel(4).equals("Offhand") && client.slotLabel(36).equals("Bot hotbar")
                && client.slotLabel(client.slots.size()-1).equals("Your hotbar"),"incorrect slot ownership");
        } finally { buf.release(); }
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template="arena",batch="npc_prepare_assembly",timeoutTicks=1100)
    public static void preparesPrecisionMechanism(GameTestHelper h) { prepareCreate(h,false); }

    @GameTest(template="arena",batch="npc_prepare_intermediate",timeoutTicks=1300)
    public static void preparesControllerParts(GameTestHelper h) { prepareCreate(h,true); }

    private static void prepareCreate(GameTestHelper h,boolean intermediate) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        for (int x=2;x<10;x++) for (int z=2;z<8;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot=NpcGameTests.spawn(h,4,1,4);
        var inv=bot.getInventory();
        inv.clearContent();
        for (String id:java.util.List.of("create:cogwheel","create:large_cogwheel"))
            inv.add(stack(id).copyWithCount(5));
        inv.add(stack("create:golden_sheet"));
        if (intermediate) {
            inv.add(stack("create:brass_casing"));
            inv.add(new ItemStack(Items.IRON_PICKAXE));
            inv.add(new ItemStack(Items.COAL));
            h.setBlock(5,1,6,net.minecraft.world.level.block.Blocks.FURNACE);
            h.setBlock(6,1,4,net.minecraft.world.level.block.Blocks.IRON_ORE);
        } else inv.add(new ItemStack(Items.IRON_INGOT));
        var home=dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        String goal=intermediate?"create:rotation_speed_controller":"create:precision_mechanism";
        var job=dev.autisnautics.npc.ai.Order.craft(goal,1,bot.blockPosition(),6,home);
        bot.brain.accept(job);
        h.succeedWhen(()->{
            h.assertTrue(bot.record.order==home && job.progress==0 && inv.countItem(Items.IRON_NUGGET)==9
                && inv.countItem(stack("create:precision_mechanism").getItem())==0
                && (!intermediate || inv.countItem(stack("create:brass_casing").getItem())==1
                    && h.getBlockState(new net.minecraft.core.BlockPos(6,1,4)).isAir()
                    && inv.countItem(stack(goal).getItem())==0)
                && inv.countItem(stack("create:cogwheel").getItem())==5
                && inv.countItem(stack("create:large_cogwheel").getItem())==5
                && inv.countItem(stack("create:golden_sheet").getItem())==1,
                "assembly "+bot.brain.debugAction()+" nuggets "+inv.countItem(Items.IRON_NUGGET));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_sack_store",timeoutTicks=400)
    public static void sackStorage(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("supplementaries")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var bag = stack("supplementaries:sack");
        inv.setItem(0,bag);
        inv.add(new ItemStack(Items.IRON_INGOT,20));
        bag.set(net.minecraft.core.component.DataComponents.LOCK,new net.minecraft.world.LockCode("private"));
        h.assertTrue(Packs.stow(bot,s -> true)==0,"locked sack");
        bag.remove(net.minecraft.core.component.DataComponents.LOCK);
        inv.add(new ItemStack(Items.SHULKER_BOX));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.SHULKER_BOX))==0,"nested box");
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.IRON_INGOT))==20,"sack deposit");
        inv.setItem(0,bag.copy());
        h.assertTrue(inv.getItem(0).get(net.minecraft.core.component.DataComponents.CONTAINER).copyOne().getCount()==20,"sack component");
        h.assertTrue(Packs.fetch(bot,s -> s.is(Items.IRON_INGOT),7)==7 && inv.countItem(Items.IRON_INGOT)==7,"partial withdrawal");
        h.assertTrue(Packs.fetch(bot,s -> true,20)==13 && inv.countItem(Items.IRON_INGOT)==20,"sack accounting");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template="arena",batch="npc_bundle",timeoutTicks=500)
    public static void bundleRoute(GameTestHelper h) { bundle(h,"minecraft:bundle"); }

    @GameTest(template="arena",batch="npc_red_bundle",timeoutTicks=500)
    public static void dyedBundleRoute(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("vanillabackport")) { h.succeed(); return; }
        for (var color : net.minecraft.world.item.DyeColor.values()) {
            var name = "minecraft:"+color.getName()+"_bundle";
            h.assertTrue(Packs.isPack(stack(name)),"bundle registration "+name);
        }
        bundle(h,"minecraft:red_bundle");
    }

    private static void bundle(GameTestHelper h,String id) {
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var bag = stack(id);
        h.assertTrue(Packs.isPack(bag),"missing bundle "+id+" "+bag);
        inv.setItem(0,bag);
        inv.add(new ItemStack(Items.ENDER_PEARL,8));
        inv.add(new ItemStack(Items.IRON_ORE,50));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.ENDER_PEARL))==8,"pearl deposit");
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.IRON_ORE))==32 && inv.countItem(Items.IRON_ORE)==18,"weight");
        inv.setItem(0,bag.copy());
        h.assertTrue(Packs.fetch(bot,s -> s.is(Items.ENDER_PEARL),3)==3,"pearl retrieval");
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.IRON_ORE))==12,"weight after partial");
        command(h,"npc route "+bot.record.name+" set "+h.absolutePos(pos).toShortString().replace(",","")+" #c:ores");
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && barrel.countItem(Items.IRON_ORE)==50 && inv.countItem(Items.IRON_ORE)==0
                && inv.countItem(Items.ENDER_PEARL)==3 && Packs.contents(bot).size()==1
                && Packs.contents(bot).getFirst().is(Items.ENDER_PEARL) && Packs.contents(bot).getFirst().getCount()==5,"bundle delivery");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_antique_books",timeoutTicks=400)
    public static void antiqueBookRoute(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(9,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var other = NpcGameTests.spawn(h,9,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        other.getInventory().clearContent();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var bag = stack("enigmaticlegacyplus:antique_bag");
        inv.setItem(0,bag);
        inv.setItem(1,bag.copy());
        inv.add(new ItemStack(Items.BOOK,17));
        inv.add(new ItemStack(Items.DIAMOND,4));
        h.assertTrue(Packs.stow(bot,s -> true)==17 && inv.countItem(Items.DIAMOND)==4,"book filter");
        var read = Class.forName("auviotre.enigmatic.legacy.contents.item.legacy.AntiqueBag")
            .getMethod("getBook",ItemStack.class,net.minecraft.world.entity.LivingEntity.class);
        var found = (ItemStack)read.invoke(null,new ItemStack(Items.BOOK),bot);
        h.assertTrue(found.getCount()==17 && Packs.contents(bot).size()==1,"native lookup or duplicate bag");
        other.getInventory().setItem(0,inv.removeItemNoUpdate(0));
        h.assertTrue(Packs.has(other) && Packs.contents(other).isEmpty(),"another bot got the contents");
        var spare = inv.removeItemNoUpdate(1);
        h.assertTrue(!Packs.has(bot) && Packs.fetch(bot,s -> true,1)==0,"access without bag");
        inv.setItem(1,spare);
        h.assertTrue(Packs.fetch(bot,s -> s.is(Items.BOOK),3)==3 && Packs.contents(bot).getFirst().getCount()==14,
                "partial retrieval");
        command(h,"npc route "+bot.record.name+" set "+h.absolutePos(pos).toShortString().replace(",","")+" minecraft:book");
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && barrel.countItem(Items.BOOK)==17 && inv.countItem(Items.BOOK)==0
                    && inv.countItem(Items.DIAMOND)==4 && Packs.contents(bot).isEmpty() && Packs.contents(other).isEmpty(),
                    "book route "+bot.brain.debugAction());
            NpcGameTests.done(other);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_focus_storage",timeoutTicks=400)
    public static void focusStorage(GameTestHelper h) { specialty(h,"thaumaturge:focus_pouch","thaumaturge:focus_1"); }

    @GameTest(template="arena",batch="npc_tape_storage",timeoutTicks=400)
    public static void tapeStorage(GameTestHelper h) { specialty(h,"analogaudio:cassette_bag","analogaudio:cassette_tape"); }

    @SuppressWarnings("unchecked")
    private static void recordedTape(ItemStack item,int index) {
        try {
            var supplier = (java.util.function.Supplier<?>)Class.forName("com.palm1.analogaudio.registry.ModDataComponents")
                .getField("CASSETTE_DATA").get(null);
            var type = (net.minecraft.core.component.DataComponentType<Object>)supplier.get();
            var record = Class.forName("com.palm1.analogaudio.item.CassetteData")
                .getConstructor(String.class,String.class,String.class,int.class,float.class,long.class,String.class)
                .newInstance(new java.util.UUID(0,index).toString(),"","Test "+index,0,1f,1000L,new java.util.UUID(0,1).toString());
            item.set(type,record);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static void specialty(GameTestHelper h,String id,String cargo) {
        if (!net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        inv.setItem(0,stack(id));
        inv.add(new ItemStack(Items.COBBLESTONE));
        boolean tape = id.equals("analogaudio:cassette_bag");
        if (tape) {
            inv.setItem(2,stack(cargo));
            h.assertTrue(Packs.stow(bot,s -> s.is(stack(cargo).getItem()))==0,"blank tape accepted");
            inv.setItem(2,ItemStack.EMPTY);
        }
        for (int i=0;i<19;i++) {
            var item = stack(cargo);
            if (tape) recordedTape(item,i);
            item.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Test "+i));
            inv.add(item);
        }
        command(h,"npc stow "+bot.record.name+" "+cargo);
        h.assertTrue(Packs.contents(bot).size()==18 && inv.countItem(stack(cargo).getItem())==1,"capacity "+Packs.contents(bot).size());
        inv.setItem(0,inv.getItem(0).copy());
        h.assertTrue(Packs.fetch(bot,s -> true,2)==2 && Packs.stow(bot,s -> s.is(Items.COBBLESTONE))==0,"filter");
        command(h,"npc route "+bot.record.name+" set "+h.absolutePos(pos).toShortString().replace(",","")+" "+cargo);
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && barrel.countItem(stack(cargo).getItem())==19 && inv.countItem(Items.COBBLESTONE)==1
                && Packs.contents(bot).isEmpty(),"bag delivery "+bot.brain.debugAction());
            var names = new java.util.HashSet<String>();
            for (int i=0;i<barrel.getContainerSize();i++) if (!barrel.getItem(i).isEmpty()) names.add(barrel.getItem(i).getHoverName().getString());
            h.assertTrue(names.size()==19,"lost item names");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_medieval_bag",timeoutTicks=150)
    public static void medievalBag(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("magistuarmory")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var bag = stack("magistuarmory:medieval_bag");
        bag.set(net.minecraft.core.component.DataComponents.CONTAINER,net.minecraft.world.item.component.ItemContainerContents.fromItems(
            java.util.List.of(new ItemStack(Items.DIAMOND,3),new ItemStack(Items.IRON_INGOT,5))));
        inv.setItem(13,bag);
        fillCargo(bot);
        String cmd = "npc unpack "+bot.record.name+" magistuarmory:medieval_bag";
        command(h,cmd);
        h.assertTrue(inv.getItem(13)==bag && inv.countItem(Items.DIAMOND)==0,"opened with no room");
        inv.setItem(12,ItemStack.EMPTY);
        command(h,cmd);
        h.assertTrue(inv.countItem(bag.getItem())==0 && inv.countItem(Items.DIAMOND)==3 && inv.countItem(Items.IRON_INGOT)==5,"bag contents");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template="arena", batch="npc_tide_satchel", timeoutTicks=300)
    public static void fishSatchel(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("tide")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var bag = stack("tide:fish_satchel");
        inv.setItem(0,bag);
        var count = bag.getItem().getClass().getMethod("getFishCount",ItemStack.class);
        inv.add(new ItemStack(Items.COBBLESTONE));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.COBBLESTONE))==0,"satchel accepted stone");
        inv.add(new ItemStack(Items.COD,64));
        inv.add(new ItemStack(Items.SALMON,3));
        Packs.stowCatch(bot,new ItemStack(Items.SALMON),1);
        h.assertTrue(inv.countItem(Items.SALMON)==2 && (int)count.invoke(null,bag)==1,"existing food moved");
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.COD))==63 && inv.countItem(Items.COD)==1
            && (int)count.invoke(null,bag)==64,"satchel capacity");
        inv.setItem(0,bag.copy());
        h.assertTrue(Packs.fetch(bot,s -> s.is(Items.COD),12)==12 && inv.countItem(Items.COD)==13
            && (int)count.invoke(null,inv.getItem(0))==52,"partial cod withdrawal");
        h.assertTrue(Packs.fetch(bot,s -> s.is(Items.SALMON),3)==1 && inv.countItem(Items.SALMON)==3
            && Packs.fetch(bot,s -> s.is(Items.COD),64)==51 && inv.countItem(Items.COD)==64
            && (int)count.invoke(null,inv.getItem(0))==0,"fish accounting");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template="arena",batch="npc_route_satchel",timeoutTicks=500)
    public static void routeSatchelFish(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("tide")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var fish = stack("tide:rainbow_trout");
        fish.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Catch of the day"));
        inv.add(stack("tide:fish_satchel"));
        inv.add(fish.copy());
        inv.add(new ItemStack(Items.COD,6));
        inv.add(new ItemStack(Items.FLINT,5));
        h.assertTrue(Packs.stow(bot,s -> true)==7,"mixed satchel");
        command(h,"npc route "+bot.record.name+" set "+h.absolutePos(pos).toShortString().replace(",","")+" #tide:fish");
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && barrel.countItem(Items.COD)==6 && barrel.countItem(fish.getItem())==1
                && barrel.hasAnyMatching(s -> ItemStack.isSameItemSameComponents(s,fish))
                && inv.countItem(Items.FLINT)==5 && Packs.contents(bot).isEmpty(),"fish delivery "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_tide", timeoutTicks = 3600)
    public static void tideFishing(GameTestHelper h) { fish(h,"tide:iron_fishing_rod",2); }

    @GameTest(template = "arena", batch = "npc_aqua", timeoutTicks = 3600)
    public static void aquaFishing(GameTestHelper h) { fish(h,"aquaculture:iron_fishing_rod",1); }

    @GameTest(template="arena",batch="npc_tide_no_storage",timeoutTicks=230)
    public static void anglingTableRejectsCargo(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("tide")) { h.succeed(); return; }
        var table=new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(table,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("tide:angling_table")));
        var bot=NpcGameTests.spawn(h,4,1,4);
        var line=stack("tide:iron_line");
        bot.getInventory().add(line.copy());
        var home=dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var put=dev.autisnautics.npc.ai.Order.deposit(h.absolutePos(table),"tide:iron_line",1,home);
        bot.brain.accept(put);
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && put.progress==0 && bot.getInventory().countItem(line.getItem())==1
                    && bot.containerMenu==bot.inventoryMenu,"table accepted a deposit");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_tide_table",timeoutTicks=3800)
    public static void packedTideTackle(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        fish(h,"tide:golden_fishing_rod",1);
    }

    @GameTest(template="arena",batch="npc_tide_reuse",timeoutTicks=3800)
    public static void keepTideLine(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        fish(h,"tide:stone_fishing_rod",1);
    }

    @GameTest(template="arena",batch="npc_rigged_aqua",timeoutTicks=3800)
    public static void packedAquaFishing(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        fish(h,"aquaculture:diamond_fishing_rod",1);
    }

    @GameTest(template = "arena", batch = "npc_vanilla_fish", timeoutTicks = 3600)
    public static void vanillaFishing(GameTestHelper h) { fish(h,"minecraft:fishing_rod",1); }

    @GameTest(template = "arena", batch = "npc_packed_fish", timeoutTicks = 3800)
    public static void defendsPackedFishing(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        fish(h,"tide:diamond_fishing_rod",1);
    }

    @GameTest(template = "arena", batch = "npc_spore_fish", timeoutTicks = 3800)
    public static void infectedDrownedFishing(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("spore")) { h.succeed(); return; }
        fish(h,"minecraft:fishing_rod",1,true);
    }

    private static void fish(GameTestHelper h, String id, int count) {
        fish(h,id,count,false);
    }

    private static void fish(GameTestHelper h, String id, int count, boolean infected) {
        if (!id.startsWith("minecraft:") && !net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) { h.succeed(); return; }
        for (int x=0; x<=22; x++) for (int z=0; z<=22; z++) for (int y=0; y<=3; y++)
            h.setBlock(x,y,z,x<5 || x==22 || z==0 || z==22 || y==0
                ? net.minecraft.world.level.block.Blocks.STONE : net.minecraft.world.level.block.Blocks.WATER);
        var bot = NpcGameTests.spawn(h,3,4,11);
        bot.getInventory().clearContent();
        boolean satchel = id.equals("tide:iron_fishing_rod");
        if (satchel) bot.getInventory().add(stack("tide:fish_satchel"));
        var rod = stack(id);
        var rodItem = rod.getItem();
        bot.getInventory().setItem(12,rod);
        boolean packed = id.equals("tide:diamond_fishing_rod");
        var backpack = packed ? stack("sophisticatedbackpacks:backpack") : ItemStack.EMPTY;
        // The pack can spawn Spore infected at an otherwise clear fishing bank.
        bot.getInventory().add(new ItemStack(Items.DIAMOND_SWORD));
        bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,new ItemStack(Items.DIAMOND_CHESTPLATE));
        bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS,new ItemStack(Items.DIAMOND_LEGGINGS));
        if (packed) {
            bot.getInventory().add(backpack.copy());
            h.assertTrue(Packs.stow(bot,s -> s.is(rod.getItem())) == 1,"pack rod");
        }
        boolean[] rigged={false};
        boolean rig = id.equals("aquaculture:diamond_fishing_rod");
        var box = new net.minecraft.core.BlockPos(3,4,13);
        boolean reuse = id.equals("tide:stone_fishing_rod");
        boolean table = reuse || id.equals("tide:golden_fishing_rod");
        if (table) {
            bot.record.autoEquip=true;
            h.setBlock(box,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("tide:angling_table")));
            if (reuse) {
                try {
                    Class.forName("com.li64.tide.data.rods.CustomRodManager")
                        .getMethod("setLine",ItemStack.class,ItemStack.class).invoke(null,rod,stack("tide:iron_line"));
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            }
            bot.getInventory().add(stack("sophisticatedbackpacks:backpack"));
            for (var part : java.util.List.of("copper_line","blue_bobber","fishing_hook","bait"))
                bot.getInventory().add(stack("tide:"+part));
            h.assertTrue(Packs.stow(bot,s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getNamespace().equals("tide"))==5,"pack Tide gear");
        }
        if (rig) {
            bot.record.autoEquip=true;
            h.setBlock(box,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("aquaculture:tackle_box")));
            bot.getInventory().add(stack("sophisticatedbackpacks:backpack"));
            for (var part : java.util.List.of("gold_hook","worm","fishing_line","bobber"))
                bot.getInventory().add(stack("aquaculture:"+part));
            h.assertTrue(Packs.stow(bot,s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getNamespace().equals("aquaculture"))==5,"pack tackle");
        }
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        command(h,"npc fish "+bot.record.name+" "+count);
        var job = bot.record.order;
        var restored = dev.autisnautics.npc.ai.Order.load(job.save());
        h.assertTrue(restored.type == dev.autisnautics.npc.ai.Order.Type.FISH && restored.count == count, "save order");
        var attacker = new net.minecraft.world.entity.Mob[1];
        h.succeedWhen(() -> {
            if (table && !rigged[0] && (bot.isUsingItem() || bot.fishing!=null) && bot.getMainHandItem().is(rodItem)) {
                try {
                    var manager=Class.forName("com.li64.tide.data.rods.CustomRodManager");
                    for (var entry : java.util.Map.of("getLine",reuse ? "iron_line" : "copper_line",
                            "getBobber","blue_bobber","getHook","fishing_hook").entrySet()) {
                        var part=(ItemStack)manager.getMethod(entry.getKey(),ItemStack.class).invoke(null,bot.getMainHandItem());
                        h.assertTrue(part.is(stack("tide:"+entry.getValue()).getItem()),"unexpected attachment "+part);
                    }
                    h.assertTrue((boolean)Class.forName("com.li64.tide.util.BaitUtils")
                            .getMethod("hasBait",net.minecraft.world.item.Item.class,ItemStack.class)
                            .invoke(null,stack("tide:bait").getItem(),bot.getMainHandItem()),"no bait");
                    h.assertTrue(bot.inventoryMenu.getCarried().isEmpty(),"item on cursor");
                    var spare=Packs.contents(bot);
                    h.assertTrue(reuse ? spare.size()==1 && spare.getFirst().is(stack("tide:copper_line").getItem())
                            : spare.isEmpty(),"remaining tackle "+spare);
                    rigged[0]=true;
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            }
            if (rig && !rigged[0] && bot.fishing!=null && bot.getMainHandItem().is(rodItem)) {
                try {
                    var fitted = bot.getMainHandItem();
                    var handler = (net.neoforged.neoforge.items.IItemHandler)rodItem.getClass()
                        .getMethod("getHandler",ItemStack.class).invoke(null,fitted.copy());
                    int i=0;
                    for (var part : java.util.List.of("gold_hook","worm","fishing_line","bobber"))
                        h.assertTrue(handler.getStackInSlot(i++).is(stack("aquaculture:"+part).getItem()),"missing "+part);
                    var be=h.getBlockEntity(box);
                    var storage=(net.neoforged.neoforge.items.IItemHandler)be.getClass().getField("handler").get(be);
                    h.assertTrue(storage.getStackInSlot(0).isEmpty() && Packs.contents(bot).isEmpty(),"rod or tackle left behind");
                    rigged[0]=true;
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            }
            if ((packed || infected) && attacker[0] == null && bot.fishing != null) {
                var type = infected ? BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("spore:inf_drowned"))
                    : net.minecraft.world.entity.EntityType.ZOMBIE;
                var zombie = (net.minecraft.world.entity.Mob)h.spawn(type,new net.minecraft.core.BlockPos(1,4,11));
                zombie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.LEATHER_HELMET));
                zombie.setTarget(bot);
                attacker[0] = zombie;
            }
            if (packed || infected) h.assertTrue(bot.isAlive() && bot.record.entity==bot && attacker[0] != null && !attacker[0].isAlive()
                && attacker[0].getLastHurtByMob() == bot, "fishing defense");
            var cargo = java.util.stream.Stream.concat(bot.getInventory().items.stream(),Packs.contents(bot).stream())
                .filter(s -> !s.isEmpty() && !Packs.isPack(s) && !s.is(rodItem)
                && (!reuse || !s.is(stack("tide:copper_line").getItem()))
                && !s.is(backpack.getItem()) && !s.is(Items.DIAMOND_SWORD) && !s.is(Items.ROTTEN_FLESH)).toList();
            int damage = bot.getInventory().items.stream().filter(s -> s.is(rodItem)).mapToInt(ItemStack::getDamageValue).sum();
            h.assertTrue(job.progress == count && bot.record.order == home && !cargo.isEmpty()
                && bot.fishing == null && damage >= count,
                id+" landed "+job.progress+" cargo "+cargo+" rod damage "+damage+" hook "+bot.fishing+" "+bot.brain.debugAction());
            h.assertTrue(!(rig || table) || rigged[0],"never cast a fitted rod");
            if (satchel) {
                int eligible = 0;
                for (var caught : cargo) {
                    try {
                        if ((boolean)Class.forName("com.li64.tide.registries.items.FishSatchelItem")
                                .getMethod("canPutInSatchel",ItemStack.class).invoke(null,caught)) eligible+=caught.getCount();
                    } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                }
                h.assertTrue(Packs.contents(bot).size()==eligible,"fish outside satchel "+cargo);
                System.out.println("NPC_SATCHEL "+eligible);
            }
            System.out.println("NPC_FISH "+id+" "+cargo+" damage "+damage);
            NpcGameTests.done(bot);
        });
    }

    private static int fillCargo(dev.autisnautics.npc.bot.BotPlayer bot) {
        var inv = bot.getInventory();
        while (inv.getFreeSlot() >= 0) inv.setItem(inv.getFreeSlot(), new ItemStack(Items.FLINT, 64));
        return inv.countItem(Items.FLINT);
    }

    private static int flint(dev.autisnautics.npc.bot.BotPlayer bot) {
        return bot.getInventory().countItem(Items.FLINT) + Packs.contents(bot).stream()
            .filter(s -> s.is(Items.FLINT)).mapToInt(ItemStack::getCount).sum();
    }

    @GameTest(template = "arena", batch = "npc_full_pack_barrel", timeoutTicks = 400)
    public static void fullPackBarrelRoute(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos, net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        barrel.setItem(0, new ItemStack(Items.IRON_ORE, 61));
        for (int i=1; i<barrel.getContainerSize(); i++) barrel.setItem(i, new ItemStack(Items.DIRT,64));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.IRON_ORE, 19));
        h.assertTrue(Packs.stow(bot, s -> s.is(Items.IRON_ORE)) == 19, "pack iron");
        int cargo = fillCargo(bot);
        var target = h.absolutePos(pos);
        bot.record.routes.set(h.getLevel().dimension().location(), target, "#c:ores");
        h.startSequence().thenWaitUntil(() -> h.assertTrue(barrel.countItem(Items.IRON_ORE) == 64
            && bot.record.order == home && inv.countItem(Items.IRON_ORE) == 0 && flint(bot) == cargo
            && Packs.contents(bot).stream().filter(s -> s.is(Items.IRON_ORE)).mapToInt(ItemStack::getCount).sum() == 16,
            "partial barrel delivery " + bot.brain.debugAction()))
            .thenExecute(() -> {
                bot.record.routes.remove(h.getLevel().dimension().location(), "#c:ores");
                inv.setItem(inv.getFreeSlot(), new ItemStack(Items.IRON_ORE,62));
                bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(target,"minecraft:iron_ore",2,home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && inv.countItem(Items.IRON_ORE) == 64
                && barrel.countItem(Items.IRON_ORE) == 62 && flint(bot) == cargo, "partial withdrawal"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_blocked_pack", timeoutTicks = 300)
    public static void blockedPackedDeposit(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos, net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        // Remove pack-specific login gifts so the only loose stacks are protected ammunition.
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.IRON_ORE,13));
        h.assertTrue(Packs.stow(bot, s -> s.is(Items.IRON_ORE)) == 13, "pack iron");
        while (inv.getFreeSlot() >= 0) inv.setItem(inv.getFreeSlot(), new ItemStack(Items.ARROW,64));
        int arrows = inv.countItem(Items.ARROW);
        h.assertTrue(arrows == 35 * 64 && !Packs.freeOneSlot(bot), "expected protected ammunition in all spare slots");
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(h.absolutePos(pos),"minecraft:iron_ore",13,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && barrel.isEmpty() && inv.countItem(Items.ARROW) == arrows
                && Packs.contents(bot).stream().filter(s -> s.is(Items.IRON_ORE)).mapToInt(ItemStack::getCount).sum() == 13,
                "blocked transfer changed cargo " + inv.countItem(Items.ARROW) + " " + Packs.contents(bot) + " " + barrel.countItem(Items.IRON_ORE));
            NpcGameTests.done(bot);
        });
    }

    private static ItemStack stack(String name) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse(name)).getDefaultInstance();
    }

    private static dev.autisnautics.npc.bot.BotPlayer harness(GameTestHelper h, boolean empty) throws Exception {
        ItemStack harness = stack("adventurers_harness:diamond_harness");
        if (harness.isEmpty()) { h.succeed(); return null; }
        for (int x=2; x<15; x++) for (int z=3; z<8; z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h, 4,1,5);
        if (!empty) Class.forName("com.kompot.adventurersharness.harness.HarnessData")
            .getMethod("setCharge", ItemStack.class, int.class, int.class).invoke(null, harness, 5000, 5000);
        bot.getInventory().add(harness.copy());
        h.assertTrue(!Wearables.equip(bot, s -> s.is(harness.getItem())).isEmpty(), "harness not worn");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        return bot;
    }

    private static void command(GameTestHelper h, String text) {
        var server = h.getLevel().getServer();
        try {
            h.assertTrue(server.getCommands().getDispatcher().execute(text,
                server.createCommandSourceStack().withPermission(2)) == 1, text);
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) { throw new IllegalStateException(e); }
    }

    @GameTest(template = "arena", batch = "npc_training", timeoutTicks = 3000)
    public static void earnWildBattleExperience(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("cobblemon")) { h.succeed(); return; }
        for (int x=1; x<=16; x++) for (int z=1; z<=12; z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,5,1,5);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        var cls = Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonProperties");
        var parser = cls.getField("Companion").get(null);
        var parse = parser.getClass().getMethod("parse", String.class);
        var spec = parse.invoke(parser, "pikachu level=25 moves=thunderbolt");
        var member = cls.getMethod("create").invoke(spec);
        var party = Cobble.team(bot);
        h.assertTrue((boolean)party.getClass().getMethod("add", member.getClass()).invoke(party, member), "party setup");
        var experience = member.getClass().getMethod("getExperience");
        int before = (int)experience.invoke(member);
        var fish = parse.invoke(parser, "magikarp level=10");
        var wild = (net.minecraft.world.entity.Mob)cls.getMethod("createEntity", net.minecraft.world.level.Level.class)
            .invoke(fish, h.getLevel());
        wild.setNoAi(true);
        wild.setPos(bot.position().add(4,0,0));
        h.getLevel().addFreshEntity(wild);
        h.runAfterDelay(10, () -> {
            command(h, "npc train " + bot.record.name);
            h.assertTrue(bot.brain.training.active(), "no wild battle");
            h.assertTrue(bot.brain.training.start(bot).contains("busy"), "started duplicate battle");
            h.succeedWhen(() -> {
                try {
                    h.assertTrue((int)experience.invoke(member) > before && !bot.brain.training.active(),
                        "no training XP or still in battle " + bot.brain.debugAction());
                    NpcGameTests.done(bot);
                } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
            });
        });
    }

    @GameTest(template = "arena", batch = "npc_stonecutter", timeoutTicks = 800)
    public static void stonecutCreateStairs(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        for (int x=1;x<=8;x++) for (int z=2;z<=7;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(6,1,4,net.minecraft.world.level.block.Blocks.STONECUTTER);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var stairs = stack("create:cut_calcite_brick_stairs");
        bot.getInventory().add(new ItemStack(Items.CALCITE, 3));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("create:cut_calcite_brick_stairs",2,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(stairs.getItem()) == 2
                && bot.getInventory().countItem(Items.CALCITE) == 1, "stairs=" + bot.getInventory().countItem(stairs.getItem())
                + " calcite=" + bot.getInventory().countItem(Items.CALCITE) + " " + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_smith", timeoutTicks = 800)
    public static void smithNetheriteHarness(GameTestHelper h) {
        smithHarness(h, false);
    }

    @GameTest(template = "arena", batch = "npc_smith_pack", timeoutTicks = 800)
    public static void smithFromBackpack(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        smithHarness(h, true);
    }

    private static void smithHarness(GameTestHelper h, boolean packed) {
        if (!net.neoforged.fml.ModList.get().isLoaded("adventurers_harness")) { h.succeed(); return; }
        for (int x=1;x<=8;x++) for (int z=2;z<=7;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(6,1,4,net.minecraft.world.level.block.Blocks.SMITHING_TABLE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var base = stack("adventurers_harness:diamond_harness");
        var baseItem = base.getItem();
        var named = base.copy();
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Keep"));
        var enchanted = base.copy();
        enchanted.enchant(h.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
            .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 1);
        var upgraded = stack("adventurers_harness:netherite_harness");
        var inv = bot.getInventory();
        inv.setItem(1, named.copy());
        inv.setItem(2, enchanted.copy());
        inv.setItem(12, base);
        inv.setItem(13, new ItemStack(Items.NETHERITE_INGOT));
        inv.setItem(14, new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE));
        if (packed) {
            inv.add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot, s -> s.getComponentsPatch().isEmpty() &&
                (s.is(baseItem) || s.is(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) || s.is(Items.NETHERITE_INGOT))) == 3,
                "pack smithing inputs");
        }
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("adventurers_harness:netherite_harness",1,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && inv.countItem(upgraded.getItem()) == 1
                && inv.countItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE) == 0 && inv.countItem(Items.NETHERITE_INGOT) == 0
                && inv.countItem(baseItem) == 2 && inv.items.stream().anyMatch(s -> ItemStack.matches(s, named))
                && inv.items.stream().anyMatch(s -> ItemStack.matches(s, enchanted)),
                "harness=" + inv.countItem(upgraded.getItem()) + " bases=" + inv.countItem(baseItem)
                + " templates=" + inv.countItem(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE)
                + " ingots=" + inv.countItem(Items.NETHERITE_INGOT) + " " + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_pasta", timeoutTicks = 2600)
    public static void pastaFromBoardAndPot(GameTestHelper h) {
        pasta(h, false);
    }

    @GameTest(template = "arena", batch = "npc_pasta_pack", timeoutTicks = 2600)
    public static void pastaFromBackpack(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        pasta(h, true);
    }

    @GameTest(template = "arena", batch = "npc_mill", timeoutTicks = 1800)
    public static void millWheat(GameTestHelper h) {
        mill(h, true);
    }

    @GameTest(template = "arena", batch = "npc_mill_gravel", timeoutTicks = 1800)
    public static void millGravel(GameTestHelper h) {
        mill(h, false);
    }

    private static void mill(GameTestHelper h, boolean flour) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        for (int x=1;x<=10;x++) for (int z=1;z<=9;z++) for (int y=0;y<=5;y++)
            h.setBlock(x,y,z,x==1 || x==10 || z==1 || z==9 || y==0 || y==5
                ? net.minecraft.world.level.block.Blocks.GLASS : net.minecraft.world.level.block.Blocks.AIR);
        var mill = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:millstone"));
        h.setBlock(4,1,5,mill);
        var other = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
            h.absolutePos(new net.minecraft.core.BlockPos(4,1,5)), net.minecraft.core.Direction.UP);
        if (flour) {
            h.setBlock(4,0,5,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.UP));
            h.assertTrue(other.insertItem(0, new ItemStack(Items.COBBLESTONE), false).isEmpty(), "seed occupied mill");
        }
        h.setBlock(6,1,5,mill);
        h.setBlock(6,0,5,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.UP));
        var bot = NpcGameTests.spawn(h,3,1,5);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var input = flour ? Items.WHEAT : Items.COBBLESTONE;
        var id = flour ? "create:wheat_flour" : "minecraft:gravel";
        var output = stack(id).getItem();
        bot.getInventory().add(new ItemStack(input, 6));
        var seq = h.startSequence();
        if (flour) seq.thenWaitUntil(() -> h.assertTrue(other.extractItem(1,1,true).is(Items.GRAVEL), "no gravel in occupied mill"));
        seq.thenExecuteAfter(40, () -> bot.brain.accept(
            dev.autisnautics.npc.ai.Order.craft(id,3,bot.blockPosition(),8,home)))
            .thenWaitUntil(() -> {
                int used = 6 - bot.getInventory().countItem(input);
                int got = bot.getInventory().countItem(output);
                h.assertTrue(bot.record.order == home && got >= 3 && used >= 1 && used <= 3
                    && (flour ? got <= 5 && got <= 3*used && bot.getInventory().countItem(Items.WHEAT_SEEDS) <= used : got == 3 && used == 3),
                    "mill " + bot.brain.debugAction() + " used=" + used + " got=" + got);
                for (int x : new int[]{4,6}) {
                    var handler = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                        h.absolutePos(new net.minecraft.core.BlockPos(x,1,5)), net.minecraft.core.Direction.UP);
                    for (int i=0; i<handler.getSlots(); i++) {
                        var stored = handler.getStackInSlot(i);
                        if (flour && x == 4 && i == 1)
                            h.assertTrue(stored.is(Items.GRAVEL) && stored.getCount() == 1, "disturbed occupied mill");
                        else h.assertTrue(stored.isEmpty(), "left items in mill");
                    }
                }
            }).thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_press", timeoutTicks = 1200)
    public static void pressIronSheets(GameTestHelper h) {
        press(h, false);
    }

    @GameTest(template = "arena", batch = "npc_press_supply", timeoutTicks = 1400)
    public static void craftChutesFromSupply(GameTestHelper h) {
        press(h, true);
    }

    private static void press(GameTestHelper h, boolean chain) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        for (int x=1;x<=10;x++) for (int z=1;z<=9;z++) for (int y=0;y<=5;y++)
            h.setBlock(x,y,z,x==1 || x==10 || z==1 || z==9 || y==0 || y==5
                ? net.minecraft.world.level.block.Blocks.GLASS : net.minecraft.world.level.block.Blocks.AIR);
        h.setBlock(4,1,5,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:depot")));
        h.setBlock(6,1,5,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:depot")));
        h.setBlock(6,3,5,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:mechanical_press")).defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.NORTH));
        h.setBlock(6,3,6,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.NORTH));
        var bot = NpcGameTests.spawn(h,3,1,5);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var barrelPos = new net.minecraft.core.BlockPos(3,1,3);
        h.setBlock(barrelPos, net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(barrelPos);
        if (chain) {
            h.setBlock(5,1,3,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
            barrel.setItem(0, new ItemStack(Items.IRON_INGOT, 8));
            command(h, "npc supply " + bot.record.name + " set " + h.absolutePos(barrelPos).toShortString().replace(",", "") + " minecraft:iron_ingot");
        } else bot.getInventory().add(new ItemStack(Items.IRON_INGOT, 5));
        var sheet = stack("create:iron_sheet").getItem();
        var chute = stack("create:chute").getItem();
        h.startSequence().thenExecuteAfter(40, () -> bot.brain.accept(
            dev.autisnautics.npc.ai.Order.craft(chain ? "create:chute" : "create:iron_sheet",chain ? 4 : 2,bot.blockPosition(),8,home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(sheet) == (chain ? 0 : 2)
                && bot.getInventory().countItem(Items.IRON_INGOT) == (chain ? 0 : 3)
                && (!chain || bot.getInventory().countItem(chute) == 4 && barrel.getItem(0).getCount() == 5),
                "press " + bot.brain.debugAction()))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    private static void pasta(GameTestHelper h, boolean packed) {
        if (!net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) { h.succeed(); return; }
        for (int x=1;x<13;x++) for (int z=1;z<11;z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(4,1,4,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:cutting_board")));
        h.setBlock(9,1,6,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:stove")).defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true));
        h.setBlock(9,2,6,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:cooking_pot")));
        var bot = NpcGameTests.spawn(h,5,1,5);
        var knife = stack("farmersdelight:iron_knife");
        var knifeItem = knife.getItem();
        var plate = stack("farmersdelight:pasta_with_meatballs");
        bot.getInventory().setItem(12, knife);
        bot.getInventory().add(new ItemStack(Items.BEEF));
        bot.getInventory().add(stack("farmersdelight:wheat_dough"));
        bot.getInventory().add(stack("farmersdelight:tomato").copyWithCount(2));
        bot.getInventory().add(new ItemStack(Items.BOWL, 3));
        var keepsake = new ItemStack(Items.BOWL, 3);
        keepsake.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Family bowls"));
        if (packed) {
            bot.getInventory().add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot, s -> s.is(Items.BEEF) || s.is(Items.BOWL)
                || BuiltInRegistries.ITEM.getKey(s.getItem()).getNamespace().equals("farmersdelight")) == 8, "pack kitchen");
            bot.getInventory().add(keepsake.copy());
        }
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("farmersdelight:pasta_with_meatballs",1,bot.blockPosition(),8,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(plate.getItem()) == 1
                && bot.getInventory().countItem(Items.BEEF) == 0
                && bot.getInventory().items.stream().anyMatch(s -> s.is(knifeItem) && s.getDamageValue() == 2)
                && (!packed || bot.getInventory().items.stream().anyMatch(s -> ItemStack.matches(s, keepsake))),
                "pasta=" + bot.getInventory().countItem(plate.getItem()) + " " + bot.brain.debugAction()
                    + " inventory=" + bot.getInventory().items.stream().filter(s -> !s.isEmpty())
                        .map(s -> s.getHoverName().getString() + " x" + s.getCount() + " dmg" + s.getDamageValue()).toList()
                    + " pack=" + Packs.contents(bot));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_board", timeoutTicks = 1100)
    public static void sliceCabbages(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) { h.succeed(); return; }
        for (int x=1;x<12;x++) for (int z=1;z<10;z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(7,1,5,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:cutting_board")));
        var bot = NpcGameTests.spawn(h,3,1,5);
        var knife = stack("farmersdelight:iron_knife");
        var cabbage = stack("farmersdelight:cabbage");
        var leaf = stack("farmersdelight:cabbage_leaf");
        knife.setDamageValue(3);
        bot.getInventory().setItem(12, knife);
        bot.getInventory().setItem(13, cabbage.copyWithCount(3));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("farmersdelight:cabbage_leaf",4,bot.blockPosition(),8,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(leaf.getItem()) == 4
                && bot.getInventory().countItem(cabbage.getItem()) == 1 && knife.getDamageValue() == 5,
                "leaves=" + bot.getInventory().countItem(leaf.getItem()) + " cabbage=" + bot.getInventory().countItem(cabbage.getItem())
                + " knife damage=" + knife.getDamageValue() + " " + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_cider", timeoutTicks = 1600)
    public static void brewCiderPastOccupiedPot(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) { h.succeed(); return; }
        for (int x=1; x<=10; x++) for (int z=1; z<=9; z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        for (int x : new int[]{5,7}) {
            h.setBlock(x,1,4,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:stove")).defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true));
            h.setBlock(x,2,4,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:cooking_pot")));
        }
        var occupied = h.getBlockEntity(new net.minecraft.core.BlockPos(5,2,4));
        var inv = (net.neoforged.neoforge.items.ItemStackHandler)occupied.getClass().getMethod("getInventory").invoke(occupied);
        inv.setStackInSlot(0, new ItemStack(Items.APPLE, 3));
        var bot = NpcGameTests.spawn(h,4,1,5);
        var cider = stack("farmersdelight:apple_cider");
        bot.getInventory().add(new ItemStack(Items.APPLE, 4));
        bot.getInventory().add(new ItemStack(Items.SUGAR, 2));
        bot.getInventory().add(new ItemStack(Items.GLASS_BOTTLE, 2));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("farmersdelight:apple_cider",2,bot.blockPosition(),7,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(cider.getItem()) == 2
                && bot.getInventory().countItem(Items.APPLE) == 0 && bot.getInventory().countItem(Items.SUGAR) == 0
                && bot.getInventory().countItem(Items.GLASS_BOTTLE) == 0 && inv.getStackInSlot(0).is(Items.APPLE)
                && inv.getStackInSlot(0).getCount() == 3, "cider=" + bot.getInventory().countItem(cider.getItem())
                + " occupied=" + inv.getStackInSlot(0) + " " + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_pot", timeoutTicks = 1600)
    public static void cookTwoBowlsOfRice(GameTestHelper h) { riceDinner(h, false); }

    @GameTest(template = "arena", batch = "npc_paddy_pot", timeoutTicks = 1800)
    public static void cooksFromRicePaddy(GameTestHelper h) { riceDinner(h, true); }

    private static void riceDinner(GameTestHelper h, boolean grow) {
        if (!net.neoforged.fml.ModList.get().isLoaded("farmersdelight")) { h.succeed(); return; }
        for (int x=1; x<=10; x++) for (int z=1; z<=9; z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var pot = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:cooking_pot"));
        h.setBlock(5,1,4,pot);
        h.setBlock(7,1,4,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:stove")).defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT, true));
        h.setBlock(7,2,4,pot);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var rice = stack("farmersdelight:rice");
        var meal = stack("farmersdelight:cooked_rice");
        var root = dev.autisnautics.npc.craft.FieldCrop.RICE.block();
        var paddy = new net.minecraft.core.BlockPos(4,0,6);
        if (grow) {
            h.setBlock(paddy.below(), net.minecraft.world.level.block.Blocks.DIRT);
            h.setBlock(paddy,root);
            var top = (net.minecraft.world.level.block.CropBlock) BuiltInRegistries.BLOCK.get(ResourceLocation.parse("farmersdelight:rice_panicles"));
            h.setBlock(paddy.above(),top.getStateForAge(top.getMaxAge()));
            bot.getInventory().setItem(bot.getInventory().selected, stack("farmersdelight:iron_knife"));
            bot.getInventory().add(new ItemStack(Items.BONE_MEAL,32));
        } else bot.getInventory().add(rice.copyWithCount(3));
        bot.getInventory().add(new ItemStack(Items.BOWL, 3));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("farmersdelight:cooked_rice",2,bot.blockPosition(),7,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && bot.getInventory().countItem(meal.getItem()) == 2
                && bot.getInventory().countItem(Items.BOWL) == 1 && bot.getInventory().countItem(rice.getItem()) == (grow ? 0 : 1)
                && (!grow || h.getBlockState(paddy).is(root) && bot.getInventory().countItem(Items.BONE_MEAL)<32),
                "rice " + bot.getInventory().countItem(rice.getItem()) + " meal " + bot.getInventory().countItem(meal.getItem())
                + " bowls " + bot.getInventory().countItem(Items.BOWL) + " " + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_healer", timeoutTicks = 500)
    public static void healAtMachine(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("cobblemon")) { h.succeed(); return; }
        for (int x=3; x<=8; x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        var cls = Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonProperties");
        var parser = cls.getField("Companion").get(null);
        var spec = parser.getClass().getMethod("parse", String.class).invoke(parser, "wooloo level=5");
        var member = cls.getMethod("create").invoke(spec);
        var party = Cobble.team(bot);
        h.assertTrue((boolean)party.getClass().getMethod("add", member.getClass()).invoke(party, member), "party setup");
        var health = member.getClass().getMethod("getCurrentHealth");
        var max = member.getClass().getMethod("getMaxHealth").invoke(member);
        member.getClass().getMethod("setCurrentHealth", int.class).invoke(member, 1);
        var pos = new net.minecraft.core.BlockPos(7,1,4);
        h.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("cobblemon:healing_machine")));
        var machine = h.getBlockEntity(pos);
        machine.getClass().getMethod("setHealingCharge", float.class).invoke(machine, 6f);
        for (int y=1; y<=3; y++) h.setBlock(5,y,4,net.minecraft.world.level.block.Blocks.STONE);
        h.assertTrue(Cobble.heal(bot).contains("can't reach"), "used healer through wall");
        for (int y=1; y<=3; y++) h.setBlock(5,y,4,net.minecraft.world.level.block.Blocks.AIR);
        h.runAfterDelay(10, () -> {
            String result = Cobble.heal(bot);
            h.assertTrue(result.contains("is healing"), result);
            h.succeedWhen(() -> {
                try {
                    h.assertTrue(max.equals(health.invoke(member)), "party did not recover");
                    NpcGameTests.done(bot);
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            });
        });
    }

    @GameTest(template = "arena", batch = "npc_capture", timeoutTicks = 360)
    public static void captureWildPokemon(GameTestHelper h) throws Exception { capture(h,false); }

    @GameTest(template = "arena", batch = "npc_capture_pack", timeoutTicks = 360)
    public static void packedCapture(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        capture(h,true);
    }

    private static void capture(GameTestHelper h, boolean packed) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("cobblemon")) { h.succeed(); return; }
        for (int x=2; x<=10; x++) for (int z=2; z<=6; z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        var cls = Class.forName("com.cobblemon.mod.common.api.pokemon.PokemonProperties");
        var parser = cls.getField("Companion").get(null);
        var spec = parser.getClass().getMethod("parse", String.class).invoke(parser, "wooloo level=5");
        var wild = (net.minecraft.world.entity.Mob)cls.getMethod("createEntity", net.minecraft.world.level.Level.class)
            .invoke(spec, h.getLevel());
        wild.setNoAi(true);
        wild.setPos(bot.position().add(3,0,0));
        h.getLevel().addFreshEntity(wild);
        var pokemon = wild.getClass().getMethod("getPokemon").invoke(wild);
        var uuid = pokemon.getClass().getMethod("getUuid");
        var id = uuid.invoke(pokemon);
        var master = stack("cobblemon:master_ball");
        bot.getInventory().clearContent();
        bot.getInventory().setItem(11, master.copyWithCount(2));
        var inv = bot.getInventory();
        if (packed) {
            inv.add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot,s -> s.is(master.getItem())) == 2,"pack balls");
            for (int i=0;i<inv.items.size();i++) if (inv.getItem(i).isEmpty()) inv.setItem(i,new ItemStack(Items.COBBLESTONE,64));
        }
        java.util.function.ToIntFunction<net.minecraft.world.item.Item> inPack = item -> Packs.contents(bot).stream()
                .filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
        String request = "npc catch "+bot.record.name;
        command(h,request);
        h.assertTrue(inv.countItem(master.getItem()) == (packed ? 0 : 2) && inPack.applyAsInt(master.getItem()) == (packed ? 2 : 0),
                "moved master ball without selection");
        if (packed) {
            bot.getCooldowns().addCooldown(master.getItem(),5);
            command(h,request+" cobblemon:master_ball");
            h.assertTrue(inPack.applyAsInt(master.getItem())==2 && inv.countItem(Items.COBBLESTONE)==35*64,"unpacked during cooldown");
        }
        h.runAfterDelay(12, () -> {
            command(h,request+" cobblemon:master_ball");
            h.assertTrue(inv.countItem(master.getItem()) == (packed ? 0 : 1)
                    && inPack.applyAsInt(master.getItem()) == (packed ? 1 : 0), "expected exactly one throw");
            h.succeedWhen(() -> {
                try {
                    for (var member : Cobble.team(bot)) {
                        if (!id.equals(uuid.invoke(member))) continue;
                        h.assertTrue(inv.countItem(master.getItem()) + inPack.applyAsInt(master.getItem()) == 1, "incorrect ball count");
                        if (packed) h.assertTrue(inv.countItem(Items.COBBLESTONE) + inPack.applyAsInt(Items.COBBLESTONE) == 35*64,
                                "lost cargo making room");
                        h.assertTrue(Cobble.roster(bot).contains("Lv. 5 "), "missing party member");
                        NpcGameTests.done(bot);
                        return;
                    }
                    h.fail("capture did not reach party");
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            });
        });
    }

    @GameTest(template="arena",batch="npc_trap_path",timeoutTicks=400)
    public static void trapDetour(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("cataclysm")) { h.succeed(); return; }
        for (int x=1;x<=17;x++) for (int z=1;z<=15;z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var trap=BuiltInRegistries.BLOCK.get(ResourceLocation.parse("cataclysm:sandstone_ignite_trap"));
        for (int x=6;x<=10;x++) for (int z=6;z<=10;z++) h.setBlock(x,0,z,trap);
        var bot=NpcGameTests.spawn(h,3,1,8);
        var dest=h.absolutePos(new net.minecraft.core.BlockPos(14,1,8));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(dest));
        boolean[] detour={false};
        var origin=h.absolutePos(net.minecraft.core.BlockPos.ZERO);
        h.onEachTick(() -> {
            var rel=bot.blockPosition().subtract(origin);
            if (rel.getX()>=6 && rel.getX()<=10) {
                h.assertTrue(rel.getZ()<6 || rel.getZ()>10,"entered trap field "+rel);
                detour[0]=true;
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(detour[0] && bot.blockPosition().equals(dest) && !bot.isOnFire(),"no safe detour "+bot.blockPosition());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_swing_coil",timeoutTicks=240)
    public static void swingAvoidsCoil(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("createaddition")) { h.succeed(); return; }
        swingGap(h,false,12,true);
    }

    @GameTest(template="arena",batch="npc_harness_swing",timeoutTicks=300)
    public static void harnessSwing(GameTestHelper h) throws Exception { swingGap(h,false,8); }

    @GameTest(template="arena",batch="npc_harness_cancel",timeoutTicks=300)
    public static void cancelHarnessSwing(GameTestHelper h) throws Exception { swingGap(h,true,8); }

    @GameTest(template="arena",batch="npc_harness_short",timeoutTicks=300)
    public static void shortHarnessSwing(GameTestHelper h) throws Exception { swingGap(h,false,6); }

    @GameTest(template="arena",batch="npc_harness_long",timeoutTicks=300)
    public static void longHarnessSwing(GameTestHelper h) throws Exception { swingGap(h,false,12); }

    private static void swingGap(GameTestHelper h, boolean cancel, int distance) throws Exception {
        swingGap(h,cancel,distance,false);
    }

    @GameTest(template="arena",batch="npc_harness_bridge",timeoutTicks=360)
    public static void prefersSwingToBridge(GameTestHelper h) throws Exception {
        swingGap(h,false,8,false,4);
    }

    private static void swingGap(GameTestHelper h, boolean cancel, int distance, boolean coil) throws Exception {
        swingGap(h,cancel,distance,coil,0);
    }

    private static void swingGap(GameTestHelper h, boolean cancel, int distance, boolean coil, int walkAfter) throws Exception {
        var bot = harness(h,false);
        if (bot==null) return;
        if (!cancel && !coil) bot.getInventory().add(new ItemStack(Items.COBBLESTONE,16));
        for (int x=2;x<=distance+9;x++) for (int z=3;z<=7;z++)
            if (x<=4 || x>=distance+4) h.setBlock(x,5,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(4+distance/2,13,5,net.minecraft.world.level.block.Blocks.STONE);
        var from = h.absolutePos(new net.minecraft.core.BlockPos(4,6,5));
        var to = from.offset(distance+walkAfter,0,0);
        if (coil) h.setBlock(10,9,7,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("createaddition:tesla_coil"))
                .defaultBlockState().setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING,
                        net.minecraft.core.Direction.DOWN));
        bot.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(from));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(from));
        if (coil) {
            h.runAfterDelay(8,() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(to)));
            h.onEachTick(() -> h.assertTrue(dev.autisnautics.npc.compat.HarnessSwing.anchor(bot)==null
                    && bot.getX()<from.getX()+1,"launched into coil field"));
            h.runAtTickTime(140,() -> { NpcGameTests.done(bot); h.succeed(); });
            return;
        }
        h.runAfterDelay(8,() -> {
            bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(to));
            int[] held = {0};
            boolean[] released = {false};
            h.succeedWhen(() -> {
                boolean active = dev.autisnautics.npc.compat.HarnessSwing.anchor(bot)!=null;
                if (active && !bot.onGround()) held[0]++;
                if (cancel) {
                    h.assertTrue(held[0]>=2,"waiting for swing");
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
                    h.assertTrue(dev.autisnautics.npc.compat.HarnessSwing.anchor(bot)==null,"rope still attached");
                    NpcGameTests.done(bot);
                    return;
                }
                if (!active && held[0]>=4 && !bot.onGround()) released[0]=true;
                h.assertTrue(bot.getInventory().countItem(Items.COBBLESTONE)==16,"placed bridge before swing");
                h.assertTrue(released[0] && bot.onGround() && !active && bot.getX()>=to.getX()
                        && bot.getY()>=to.getY() && bot.getX()<to.getX()+2.5 && bot.getHealth()==bot.getMaxHealth(),"swing held "+held[0]+" ticks, ended "+bot.blockPosition().subtract(from));
                NpcGameTests.done(bot);
            });
        });
    }

    @GameTest(template = "arena", batch = "npc_zip", timeoutTicks = 120)
    public static void quickHarnessPull(GameTestHelper h) throws Exception { pullTest(h,false); }

    @GameTest(template = "arena", batch = "npc_fuel_pulltest", timeoutTicks = 200)
    public static void packedHarnessPull(GameTestHelper h) throws Exception { pullTest(h,true); }

    private static void pullTest(GameTestHelper h, boolean refuel) throws Exception {
        var bot = harness(h,refuel);
        if (bot == null) return;
        if (refuel) {
            bot.getInventory().add(new ItemStack(Items.COAL,3));
            if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { NpcGameTests.done(bot); h.succeed(); return; }
            bot.getInventory().add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.COAL)) == 3,"pack fuel");
        }
        for (int y=1; y<9; y++) h.setBlock(14,y,5,net.minecraft.world.level.block.Blocks.STONE);
        h.runAfterDelay(8, () -> {
            var pull = GrappleTool.TOOLS.stream().filter(t -> t.ready(bot) && t.flingSpeed() > 0)
                .min(java.util.Comparator.comparingDouble(GrappleTool::flingSpeed)).orElseThrow();
            if (refuel) h.assertTrue(Packs.contents(bot).stream().filter(s -> s.is(Items.COAL))
                    .mapToInt(ItemStack::getCount).sum()==3,"planning spent fuel");
            bot.setYRot(-90);
            bot.setXRot(-12);
            double start = bot.getX();
            h.assertTrue(pull.fire(bot) && !pull.tick(bot, bot.position()), "quick pull started a charge");
            h.succeedWhen(() -> {
                h.assertTrue(bot.getX() > start + 1.0, "quick hook did not pull bot toward wall");
                if (refuel) h.assertTrue(bot.getInventory().countItem(Items.COAL) + Packs.contents(bot).stream()
                        .filter(s -> s.is(Items.COAL)).mapToInt(ItemStack::getCount).sum()==2,"expected one fuel item");
                NpcGameTests.done(bot);
            });
        });
    }

    @GameTest(template = "arena", batch = "npc_sling", timeoutTicks = 160)
    public static void chargedHarnessLaunch(GameTestHelper h) throws Exception { slingTest(h,false); }

    @GameTest(template = "arena", batch = "npc_fuel_slingtest", timeoutTicks = 200)
    public static void packedHarnessLaunch(GameTestHelper h) throws Exception { slingTest(h,true); }

    private static void slingTest(GameTestHelper h, boolean refuel) throws Exception {
        var bot = harness(h,refuel);
        if (bot == null) return;
        if (refuel) {
            bot.getInventory().add(new ItemStack(Items.CHARCOAL,3));
            if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { NpcGameTests.done(bot); h.succeed(); return; }
            bot.getInventory().add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.CHARCOAL)) == 3,"pack fuel");
        }
        for (int y = 1; y < 9; y++) h.setBlock(14,y,5,net.minecraft.world.level.block.Blocks.STONE);
        h.runAfterDelay(8, () -> {
            var sling = GrappleTool.TOOLS.stream().filter(t -> t.ready(bot) && t.flingSpeed() > 0)
                .max(java.util.Comparator.comparingDouble(GrappleTool::flingSpeed)).orElseThrow();
            if (refuel) h.assertTrue(Packs.contents(bot).stream().filter(s -> s.is(Items.CHARCOAL))
                    .mapToInt(ItemStack::getCount).sum()==3,"planning spent fuel");
            bot.setYRot(-90);
            bot.setXRot(-12);
            h.assertTrue(sling.fire(bot), "could not fire hook");
            h.succeedWhen(() -> {
                boolean holding = sling.tick(bot, bot.position());
                h.assertTrue(!holding && bot.getDeltaMovement().x > 1, "no charged launch");
                if (refuel) h.assertTrue(bot.getInventory().countItem(Items.CHARCOAL) + Packs.contents(bot).stream()
                        .filter(s -> s.is(Items.CHARCOAL)).mapToInt(ItemStack::getCount).sum()==2,"expected one fuel item");
                NpcGameTests.done(bot);
            });
        });
    }

    @GameTest(template = "arena", batch = "npc_climb_harness")
    public static void climbWithHarness(GameTestHelper h) throws Exception { climbTest(h,false); }

    @GameTest(template = "arena", batch = "npc_fuel_climbtest", timeoutTicks = 200)
    public static void refuelHarnessClimb(GameTestHelper h) throws Exception { climbTest(h,true); }

    @GameTest(template = "arena", batch = "npc_prefer_climb", timeoutTicks = 450)
    public static void prefersHarnessToTower(GameTestHelper h) throws Exception { towerChoice(h,false); }

    @GameTest(template = "arena", batch = "npc_unpowered_tower", timeoutTicks = 600)
    public static void emptyHarnessTowers(GameTestHelper h) throws Exception { towerChoice(h,true); }

    private static void towerChoice(GameTestHelper h, boolean empty) throws Exception {
        var bot = harness(h,empty);
        if (bot == null) return;
        for (int y=1; y<=4; y++) for (int z=3; z<=7; z++)
            h.setBlock(5,y,z,net.minecraft.world.level.block.Blocks.BEDROCK);
        var goal = h.absolutePos(new net.minecraft.core.BlockPos(5,5,5));
        bot.getInventory().add(new ItemStack(Items.DIRT,16));
        boolean[] used = {false};
        h.runAfterDelay(8, () -> bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(goal)));
        h.succeedWhen(() -> {
            used[0] |= bot.brain.nav.state()==dev.autisnautics.npc.ai.Navigator.State.GRAPPLING;
            int left = bot.getInventory().countItem(Items.DIRT);
            h.assertTrue(bot.onGround() && bot.getY()>=goal.getY() && bot.position().distanceTo(
                net.minecraft.world.phys.Vec3.atBottomCenterOf(goal))<1.2 && (empty ? left<16 : used[0] && left==16),
                "tower choice "+bot.blockPosition().subtract(goal)+" dirt "+left+" used "+used[0]);
            NpcGameTests.done(bot);
        });
    }

    private static void climbTest(GameTestHelper h, boolean refuel) throws Exception {
        var bot = harness(h,refuel);
        if (bot == null) return;
        if (refuel) {
            bot.getInventory().add(new ItemStack(Items.COAL,3));
        }
        for (int y = 1; y <= 4; y++) for (int z = 3; z < 8; z++)
            h.setBlock(5,y,z,net.minecraft.world.level.block.Blocks.STONE);
        var climb = new HarnessClimb();
        double start = bot.getY();
        h.runAfterDelay(8, () -> {
            h.assertTrue(climb.start(bot, bot.position().add(1,4,0)), "climbing mode unavailable");
            h.succeedWhen(() -> {
                if (climb.active()) climb.tick(bot);
                h.assertTrue(bot.getY() > start + 3, "did not climb wall, rise " + (bot.getY()-start));
                climb.stop(bot);
                if (refuel) h.assertTrue(bot.getInventory().countItem(Items.COAL) + Packs.contents(bot).stream()
                        .filter(s -> s.is(Items.COAL)).mapToInt(ItemStack::getCount).sum()==2,"expected one fuel item");
                NpcGameTests.done(bot);
            });
        });
    }

    @GameTest(template = "arena", batch = "npc_vault", timeoutTicks = 400)
    public static void createStorageAndDanger(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        for (String id : java.util.List.of("crushing_wheel", "crushing_wheel_controller", "mechanical_saw", "mechanical_drill")) {
            var state = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:" + id)).defaultBlockState();
            h.assertTrue(dev.autisnautics.npc.ai.Snapshots.isDanger(state), "missed hazard " + id);
        }
        var missed=new java.util.ArrayList<String>();
        for (String id : java.util.List.of("create:lit_blaze_burner", "createaddition:liquid_blaze_burner",
                "createaddition:tesla_coil", "createaddition:barbed_wire", "create_enchantment_industry:mechanical_grindstone",
                "createdieselgenerators:burner", "create_submarine:underwater_mine", "create_abyss:magma",
                "immersiveengineering:razor_wire", "immersiveengineering:crusher", "immersiveengineering:sawmill", "immersiveengineering:tesla_coil",
                "neovitae:spike_trap", "neovitae:spikes", "supplementaries:bamboo_spikes", "alexscaves:tesla_bulb",
                "cataclysm:end_stone_teleport_trap_bricks",
                "cataclysm:obsidian_explosion_trap_bricks",
                "cataclysm:purpur_void_rune_trap_block",
                "cataclysm:sandstone_falling_trap",
                "cataclysm:sandstone_ignite_trap",
                "cataclysm:sandstone_poison_dart_trap",
                "the_beyond:bleeding_thorn",
                "the_beyond:blinding_thorn",
                "alexscaves:acid",
                "spore:acid",
                "powergrid:acid",
                "nuclearcraftneohaul:hydrofluoric_acid",
                "nuclearcraftneohaul:sulfuric_acid")) {
            var key = ResourceLocation.parse(id);
            if (!net.neoforged.fml.ModList.get().isLoaded(key.getNamespace())) continue;
            var state = BuiltInRegistries.BLOCK.get(key).defaultBlockState();
            if (!dev.autisnautics.npc.ai.Snapshots.isDanger(state)) missed.add(id);
        }
        h.assertTrue(missed.isEmpty(),"missed hazards "+missed);
        var vault = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:item_vault"));
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(pos, vault);
        var bot = NpcGameTests.spawn(h, 4,1,4);
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 19));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var at = h.absolutePos(pos);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(at, "minecraft:diamond", 12, home));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 7, "vault insert"))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at, "minecraft:diamond", 5, home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 12, "vault extract"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_dynamic_dish", timeoutTicks = 200)
    public static void eatsOneServingOfFriedRice(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("cuisinedelight")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var dish = stack("cuisinedelight:fried_rice");
        var dishItem = dish.getItem();
        var data = Class.forName("dev.xkmc.cuisinedelight.content.logic.CookedFoodData");
        var foodType = Class.forName("dev.xkmc.cuisinedelight.content.logic.FoodType");
        var types = new java.util.LinkedHashSet<>();
        types.add(foodType.getField("CARB").get(null));
        var parts = new java.util.ArrayList<>();
        parts.add(Class.forName(data.getName() + "$Entry")
            .getConstructor(ItemStack.class, int.class, boolean.class, boolean.class, boolean.class)
            .newInstance(stack("farmersdelight:rice"), 2, false, false, false));
        var result = data.getConstructor(int.class,int.class,int.class,int.class,java.util.LinkedHashSet.class,java.util.ArrayList.class)
            .newInstance(2,2,8,100,types,parts);
        var base = Class.forName("dev.xkmc.cuisinedelight.content.item.BaseFoodItem");
        base.getMethod("setData",ItemStack.class,data).invoke(null,dish,result);
        var read = base.getMethod("getData",ItemStack.class);
        var size = data.getMethod("size");
        h.assertTrue(dish.getFoodProperties(bot).canAlwaysEat() && !Packs.isGoods(bot,dish), "perfect meal treated as cargo");
        bot.getInventory().clearContent();
        bot.getInventory().add(dish);
        bot.getFoodData().setFoodLevel(14);
        bot.getFoodData().setSaturation(0);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        h.succeedWhen(() -> {
            h.assertTrue(bot.getFoodData().getFoodLevel() > 14, "did not eat prepared rice");
            var remaining = bot.getInventory().items.stream().filter(s -> s.is(dishItem)).findFirst().orElse(ItemStack.EMPTY);
            h.assertTrue(!remaining.isEmpty(), "lost second serving");
            try {
                h.assertTrue((int)size.invoke(read.invoke(null,remaining)) == 1, "incorrect serving count");
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_packed_lunch", timeoutTicks = 280)
    public static void packedLunchDuringTravel(GameTestHelper h) {
        packedFood(h, false);
    }

    @GameTest(template = "arena", batch = "npc_packed_heal", timeoutTicks = 280)
    public static void packedHealingAtFullHunger(GameTestHelper h) {
        packedFood(h, true);
    }

    private static void packedFood(GameTestHelper h, boolean emergency) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("sophisticatedbackpacks") || !mods.isLoaded("farmersdelight")) { h.succeed(); return; }
        for (int x=1;x<=17;x++) for (int z=2;z<=6;z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h, 3,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.GOLDEN_APPLE, 8));
        var meal = stack("farmersdelight:pasta_with_meatballs").getItem();
        inv.add(new ItemStack(meal, 2));
        h.assertTrue(Packs.stow(bot, s -> s.is(Items.GOLDEN_APPLE) || s.is(meal)) == 10, "pack rations");
        var stew = new ItemStack(Items.SUSPICIOUS_STEW);
        stew.set(net.minecraft.core.component.DataComponents.SUSPICIOUS_STEW_EFFECTS,
                new net.minecraft.world.item.component.SuspiciousStewEffects(java.util.List.of(
                    new net.minecraft.world.item.component.SuspiciousStewEffects.Entry(net.minecraft.world.effect.MobEffects.POISON, 200))));
        inv.add(stew);
        for (int i=0;i<36;i++) if (inv.getItem(i).isEmpty()) inv.setItem(i, new ItemStack(Items.DIAMOND, 64));
        int diamonds = inv.countItem(Items.DIAMOND);
        bot.getFoodData().setFoodLevel(emergency ? 20 : 11);
        bot.getFoodData().setSaturation(0);
        if (emergency) bot.setHealth(6);
        var end = h.absolutePos(new net.minecraft.core.BlockPos(14,1,4));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(end));
        h.succeedWhen(() -> {
            var packed = Packs.contents(bot);
            h.assertTrue(bot.blockPosition().closerThan(end, 1.5), "did not resume travel");
            h.assertTrue(inv.countItem(Items.SUSPICIOUS_STEW) == 1 && !bot.hasEffect(net.minecraft.world.effect.MobEffects.POISON),
                "unsafe stew");
            h.assertTrue(inv.countItem(Items.DIAMOND) == diamonds - 64
                && packed.stream().filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 64, "cargo changed");
            h.assertTrue(packed.stream().filter(s -> s.is(Items.GOLDEN_APPLE)).mapToInt(ItemStack::getCount).sum() == (emergency ? 7 : 8)
                && packed.stream().filter(s -> s.is(meal)).mapToInt(ItemStack::getCount).sum() == (emergency ? 2 : 1)
                && inv.countItem(Items.GOLDEN_APPLE) == 0 && inv.countItem(meal) == 0, "rations " + packed);
            h.assertTrue(emergency ? bot.hasEffect(net.minecraft.world.effect.MobEffects.ABSORPTION)
                : bot.getFoodData().getFoodLevel() > 14 && inv.countItem(Items.BOWL) == 1, "meal effect or container missing");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_packed_wearables", timeoutTicks = 220)
    public static void autoEquipPackedWearables(GameTestHelper h) throws Exception {
        packedWearables(h, true);
    }

    @GameTest(template = "arena", batch = "npc_packed_explicit", timeoutTicks = 220)
    public static void selectPackedWearables(GameTestHelper h) throws Exception {
        packedWearables(h, false);
    }

    private static void packedWearables(GameTestHelper h, boolean automatic) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("artifacts") || !mods.isLoaded("sophisticatedbackpacks")
                || !mods.isLoaded("adventurers_harness")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        command(h, "npc equip " + bot.record.name + " sophisticatedbackpacks:backpack");
        h.assertTrue(Packs.has(bot) && inv.getFreeSlot() == 0, "missing worn backpack");
        var harness = stack("adventurers_harness:diamond_harness");
        Class.forName("com.kompot.adventurersharness.harness.HarnessData")
            .getMethod("setCharge", ItemStack.class, int.class, int.class).invoke(null, harness, 3700, 5000);
        var scarf = stack("artifacts:lucky_scarf");
        var bound = new ItemStack(Items.DIAMOND_HELMET);
        bound.enchant(h.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
            .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.BINDING_CURSE), 1);
        inv.add(harness.copy());
        inv.add(scarf.copy());
        inv.add(bound.copy());
        inv.add(new ItemStack(Items.IRON_BOOTS));
        h.assertTrue(Packs.stow(bot, s -> true) == 4, "packing failed");
        for (int i=0; i<36; i++) inv.setItem(i, new ItemStack(Items.DIAMOND, 64));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        if (automatic) command(h, "npc autoequip " + bot.record.name + " true");
        else {
            command(h, "npc equip " + bot.record.name + " artifacts:lucky_scarf");
            h.assertTrue(Packs.contents(bot).size() == 3 && Wearables.slots(bot).stream()
                .anyMatch(s -> s.get().is(scarf.getItem())), "targeted equip took unrelated gear");
            command(h, "npc equip " + bot.record.name);
        }
        h.succeedWhen(() -> {
            h.assertTrue(ItemStack.matches(bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST), harness),
                "charged harness missing or modified");
            h.assertTrue(Wearables.slots(bot).stream().filter(s -> s.get().is(scarf.getItem())).count() == 1,
                "scarf missing or duplicated");
            h.assertTrue(bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET).is(Items.IRON_BOOTS)
                || Wearables.slots(bot).stream().anyMatch(s -> s.get().is(Items.IRON_BOOTS)), "boots missing");
            var left = Packs.contents(bot);
            h.assertTrue(left.size() == 1 && ItemStack.matches(left.getFirst(), bound)
                && inv.countItem(Items.DIAMOND) == 36*64, "binding or cargo changed: " + left);
            if (automatic) command(h, "npc autoequip " + bot.record.name + " false");
            command(h, "npc unequip " + bot.record.name + " artifacts:lucky_scarf");
            h.assertTrue(Packs.contents(bot).size() == 2 && Wearables.slots(bot).stream()
                .noneMatch(s -> s.get().is(scarf.getItem())), "targeted unequip failed");
            command(h, "npc unequip " + bot.record.name);
            var stored = Packs.contents(bot);
            h.assertTrue(stored.size() == 4 && stored.stream().anyMatch(s -> ItemStack.matches(s, harness))
                && stored.stream().anyMatch(s -> ItemStack.matches(s, bound))
                && stored.stream().anyMatch(s -> s.is(scarf.getItem()))
                && stored.stream().anyMatch(s -> s.is(Items.IRON_BOOTS))
                && bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).isEmpty()
                && inv.countItem(Items.DIAMOND) == 36*64, "round trip lost gear or cargo: " + stored);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_mod_pack")
    public static void wornPackAndArtifact(GameTestHelper h) {
        ItemStack pack = stack("sophisticatedbackpacks:backpack");
        if (pack.isEmpty()) { h.succeed(); return; }
        var bot = NpcGameTests.spawn(h, 3,1,3);
        var inv = bot.getInventory();
        // Autisnautics already grants a backpack on first login.
        if (inv.countItem(pack.getItem()) == 0) inv.add(pack.copy());
        inv.add(new ItemStack(Items.DIAMOND_HELMET));
        var scarf = stack("artifacts:lucky_scarf");
        int expected = scarf.isEmpty() ? 2 : 3;
        if (!scarf.isEmpty()) inv.add(scarf.copy());
        h.assertTrue(Wearables.equip(bot, s -> s.is(Items.DIAMOND_HELMET) || s.is(pack.getItem()) || s.is(scarf.getItem())).size() == expected,
            "could not wear pack, armor and scarf: " + inv.items);
        inv.add(new ItemStack(Items.DIAMOND, 19));
        h.assertTrue(Packs.stow(bot, s -> s.is(Items.DIAMOND)) == 19, "stow failed");
        h.assertTrue(Packs.fetch(bot, s -> s.is(Items.DIAMOND), 7) == 7, "partial fetch failed");
        h.assertTrue(inv.countItem(Items.DIAMOND) == 7 && Packs.contents(bot).stream()
            .filter(s -> s.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum() == 12, "pack accounting");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_supp_quiver")
    public static void supplementariesQuiver(GameTestHelper h) { portable(h,"supplementaries:quiver","minecraft:arrow",true); }

    @GameTest(template = "arena", batch = "npc_quark_tool", timeoutTicks = 280)
    public static void quarkTool(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("quark")) { h.succeed(); return; }
        packedPickaxe(h,"quark:backpack",true);
    }

    @GameTest(template="arena",batch="npc_sack_pick",timeoutTicks=500)
    public static void sackPickaxe(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("supplementaries")) { h.succeed(); return; }
        packedPickaxe(h,"supplementaries:sack",false);
    }

    @GameTest(template="arena",batch="npc_bundle_pick",timeoutTicks=500)
    public static void bundlePickaxe(GameTestHelper h) { packedPickaxe(h,"minecraft:bundle",false); }

    @GameTest(template = "arena", batch = "npc_warrior_arms", timeoutTicks = 200)
    public static void warriorArms(GameTestHelper h) throws Exception {
        warrior(h,"adventurers_harness:netherite_warrior_harness");
    }

    @GameTest(template = "arena", batch = "npc_portal_arms", timeoutTicks = 200)
    public static void portalWarriorArms(GameTestHelper h) throws Exception {
        warrior(h,"adventurers_harness_portals:diamond_warrior_harness");
    }

    @GameTest(template = "arena", batch = "npc_thaum_arms", timeoutTicks = 200)
    public static void thaumWarriorArms(GameTestHelper h) throws Exception {
        warrior(h,"adventurers_harness_portals:thaumaturge_warrior_harness");
    }

    @GameTest(template = "arena", batch = "npc_psi_arms", timeoutTicks = 200)
    public static void psiWarriorArms(GameTestHelper h) throws Exception {
        warrior(h,"adventurers_harness_portals:psi_warrior_harness");
    }

    @GameTest(template = "arena", batch = "npc_diamond_arms")
    public static void ordinaryHarnessCombat(GameTestHelper h) throws Exception {
        var bot = harness(h,false);
        if (bot == null) return;
        var worn = (ItemStack)Class.forName("com.kompot.adventurersharness.harness.WornHarness")
                .getMethod("find",net.minecraft.world.entity.LivingEntity.class).invoke(null,bot);
        command(h,"npc toggle "+bot.record.name+" adventurers_harness:diamond_harness");
        var data = Class.forName("com.kompot.adventurersharness.harness.HarnessData");
        h.assertTrue(!(boolean)data.getMethod("combat",ItemStack.class).invoke(null,worn),"ordinary tier combat enabled");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_arm_bow", timeoutTicks = 280)
    public static void harnessBow(GameTestHelper h) throws Exception { rangedHarness(h,false); }

    @GameTest(template = "arena", batch = "npc_arm_crossbow", timeoutTicks = 280)
    public static void harnessCrossbow(GameTestHelper h) throws Exception { rangedHarness(h,true); }

    private static void rangedHarness(GameTestHelper h,boolean crossbow) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("adventurers_harness") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=1;x<=20;x++) for (int z=2;z<=9;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,5);
        var inv = bot.getInventory();
        inv.clearContent();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        bot.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED).setBaseValue(0);
        var id = "adventurers_harness:netherite_warrior_harness";
        var item = stack(id);
        var data = Class.forName("com.kompot.adventurersharness.harness.HarnessData");
        data.getMethod("setCharge",ItemStack.class,int.class,int.class).invoke(null,item,5000,5000);
        inv.add(item.copy());
        command(h,"npc equip "+bot.record.name+" "+id);
        var worn = (ItemStack)Class.forName("com.kompot.adventurersharness.harness.WornHarness")
                .getMethod("find",net.minecraft.world.entity.LivingEntity.class).invoke(null,bot);
        var mode = data.getMethod("rangedOn",ItemStack.class);
        var target = data.getMethod("setTargeting",ItemStack.class,int.class);
        var weapon = crossbow ? Items.CROSSBOW : Items.BOW;
        String name = " minecraft:"+(crossbow ? "crossbow":"bow");
        String load = "npc harnessranged "+bot.record.name;
        String unload = "npc harnessunload "+bot.record.name;
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(weapon));
        inv.add(new ItemStack(Items.ARROW,24));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.ARROW)||s.is(weapon))==25,"pack arsenal");
        command(h,load+name);
        command(h,load+" minecraft:arrow");
        h.assertTrue(Packs.contents(bot).isEmpty() && inv.countItem(weapon)==0 && inv.countItem(Items.ARROW)==0,"load arsenal");
        target.invoke(null,worn,1);
        command(h,load);
        h.assertTrue(!(boolean)mode.invoke(null,worn),"unrestricted targeting");
        target.invoke(null,worn,0);
        command(h,load);
        h.assertTrue((boolean)mode.invoke(null,worn),"ranged mode disabled");
        command(h,unload+name);
        h.assertTrue(inv.countItem(weapon)==0,"unloaded active weapon");
        var enemy = h.spawn(net.minecraft.world.entity.EntityType.HUSK,new net.minecraft.core.BlockPos(16,1,5));
        enemy.setNoAi(true);
        enemy.setTarget(bot);
        float health = enemy.getHealth();
        h.succeedWhen(() -> {
            h.assertTrue(enemy.getHealth()<health && bot.distanceTo(enemy)>6 && bot.record.order==home,"no ranged hit "+bot.brain.debugAction());
            command(h,load);
            command(h,unload+name);
            command(h,unload+" minecraft:arrow");
            int left = inv.countItem(Items.ARROW);
            h.assertTrue(inv.countItem(weapon)==1 && left>0 && left<24 && inv.items.stream()
                    .anyMatch(s -> s.is(weapon) && s.getDamageValue()>0),"weapon wear or ammo count "+left);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_arm_packed", timeoutTicks = 200)
    public static void packedHarnessWeapon(GameTestHelper h) throws Exception {
        warrior(h,"adventurers_harness:netherite_warrior_harness",true,false);
    }

    @GameTest(template = "arena", batch = "npc_arm_auto", timeoutTicks = 200)
    public static void spareHarnessWeapon(GameTestHelper h) throws Exception {
        warrior(h,"adventurers_harness:netherite_warrior_harness",true,true);
    }

    private static void warrior(GameTestHelper h,String id) throws Exception {
        warrior(h,id,false,false);
    }

    private static void warrior(GameTestHelper h,String id,boolean packed,boolean automatic) throws Exception {
        if (packed && !net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        if (!net.neoforged.fml.ModList.get().isLoaded(ResourceLocation.parse(id).getNamespace())) { h.succeed(); return; }
        for (int x=2;x<13;x++) for (int z=2;z<9;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,5);
        bot.getInventory().clearContent();
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var data = Class.forName("com.kompot.adventurersharness.harness.HarnessData");
        var mode = data.getMethod("combat",ItemStack.class);
        var target = data.getMethod("setTargeting",ItemStack.class,int.class);
        var weapon = data.getMethod("weapon",ItemStack.class);
        var item = stack(id);
        data.getMethod("setCharge",ItemStack.class,int.class,int.class).invoke(null,item,5000,5000);
        if (!packed) data.getMethod("setWeapon",ItemStack.class,ItemStack.class).invoke(null,item,new ItemStack(Items.IRON_SWORD));
        target.invoke(null,item,1);
        bot.getInventory().add(item.copy());
        command(h,"npc equip "+bot.record.name+" "+id);
        var find = Class.forName("com.kompot.adventurersharness.harness.WornHarness")
                .getMethod("find",net.minecraft.world.entity.LivingEntity.class);
        var worn = (ItemStack)find.invoke(null,bot);
        h.assertTrue(worn.is(item.getItem()),"warrior not equipped");
        String toggle = "npc toggle "+bot.record.name+" "+id;
        String arm = "npc harnessweapon "+bot.record.name;
        var inv = bot.getInventory();
        if (packed) {
            inv.add(stack("sophisticatedbackpacks:backpack"));
            var sword = new ItemStack(Items.IRON_SWORD);
            sword.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Guard"));
            inv.add(sword);
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.IRON_SWORD))==1,"pack sword");
            inv.add(new ItemStack(Items.DIAMOND_SWORD));
            inv.add(new ItemStack(Items.BOW));
            command(h,arm+" minecraft:bow");
            h.assertTrue(((ItemStack)weapon.invoke(null,worn)).isEmpty() && inv.countItem(Items.BOW)==1,"loaded ranged item");
            bot.record.autoEquip = automatic;
        }
        command(h,toggle);
        h.assertTrue(!(boolean)mode.invoke(null,worn),"allowed indiscriminate targeting");
        if (packed) {
            h.assertTrue(((ItemStack)weapon.invoke(null,worn)).isEmpty(),"loaded on rejected activation");
            if (!automatic) command(h,arm+" minecraft:iron_sword");
        }
        target.invoke(null,worn,0);
        command(h,toggle);
        if (packed) {
            command(h,arm+" minecraft:diamond_sword");
            h.assertTrue(((ItemStack)weapon.invoke(null,worn)).is(Items.IRON_SWORD)
                && inv.countItem(Items.DIAMOND_SWORD)==1 && Packs.contents(bot).isEmpty(),"spare sword selection");
        }
        h.assertTrue((boolean)mode.invoke(null,worn),"combat mode off");
        var cow = h.spawn(net.minecraft.world.entity.EntityType.COW,new net.minecraft.core.BlockPos(4,1,3));
        cow.setNoAi(true);
        float health = cow.getHealth();
        var enemy = h.spawn(net.minecraft.world.entity.EntityType.HUSK,new net.minecraft.core.BlockPos(8,1,5));
        enemy.setNoAi(true);
        enemy.setTarget(bot);
        float before = enemy.getHealth();
        h.succeedWhen(() -> {
            try {
                var gear = (ItemStack)find.invoke(null,bot);
                h.assertTrue(((ItemStack)weapon.invoke(null,gear)).getDamageValue()>0 && enemy.getHealth()<before,"no harness hit");
                h.assertTrue(cow.getHealth()==health && bot.record.order==home,"bystander or order affected");
                command(h,toggle);
                h.assertTrue(!(boolean)mode.invoke(null,gear),"failed to disable combat");
                if (packed) {
                    command(h,arm);
                    var returned = inv.items.stream().filter(s -> s.is(Items.IRON_SWORD)).findFirst().orElseThrow();
                    h.assertTrue(returned.getDamageValue()>0 && returned.getHoverName().getString().equals("Guard")
                        && inv.countItem(Items.IRON_SWORD)==1 && ((ItemStack)weapon.invoke(null,gear)).isEmpty(),"lost weapon data");
                }
                NpcGameTests.done(bot);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
    }

    @GameTest(template = "arena", batch = "npc_drill", timeoutTicks = 420)
    public static void harnessDrill(GameTestHelper h) { drillOre(h,false,false); }
    @GameTest(template="arena",batch="npc_wall_mining",timeoutTicks=600)
    public static void minesWhileClimbing(GameTestHelper h) throws Exception { wallOre(h,false); }

    @GameTest(template="arena",batch="npc_wall_cancel",timeoutTicks=600)
    public static void cancelsWallMining(GameTestHelper h) throws Exception { wallOre(h,true); }

    private static void wallOre(GameTestHelper h,boolean cancel) throws Exception {
        var bot=harness(h,true);
        if (bot==null) return;
        var inv=bot.getInventory();
        inv.add(new ItemStack(Items.COAL,3));
        inv.add(new ItemStack(Items.DIRT,16));
        for (int y=1;y<=11;y++) for (int z=3;z<=7;z++)
            h.setBlock(8,y,z,y==10 && z>=4 && z<=6 ? net.minecraft.world.level.block.Blocks.IRON_ORE
                    : net.minecraft.world.level.block.Blocks.BEDROCK);
        var pos=h.absolutePos(new net.minecraft.core.BlockPos(8,10,5));
        var iron=NpcGameTests.ironDrop(h,pos,bot);
        var start=bot.blockPosition();
        var order=dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore",start,16,3);
        int[] held={0}, max={0};
        h.runAfterDelay(8,()->bot.brain.accept(order));
        h.onEachTick(()->{
            if (HarnessClimb.engaged(bot) && HarnessDrill.activeJob(bot)!=null && !bot.onGround()
                    && bot.getY()>start.getY()+6 && bot.brain.activeDrill!=null) {
                held[0]++;
                max[0]=Math.max(max[0],bot.brain.activeDrill.size());
                if (cancel && held[0]==2) bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(start));
            }
        });
        h.succeedWhen(()->{
            int remaining=0;
            for (int z=-1;z<=1;z++) if (h.getLevel().getBlockState(pos.offset(0,0,z)).is(net.minecraft.world.level.block.Blocks.IRON_ORE)) remaining++;
            h.assertTrue(held[0]>=(cancel?2:5) && max[0]==3 && remaining==(cancel?3:0) && bot.record.order!=order
                && bot.getY()<=start.getY()+0.2 && bot.onGround() && bot.getHealth()==bot.getMaxHealth()
                && !HarnessClimb.engaged(bot) && bot.brain.activeDrill==null && inv.countItem(Items.DIRT)==16
                && inv.countItem(iron)==(cancel?0:3) && inv.countItem(Items.COAL)==2,
                "wall held "+held[0]+" max "+max[0]+" remaining "+remaining+" at "+bot.blockPosition().subtract(start)
                    +" hp "+bot.getHealth()+" iron "+inv.countItem(iron)+" fuel "+inv.countItem(Items.COAL)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_cliff_reserve",timeoutTicks=150)
    public static void refusesUnderfundedClimb(GameTestHelper h) throws Exception {
        var bot=harness(h,true);
        if (bot==null) return;
        var item=bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
        Class.forName("com.kompot.adventurersharness.harness.HarnessData")
                .getMethod("setCharge",ItemStack.class,int.class,int.class).invoke(null,item,30,5000);
        h.runAfterDelay(10,()->{
            var legs=new HarnessClimb();
            h.assertTrue(HarnessClimb.available(bot) && !legs.reserveTrip(bot,9)
                && !legs.start(bot,bot.position().add(1,10,0)) && !HarnessClimb.engaged(bot),
                "started without enough power for the climb");
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(template="arena",batch="npc_fuel_reserve",timeoutTicks=200)
    public static void topsUpHarness(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var bot=harness(h,true);
        if (bot==null) return;
        var item=bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
        Class.forName("com.kompot.adventurersharness.harness.HarnessData")
                .getMethod("setCharge",ItemStack.class,int.class,int.class).invoke(null,item,100,5000);
        var fuel=Class.forName("com.kompot.adventurersharness.harness.HarnessFuel").getMethod("total",ItemStack.class);
        var inv=bot.getInventory();
        inv.add(new ItemStack(Items.CHARCOAL,3));
        inv.add(stack("sophisticatedbackpacks:backpack"));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.CHARCOAL))==3,"stow fuel");
        h.runAfterDelay(65,()->{
            long available;
            try { available=(long)fuel.invoke(null,bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST)); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            h.assertTrue(available>=800 && Packs.contents(bot).stream().filter(s -> s.is(Items.CHARCOAL))
                .mapToInt(ItemStack::getCount).sum()==2 && inv.countItem(Items.CHARCOAL)==0,"fuel reserve "+available);
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(template="arena",batch="npc_drill_tunnel",timeoutTicks=500)
    public static void harnessTunnels(GameTestHelper h) throws Exception {
        var bot=harness(h,false);
        if (bot==null) return;
        var hard=net.minecraft.world.level.block.Blocks.BEDROCK;
        for(int x=2;x<=14;x++) for(int y=1;y<=4;y++) {
            h.setBlock(x,y,3,hard);
            h.setBlock(x,y,7,hard);
        }
        for(int y=1;y<=4;y++) for(int z=4;z<=6;z++)
            h.setBlock(8,y,z,y<=2?net.minecraft.world.level.block.Blocks.STONE:hard);
        var end=h.absolutePos(new net.minecraft.core.BlockPos(12,1,5));
        boolean[] saw={false};
        h.runAfterDelay(8,()->bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(end)));
        h.succeedWhen(()->{
            saw[0]|=bot.brain.activeDrill!=null;
            h.assertTrue(saw[0] && bot.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(end))<1.1
                    && bot.getInventory().countItem(Items.COBBLESTONE)==2,"tunnel "+bot.blockPosition().subtract(end)
                    +" drill "+saw[0]+" loot "+bot.getInventory().countItem(Items.COBBLESTONE)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_harness_up",timeoutTicks=480)
    public static void harnessPlansCliff(GameTestHelper h) throws Exception { cliff(h,false); }

    @GameTest(template="arena",batch="npc_harness_down",timeoutTicks=480)
    public static void harnessDescendsCliff(GameTestHelper h) throws Exception { cliff(h,true); }

    private static void cliff(GameTestHelper h, boolean down) throws Exception {
        var bot=harness(h,false);
        if (bot==null) return;
        // The default arena ceiling intersects a standing player on the upper deck.
        for (int x=7;x<=15;x++) for (int z=3;z<=7;z++) for (int y=11;y<=14;y++)
            h.setBlock(x,y,z,net.minecraft.world.level.block.Blocks.AIR);
        for (int x=9;x<=15;x++) for (int z=3;z<=7;z++) for (int y=1;y<=10;y++)
            h.setBlock(x,y,z,net.minecraft.world.level.block.Blocks.BEDROCK);
        var lower=h.absolutePos(new net.minecraft.core.BlockPos(4,1,5));
        var upper=lower.offset(9,10,0);
        var end=down?lower:upper;
        if (down) {
            bot.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(upper));
            bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(upper));
        }
        bot.getInventory().add(new ItemStack(Items.DIRT,32));
        int[] vertical={0};
        h.runAfterDelay(8,()->bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(end)));
        h.succeedWhen(()->{
            if (bot.brain.nav.state()==dev.autisnautics.npc.ai.Navigator.State.GRAPPLING) vertical[0]++;
            h.assertTrue(vertical[0]>25 && bot.onGround() && bot.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(end))<1
                    && bot.getInventory().countItem(Items.DIRT)==32 && bot.getHealth()==bot.getMaxHealth(),
                    "cliff "+bot.blockPosition().subtract(lower)+" ticks "+vertical[0]+" dirt "+bot.getInventory().countItem(Items.DIRT)+" hp "+bot.getHealth()+" "+bot.brain.nav.state());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_drill_area",timeoutTicks=540)
    public static void harnessArea(GameTestHelper h) throws Exception { area(h,false,12); }

    @GameTest(template="arena",batch="npc_drill_area_stop",timeoutTicks=400)
    public static void cancelHarnessArea(GameTestHelper h) throws Exception { area(h,true,12); }

    @GameTest(template="arena",batch="npc_drill_limit",timeoutTicks=540)
    public static void harnessAreaLimit(GameTestHelper h) throws Exception { area(h,false,5); }

    private static void area(GameTestHelper h,boolean cancel,int limit) throws Exception {
        var bot=harness(h,false);
        if (bot==null) return;
        var ore=net.minecraft.world.level.block.Blocks.IRON_ORE;
        for (int y=1;y<=3;y++) for (int z=3;z<=6;z++) h.setBlock(6,y,z,ore);
        h.setBlock(6,1,7,net.minecraft.world.level.block.Blocks.GOLD_ORE);
        var origin=h.absolutePos(new net.minecraft.core.BlockPos(6,1,3));
        var iron=NpcGameTests.ironDrop(h,origin,bot);
        var order=dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore",bot.blockPosition(),6,limit);
        int[] size={0}, stop={-1};
        h.runAfterDelay(8,()->bot.brain.accept(order));
        h.onEachTick(()->{
            var drill=bot.brain.activeDrill;
            if (drill!=null) {
                size[0]=Math.max(size[0],drill.size());
                if (cancel && stop[0]<0) {
                    stop[0]=bot.tickCount;
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
                }
            }
        });
        h.succeedWhen(()->{
            int left=0;
            for (int y=0;y<3;y++) for (int z=0;z<4;z++) if (h.getLevel().getBlockState(origin.offset(0,y,z)).is(ore)) left++;
            h.assertTrue(size[0]>= (limit==12 ? 12 : 2) && bot.brain.activeDrill==null && bot.record.order!=order
                && (!cancel || stop[0]>=0 && bot.tickCount-stop[0]>60) && left==(cancel?12:12-limit)
                && order.progress==(cancel?0:limit) && bot.getInventory().countItem(iron)==order.progress
                && h.getLevel().getBlockState(origin.offset(0,0,4)).is(net.minecraft.world.level.block.Blocks.GOLD_ORE),
                "area "+size[0]+" remaining "+left+" progress "+order.progress+" inventory "+bot.getInventory().countItem(iron)+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_drill_shared",timeoutTicks=240)
    public static void harnessSharedMiner(GameTestHelper h) throws Exception {
        var bot=harness(h,false);
        if (bot==null) return;
        h.setBlock(6,1,5,net.minecraft.world.level.block.Blocks.OBSIDIAN);
        var pos=h.absolutePos(new net.minecraft.core.BlockPos(6,1,5));
        var miner=new dev.autisnautics.npc.ai.Miner();
        boolean[] seen={false};
        h.succeedWhen(()->{
            boolean complete=miner.tick(bot,pos);
            seen[0]|=bot.brain.activeDrill!=null;
            h.assertTrue(seen[0] && complete && h.getLevel().getBlockState(pos).isAir()
                    && bot.getInventory().countItem(Items.OBSIDIAN)==1,"shared miner "+seen[0]+" "+miner.debugReason(bot));
            NpcGameTests.done(bot);
        });
    }


    @GameTest(template = "arena", batch = "npc_drill_cancel", timeoutTicks = 420)
    public static void cancelHarnessDrill(GameTestHelper h) { drillOre(h,true,false); }

    @GameTest(template = "arena", batch = "npc_drill_slot", timeoutTicks = 420)
    public static void slottedHarnessDrill(GameTestHelper h) { drillOre(h,false,true); }

    private static void drillOre(GameTestHelper h, boolean cancel, boolean slotted) {
        if (!net.neoforged.fml.ModList.get().isLoaded("adventurers_harness")) { h.succeed(); return; }
        for (int x=2;x<9;x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var ore = net.minecraft.world.level.block.Blocks.IRON_ORE;
        h.setBlock(6,1,4,ore);
        h.setBlock(7,1,4,ore);
        var pos = h.absolutePos(new net.minecraft.core.BlockPos(6,1,4));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var harness = stack("adventurers_harness:diamond_harness");
        inv.add(harness.copy());
        Wearables.equip(bot,s -> s.is(harness.getItem()));
        inv.add(new ItemStack(Items.COAL));
        if (slotted) {
            inv.add(new ItemStack(Items.NETHERITE_PICKAXE));
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.NETHERITE_PICKAXE))==1,"load tool slot");
        }
        var iron = NpcGameTests.ironDrop(h,pos,bot);
        h.assertTrue(dev.autisnautics.npc.compat.HarnessDrill.supports(bot,ore.defaultBlockState()),"no drill tools");
        int[] seen = {-1};
        var order = dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore",bot.blockPosition(),6,1);
        bot.brain.accept(order);
        h.onEachTick(() -> {
            if (seen[0]<0 && dev.autisnautics.npc.compat.HarnessDrill.activeJob(bot)!=null) {
                seen[0] = bot.tickCount;
                if (cancel) bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(seen[0]>=0 && bot.tickCount-seen[0]>50,"waiting for arm "+bot.brain.debugAction());
            h.assertTrue(dev.autisnautics.npc.compat.HarnessDrill.activeJob(bot)==null,"arm still active");
            h.assertTrue(h.getLevel().getBlockState(pos.east()).is(ore),"adjacent ore lost");
            h.assertTrue(h.getLevel().getBlockState(pos).is(ore)==cancel && inv.countItem(iron)==(cancel?0:1),"ore or loot mismatch "+bot.brain.debugAction());
            h.assertTrue(bot.record.order!=order && order.progress==(cancel?0:1),"waiting for order completion "+order.progress);
            if (slotted) h.assertTrue(Packs.contents(bot).stream().anyMatch(s -> s.is(Items.NETHERITE_PICKAXE)
                && s.getDamageValue()==1),"drill tool wear "+Packs.contents(bot));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_harness_pick", timeoutTicks = 420)
    public static void harnessPickaxe(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("adventurers_harness")) { h.succeed(); return; }
        packedPickaxe(h,"adventurers_harness:diamond_harness",true);
    }

    @GameTest(template = "arena", batch = "npc_harness_blocks", timeoutTicks = 500)
    public static void harnessBlockRoute(GameTestHelper h) throws Exception { harnessRoute(h,true); }

    @GameTest(template = "arena", batch = "npc_harness_login", timeoutTicks = 500)
    public static void harnessLoginRoute(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        harnessRoute(h,false);
    }

    private static void harnessRoute(GameTestHelper h, boolean isolated) throws Exception {
        var bot = harness(h,false);
        if (bot == null) return;
        var at = new net.minecraft.core.BlockPos(7,1,5);
        h.setBlock(at,net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(at);
        var inv = bot.getInventory();
        if (isolated) inv.items.clear(); // Keep the equipped harness.
        else if (inv.items.stream().noneMatch(Packs::isPack)) inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.IRON_ORE,48));
        inv.add(new ItemStack(Items.IRON_ORE,29));
        inv.add(new ItemStack(Items.DIAMOND,5));
        inv.add(new ItemStack(Items.IRON_PICKAXE));
        command(h,"npc stow "+bot.record.name+" minecraft:iron_ore");
        command(h,"npc stow "+bot.record.name+" minecraft:iron_pickaxe");
        h.assertTrue(inv.countItem(Items.IRON_ORE)==0 && inv.countItem(Items.IRON_PICKAXE)==0,"not stowed "+inv.items);
        int diamonds = Packs.stow(bot,s -> s.is(Items.DIAMOND));
        h.assertTrue(diamonds==(isolated ? 0 : 5),"unexpected diamond storage "+Packs.contents(bot));
        if (!isolated) {
            var worn = (ItemStack)Class.forName("com.kompot.adventurersharness.harness.WornHarness")
                    .getMethod("find",net.minecraft.world.entity.LivingEntity.class).invoke(null,bot);
            var data = Class.forName("com.kompot.adventurersharness.harness.HarnessData");
            var row = (ItemStack[])data.getMethod("blocks",ItemStack.class).invoke(null,worn);
            h.assertTrue(java.util.Arrays.stream(row).allMatch(ItemStack::isEmpty)
                    && ((ItemStack)data.getMethod("tool",ItemStack.class).invoke(null,worn)).isEmpty(),
                    "starter backpack should take priority");
            h.assertTrue(Packs.fetch(bot,s -> s.is(Items.DIAMOND),5)==5,"recover starter pack diamonds");
        }
        command(h,"npc route "+bot.record.name+" set "+h.absolutePos(at).toShortString().replace(",","")+" #c:ores");
        h.succeedWhen(() -> {
            h.assertTrue(barrel.countItem(Items.IRON_ORE)==77,"waiting for both ore stacks");
            command(h,"npc unstow "+bot.record.name+" minecraft:iron_pickaxe");
            h.assertTrue(inv.countItem(Items.IRON_PICKAXE)==1 && inv.countItem(Items.DIAMOND)==5
                    && Packs.contents(bot).isEmpty(),"harness cargo changed");
            NpcGameTests.done(bot);
        });
    }

    private static void packedPickaxe(GameTestHelper h,String id,boolean worn) {
        for (int x=2;x<9;x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(6,1,4,net.minecraft.world.level.block.Blocks.IRON_ORE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var pack = stack(id);
        inv.add(pack.copy());
        inv.add(new ItemStack(Items.IRON_PICKAXE));
        if (worn) {
            h.assertTrue(Packs.stow(bot,s -> true)==0,"used unworn "+id+" storage");
            Wearables.equip(bot,s -> s.is(pack.getItem()));
        }
        h.assertTrue(Packs.stow(bot,s -> true)==1,"pack pickaxe");
        var iron = NpcGameTests.ironDrop(h,h.absolutePos(new net.minecraft.core.BlockPos(6,1,4)),bot);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore",bot.blockPosition(),6,1));
        h.succeedWhen(() -> {
            h.assertTrue(inv.countItem(iron)==1 && inv.countItem(Items.IRON_PICKAXE)==1
                && Packs.contents(bot).isEmpty(),id+" mining "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_roots_herbs")
    public static void herbPouch(GameTestHelper h) { portable(h,"roots:herb_pouch","roots:wildroot",true); }

    @GameTest(template = "arena", batch = "npc_roots_components")
    public static void componentPouch(GameTestHelper h) { portable(h,"roots:component_pouch","minecraft:iron_ingot",false); }

    @GameTest(template = "arena", batch = "npc_roots_sylvan")
    public static void sylvanPouch(GameTestHelper h) { portable(h,"roots:sylvan_pouch","minecraft:redstone",false); }

    @GameTest(template = "arena", batch = "npc_roots_apothecary")
    public static void apothecaryPouch(GameTestHelper h) { portable(h,"roots:apothecary_pouch","minecraft:glowstone_dust",false); }

    @GameTest(template = "arena", batch = "npc_roots_quiver")
    public static void wildwoodQuiver(GameTestHelper h) { portable(h,"roots:wildwood_quiver","minecraft:arrow",true); }

    @GameTest(template = "arena", batch = "npc_quark_pack")
    public static void quarkBackpack(GameTestHelper h) { portable(h,"quark:backpack","minecraft:diamond",false); }

    private static void portable(GameTestHelper h,String id,String cargo,boolean restricted) {
        if (!net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var pack = stack(id);
        var item = stack(cargo).getItem();
        inv.add(pack.copy());
        h.assertTrue(Wearables.equip(bot,s -> s.is(pack.getItem())).size()==1,"could not wear "+id);
        inv.add(new ItemStack(item,17));
        inv.add(new ItemStack(Items.COBBLESTONE,3));
        if (restricted) h.assertTrue(Packs.stow(bot,s -> s.is(Items.COBBLESTONE))==0,"accepted cobblestone "+id);
        h.assertTrue(Packs.stow(bot,s -> s.is(item))==17 && inv.countItem(item)==0,id+" stow failed");
        if (id.equals("quark:backpack")) h.assertTrue(Wearables.unequip(bot,s -> s.is(pack.getItem())).isEmpty(),"removed loaded backpack");
        h.assertTrue(Packs.fetch(bot,s -> s.is(item),6)==6 && inv.countItem(item)==6,id+" fetch failed");
        h.assertTrue(Packs.contents(bot).stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum()==11,id+" stale contents");
        h.assertTrue(Packs.fetch(bot,s -> s.is(item),20)==11 && inv.countItem(item)==17 && Packs.contents(bot).isEmpty(),id+" final count");
        h.assertTrue(Wearables.unequip(bot,s -> s.is(pack.getItem())).size()==1,"could not remove empty "+id);
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_sigil_frost", timeoutTicks = 360)
    public static void sigilFrost(GameTestHelper h) throws Exception { areaSigil(h,"frost",100); }

    @GameTest(template = "arena", batch = "npc_sigil_grove", timeoutTicks = 360)
    public static void sigilGrove(GameTestHelper h) throws Exception { areaSigil(h,"green_grove",150); }

    @GameTest(template = "arena", batch = "npc_sigil_drain", timeoutTicks = 360)
    public static void sigilSuppression(GameTestHelper h) throws Exception { areaSigil(h,"suppression",400); }

    private static void areaSigil(GameTestHelper h,String effect,int price) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("neovitae")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(12,2,10);
        var blocks = net.minecraft.world.level.block.Blocks.STONE;
        for (int x=7;x<=15;x++) for (int z=7;z<=14;z++) {
            h.setBlock(x,1,z,blocks);
            h.setBlock(x,2,z,blocks);
            h.setBlock(x,3,z,net.minecraft.world.level.block.Blocks.AIR);
            h.setBlock(x,4,z,net.minecraft.world.level.block.Blocks.AIR);
        }
        boolean grove = effect.equals("green_grove");
        // Neo Vitae rolls 1/50 per crop per active tick. The first payment can
        // fall on the activation tick, so fund another complete 100-tick period.
        var crops = new java.util.ArrayList<net.minecraft.core.BlockPos>();
        if (grove) {
            for (int x=7;x<=15;x++) for (int z=7;z<=14;z++) {
                if (x == 10 && z == 10) continue;
                h.setBlock(x,2,z,net.minecraft.world.level.block.Blocks.FARMLAND);
                h.setBlock(x,3,z,net.minecraft.world.level.block.Blocks.WHEAT);
                crops.add(h.absolutePos(new net.minecraft.core.BlockPos(x,3,z)));
            }
        } else h.setBlock(pos,net.minecraft.world.level.block.Blocks.WATER);
        var bot = NpcGameTests.spawn(h,10,3,10);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        String id = "neovitae:sigil_"+effect;
        bot.getInventory().add(stack(id));
        var network = fundSigil(bot,grove ? 2 * price : price);
        var read = network.getClass().getMethod("getCurrentEV");
        command(h,"npc toggle "+bot.record.name+" "+id);
        command(h,"npc sigils "+bot.record.name);
        var report = Sigils.status(bot);
        h.assertTrue(report.contains("on · bot") && report.contains(price+" EV base every"),report);
        boolean[] worked = {false};
        h.succeedWhen(() -> {
            var state = h.getLevel().getBlockState(h.absolutePos(pos));
            if (grove) {
                int grown = 0;
                for (var at : crops) {
                    var crop = h.getLevel().getBlockState(at);
                    if (crop.getBlock() instanceof net.minecraft.world.level.block.CropBlock c && c.getAge(crop)>=2) grown++;
                }
                worked[0] |= grown>=2;
            } else worked[0] |= effect.equals("frost") ? state.is(net.minecraft.world.level.block.Blocks.ICE)
                : BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("neovitae:spectral_block");
            try {
                h.assertTrue(worked[0] && (int)read.invoke(network)==0 && Sigils.status(bot).contains("off · bot")
                    && (!effect.equals("suppression") || state.is(net.minecraft.world.level.block.Blocks.WATER)),
                    effect+" acted="+worked[0]+" block="+state+" "+Sigils.status(bot));
                NpcGameTests.done(bot);
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        });
    }

    private static Object fundSigil(dev.autisnautics.npc.bot.BotPlayer donor,int budget) throws Exception {
        String root = "com.breakinblocks.neovitae.";
        var network = Class.forName(root+"util.helper.AnimaHelper").getMethod("getAnima",java.util.UUID.class).invoke(null,donor.getUUID());
        var ticket = Class.forName(root+"api.soul.AnimaTicket");
        var grant = ticket.getMethod("create",int.class).invoke(null,budget);
        network.getClass().getMethod("set",ticket,int.class).invoke(network,grant,budget);
        return network;
    }

    @GameTest(template = "arena", batch = "npc_sigil_miner", timeoutTicks = 320)
    public static void sigilHaste(GameTestHelper h) throws Exception { sigil(h,false); }

    @GameTest(template = "arena", batch = "npc_sigil_pull", timeoutTicks = 320)
    public static void sigilPull(GameTestHelper h) throws Exception { sigil(h,true); }

    @GameTest(template = "arena", batch = "npc_sigil_worn", timeoutTicks = 320)
    public static void wornSigil(GameTestHelper h) throws Exception { sigil(h,false,true); }

    private static void sigil(GameTestHelper h, boolean pull) throws Exception { sigil(h,pull,false); }

    private static void sigil(GameTestHelper h, boolean pull, boolean worn) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("neovitae") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=1;x<=10;x++) for (int z=2;z<=7;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,3,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        var inv = bot.getInventory();
        inv.clearContent();
        String id = pull ? "neovitae:sigil_magnetism" : "neovitae:sigil_fast_miner";
        var gear = stack(id);
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(gear.copy());
        h.assertTrue(Packs.stow(bot,s -> s.is(gear.getItem()))==1,"sigil not packed");
        var donor = worn ? NpcGameTests.spawn(h,9,1,4) : bot;
        int budget = pull ? 50 : 100;
        var network = fundSigil(donor,budget);
        var read = network.getClass().getMethod("getCurrentEV");
        h.assertTrue(Sigils.status(bot).contains("(packed) off"),"missing packed sigil");
        String cmd = "npc toggle "+bot.record.name+" "+id;
        if (worn) {
            Wearables.equip(bot,s -> s.is(gear.getItem()));
            var equipped = Wearables.slots(bot).stream().map(Wearables.Slot::get).filter(s -> s.is(gear.getItem())).findFirst().orElseThrow();
            var type = gear.getItem().getClass();
            type.getMethod("bind",net.minecraft.world.entity.player.Player.class,ItemStack.class).invoke(gear.getItem(),donor,equipped);
            command(h,cmd);
            h.assertTrue(Sigils.status(bot).contains("bound to another player") && !Sigils.status(bot).contains("EV available"),"foreign balance exposed");
            h.assertTrue(!(boolean)type.getMethod("getActivated",ItemStack.class).invoke(gear.getItem(),equipped)
                && (int)read.invoke(network)==budget,"used a foreign sigil");
            bot.record.owner = donor.getUUID();
        }
        command(h,cmd);
        var item = (worn ? Wearables.slots(bot).stream().map(Wearables.Slot::get) : inv.items.stream())
            .filter(s -> s.is(gear.getItem())).findFirst().orElseThrow();
        var active = item.getItem().getClass().getMethod("getActivated",ItemStack.class);
        h.assertTrue((boolean)active.invoke(item.getItem(),item),"sigil did not start");
        command(h,cmd);
        h.assertTrue(!(boolean)active.invoke(item.getItem(),item),"sigil did not stop");
        command(h,cmd);
        var start = bot.position();
        if (pull) bot.level().addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(bot.level(),start.x+4,start.y,start.z,
            new ItemStack(Items.EMERALD),0,0,0));
        boolean[] worked = {false};
        h.succeedWhen(() -> {
            try {
                worked[0] |= pull ? inv.countItem(Items.EMERALD)==1 && bot.position().distanceToSqr(start)<0.25
                    : bot.hasEffect(net.minecraft.world.effect.MobEffects.DIG_SPEED);
                int ev = (int)read.invoke(network);
                boolean on = (boolean)active.invoke(item.getItem(),item);
                h.assertTrue(worked[0] && ev==0 && !on && bot.getHealth()>=20,
                    id+" effect="+worked[0]+" EV="+ev+" on="+on+" hp="+bot.getHealth());
                command(h,cmd);
                h.assertTrue(!(boolean)active.invoke(item.getItem(),item),"allowed empty account");
                NpcGameTests.done(bot);
                if (worn) NpcGameTests.done(donor);
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        });
    }

    @GameTest(template="arena",batch="npc_scroll_xp",timeoutTicks=400)
    public static void scrollExperience(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        String id = "enigmaticlegacyplus:xp_scroll";
        bot.getInventory().add(stack(id));
        bot.giveExperiencePoints(60);
        int initial = bot.totalExperience;
        String cmd = "npc scroll "+bot.record.name+" ";
        command(h,"npc equip "+bot.record.name+" "+id);
        h.startSequence().thenExecuteAfter(5,() -> {
            command(h,cmd+"store");
            command(h,cmd+"store");
            h.assertTrue(!bot.isCrouching(),"crouch not restored");
        }).thenWaitUntil(() -> h.assertTrue(bot.totalExperience==0,"store "+bot.totalExperience+" "+EnigmaticScrolls.use(bot,"status")))
            .thenExecute(() -> {
                h.assertTrue(EnigmaticScrolls.use(bot,"status").contains(initial+" XP stored"),"XP accounting");
                command(h,cmd+"off");
                bot.giveExperiencePoints(5);
            }).thenExecuteAfter(10,() -> {
                h.assertTrue(bot.totalExperience==5,"off still absorbing");
                command(h,cmd+"release");
            }).thenWaitUntil(() -> h.assertTrue(bot.totalExperience==initial+5
                && EnigmaticScrolls.use(bot,"status").contains(" 0 XP stored"),"release "+bot.totalExperience))
            .thenExecute(() -> { command(h,cmd+"off"); NpcGameTests.done(bot); }).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_scroll_cursed",timeoutTicks=500)
    public static void cursedExperience(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        var inv = bot.getInventory();
        inv.clearContent();
        String id = "enigmaticlegacyplus:cursed_xp_scroll";
        String cmd = "npc scroll "+bot.record.name+" ";
        String equip = "npc equip "+bot.record.name+" ";
        inv.add(stack("enigmaticlegacyplus:cursed_ring"));
        inv.add(stack(id));
        command(h,equip+"enigmaticlegacyplus:cursed_ring");
        h.startSequence().thenExecuteAfter(8,() -> command(h,equip+id))
            .thenExecuteAfter(8,() -> {
                h.assertTrue(inv.countItem(stack(id).getItem())==0,"cursed scroll not worn");
                bot.giveExperiencePoints(60);
                command(h,cmd+"store cursed");
            }).thenWaitUntil(() -> h.assertTrue(bot.totalExperience==0
                && EnigmaticScrolls.use(bot,"status","cursed").contains(" 60 XP stored"),"cursed store "+bot.totalExperience+" "+EnigmaticScrolls.use(bot,"status")))
            .thenExecute(() -> {
                command(h,cmd+"off");
                bot.giveExperiencePoints(5);
            }).thenExecuteAfter(10,() -> {
                h.assertTrue(bot.totalExperience==5,"off still absorbing");
                command(h,cmd+"release cursed");
            }).thenWaitUntil(() -> h.assertTrue(bot.totalExperience==65
                && EnigmaticScrolls.use(bot,"status","cursed").contains(" 0 XP stored"),"cursed release "+bot.totalExperience))
            .thenExecute(() -> { command(h,cmd+"off"); NpcGameTests.done(bot); }).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_curse_storage",timeoutTicks=350)
    public static void cursedEnderAccess(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("enigmaticlegacyplus:cursed_ring"));
        inv.add(new ItemStack(Items.DIAMOND,5));
        command(h,"npc equip "+bot.record.name+" enigmaticlegacyplus:cursed_ring");
        command(h,"npc enderput "+bot.record.name+" minecraft:diamond 3");
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && inv.countItem(Items.DIAMOND)==2
                && bot.getEnderChestInventory().countItem(Items.DIAMOND)==3,"curse access"))
            .thenExecute(() -> command(h,"npc endertake "+bot.record.name+" minecraft:diamond 3"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && inv.countItem(Items.DIAMOND)==5
                && bot.getEnderChestInventory().isEmpty(),"curse withdrawal"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_scroll_pair",timeoutTicks=350)
    public static void scrollPair(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        String equip = "npc equip "+bot.record.name+" enigmaticlegacyplus:";
        String cmd = "npc scroll "+bot.record.name+" ";
        var inv = bot.getInventory();
        inv.clearContent();
        for (String item : new String[]{"cursed_ring","xp_scroll","cursed_xp_scroll"}) inv.add(stack("enigmaticlegacyplus:"+item));
        command(h,equip+"cursed_ring");
        h.startSequence().thenExecuteAfter(8,() -> command(h,equip+"xp_scroll"))
            .thenExecuteAfter(8,() -> command(h,equip+"cursed_xp_scroll"))
            .thenExecuteAfter(8,() -> {
                h.assertTrue(inv.countItem(stack("enigmaticlegacyplus:cursed_xp_scroll").getItem())==1,"unexpected second slot");
                command(h,cmd+"store cursed");
                h.assertTrue(EnigmaticScrolls.use(bot,"status","normal").contains("XP scroll off"),"activated wrong scroll");
                command(h,cmd+"store normal");
                bot.giveExperiencePoints(12);
            }).thenWaitUntil(() -> h.assertTrue(bot.totalExperience==0 &&
                EnigmaticScrolls.use(bot,"status","normal").contains(" 12 XP stored"),"normal scroll balance"))
            .thenExecute(() -> {
                command(h,cmd+"off");
                command(h,"npc unequip "+bot.record.name+" enigmaticlegacyplus:xp_scroll");
            }).thenExecuteAfter(5,() -> command(h,equip+"cursed_xp_scroll"))
            .thenExecuteAfter(5,() -> {
                command(h,cmd+"store cursed");
                bot.giveExperiencePoints(7);
            }).thenWaitUntil(() -> h.assertTrue(bot.totalExperience==0 &&
                EnigmaticScrolls.use(bot,"status","cursed").contains(" 7 XP stored"),"cursed scroll balance"))
            .thenExecute(() -> {
                command(h,cmd+"off");
                h.assertTrue(EnigmaticScrolls.use(bot,"status").contains("scroll off"),"still active");
                command(h,"npc unequip "+bot.record.name+" enigmaticlegacyplus:cursed_xp_scroll");
            }).thenExecuteAfter(5,() -> command(h,equip+"xp_scroll"))
            .thenExecuteAfter(5,() -> {
                h.assertTrue(EnigmaticScrolls.use(bot,"status","normal").contains(" 12 XP stored"),"lost original balance");
                NpcGameTests.done(bot);
            }).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_scroll_map",timeoutTicks=250)
    public static void explorerScroll(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        for (int x=3;x<10;x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(7,1,4);
        h.setBlock(pos,net.minecraft.world.level.block.Blocks.BARREL);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        String id = "enigmaticlegacyplus:explorer_scroll";
        var scroll = stack(id);
        bot.getInventory().add(scroll.copy());
        command(h,"npc equip "+bot.record.name+" "+id);
        h.runAfterDelay(5,() -> {
            var loot = (net.minecraft.world.RandomizableContainer)h.getLevel().getBlockEntity(h.absolutePos(pos));
            var table = net.minecraft.world.level.storage.loot.BuiltInLootTables.BURIED_TREASURE;
            loot.setLootTable(table);
            h.assertTrue(table.equals(loot.getLootTable()),"missing initial table");
            String report = EnigmaticScrolls.use(bot,"explore");
            h.assertTrue(report.contains(h.absolutePos(pos).toShortString()),"location "+report);
            command(h,"npc scroll "+bot.record.name+" explore");
            h.assertTrue(bot.getCooldowns().isOnCooldown(scroll.getItem()),"missing cooldown");
            h.assertTrue(table.equals(loot.getLootTable()) && loot==h.getLevel().getBlockEntity(h.absolutePos(pos)),"changed loot");
            h.assertTrue(EnigmaticScrolls.use(bot,"explore").contains("cooling down"),"second scan");
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(template="arena",batch="npc_ender_personal",timeoutTicks=500)
    public static void enderPersonal(GameTestHelper h) { enderRing(h,0); }

    @GameTest(template="arena",batch="npc_ender_revoke",timeoutTicks=500)
    public static void enderRevoke(GameTestHelper h) { enderRing(h,1); }

    @GameTest(template="arena",batch="npc_ender_rules",timeoutTicks=1200)
    public static void enderRules(GameTestHelper h) { enderRing(h,2); }

    @GameTest(template="arena",batch="npc_ender_denied",timeoutTicks=250)
    public static void enderUnequipped(GameTestHelper h) { enderRing(h,3); }

    private static void enderRing(GameTestHelper h,int mode) {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        for (int x=1;x<12;x++) for (int z=1;z<9;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(4,1,5,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
        var bot = NpcGameTests.spawn(h,3,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.clearContent();
        var chest = bot.getEnderChestInventory();
        var ring = stack("enigmaticlegacyplus:ender_ring");
        inv.add(ring.copy());
        String name = bot.record.name;
        if (mode==3) {
            chest.setItem(0,new ItemStack(Items.DIAMOND,5));
            command(h,"npc endertake "+name+" minecraft:diamond 5");
            h.succeedWhen(() -> {
                h.assertTrue(bot.record.order==home && bot.containerMenu==bot.inventoryMenu && chest.countItem(Items.DIAMOND)==5
                    && inv.countItem(Items.DIAMOND)==0 && inv.countItem(ring.getItem())==1,"unworn ring granted access");
                NpcGameTests.done(bot);
            });
            return;
        }
        command(h,"npc equip "+name+" enigmaticlegacyplus:ender_ring");
        h.assertTrue(Wearables.slots(bot).stream().anyMatch(slot -> slot.get().is(ring.getItem())),"ring not equipped");
        inv.add(new ItemStack(Items.DIAMOND,12));
        if (mode==2) {
            inv.add(new ItemStack(Items.BUNDLE));
            inv.add(new ItemStack(Items.IRON_ORE,17));
            h.assertTrue(Packs.stow(bot,s -> s.is(Items.IRON_ORE))==17,"pack ore");
            command(h,"npc route "+name+" ender #c:ores");
            command(h,"npc supply "+name+" ender minecraft:diamond");
            var saved = dev.autisnautics.npc.bot.BotRecord.load(bot.record.save());
            h.assertTrue(saved.routes.describe().contains("Ender Chest") && saved.supplies.describe().contains("Ender Chest"),"save rules");
            chest.setItem(0,new ItemStack(Items.DIAMOND,15));
            inv.clearOrCountMatchingItems(s -> s.is(Items.DIAMOND),10,inv);
            h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && chest.countItem(Items.IRON_ORE)==17
                    && Packs.contents(bot).isEmpty(),"packed ender route "+bot.brain.debugAction()))
                .thenExecute(() -> command(h,"npc craft "+name+" minecraft:diamond_block 1"))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type==home.type && inv.countItem(Items.DIAMOND_BLOCK)==1
                    && inv.countItem(Items.DIAMOND)==0 && chest.countItem(Items.DIAMOND)==8,"ender supply "+bot.brain.debugAction()))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        command(h,"npc enderput "+name+" minecraft:diamond 9");
        if (mode==1) {
            h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.containerMenu!=bot.inventoryMenu,"no ender menu"))
                .thenExecute(() -> command(h,"npc unequip "+name+" enigmaticlegacyplus:ender_ring"))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && !EnderRing.available(bot)
                    && bot.containerMenu==bot.inventoryMenu && chest.isEmpty() && inv.countItem(Items.DIAMOND)==12,"revoked transfer"))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        var other = NpcGameTests.spawn(h,9,1,4);
        other.getEnderChestInventory().setItem(0,new ItemStack(Items.DIAMOND,1));
        var saved = dev.autisnautics.npc.ai.Order.load(bot.record.order.save());
        bot.brain.accept(saved);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order.type==home.type && chest.countItem(Items.DIAMOND)==9
                && inv.countItem(Items.DIAMOND)==3,"deposit "+bot.brain.debugAction()))
            .thenExecute(() -> command(h,"npc endertake "+name+" #c:gems/diamond 5"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order.type==home.type && chest.countItem(Items.DIAMOND)==4
                && inv.countItem(Items.DIAMOND)==8 && other.getEnderChestInventory().countItem(Items.DIAMOND)==1,"personal storage"))
            .thenExecute(() -> { NpcGameTests.done(other); NpcGameTests.done(bot); }).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_revival",timeoutTicks=250)
    public static void revivalLeaves(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        for (int x=1;x<16;x++) for (int z=1;z<16;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.DIRT);
        var bot = NpcGameTests.spawn(h,7,1,7);
        var item = stack("enigmaticlegacyplus:revival_leaf");
        var type = item.getItem();
        bot.getInventory().add(item);
        command(h,"npc equip "+bot.record.name+" enigmaticlegacyplus:revival_leaf");
        var enemy = h.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.VINDICATOR,new net.minecraft.core.BlockPos(11,1,7));
        enemy.setNoAi(true);
        enemy.setTarget(bot);
        var cow = h.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.COW,new net.minecraft.core.BlockPos(7,1,10));
        cow.setHealth(3);
        var regen = net.minecraft.world.effect.MobEffects.REGENERATION;
        java.util.function.BooleanSupplier cast = () -> dev.autisnautics.npc.compat.Spellstones.defend(bot,enemy,e -> e==enemy);
        bot.giveExperiencePoints(39);
        bot.setHealth(6);
        h.assertTrue(!cast.getAsBoolean(),"spent insufficient XP");
        bot.giveExperiencePoints(1);
        bot.setHealth(bot.getMaxHealth());
        h.assertTrue(!cast.getAsBoolean(),"spent XP at full health");
        bot.setHealth(6);
        enemy.setTarget(cow);
        h.assertTrue(!cast.getAsBoolean(),"would heal enemy");
        enemy.setTarget(bot);
        var flower = new net.minecraft.core.BlockPos(3,1,7);
        h.setBlock(flower,net.minecraft.world.level.block.Blocks.WITHER_ROSE);
        h.assertTrue(!cast.getAsBoolean() && bot.totalExperience==40
            && h.getBlockState(flower).is(net.minecraft.world.level.block.Blocks.WITHER_ROSE),"changed rose or XP");
        h.setBlock(flower,net.minecraft.world.level.block.Blocks.AIR);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.attack(enemy.getUUID(),dev.autisnautics.npc.ai.Order.stay(bot.blockPosition())));
        h.succeedWhen(() -> {
            h.assertTrue(bot.getCooldowns().isOnCooldown(type) && bot.hasEffect(regen) && cow.hasEffect(regen)
                && !enemy.hasEffect(regen) && bot.totalExperience>=0 && bot.totalExperience<=9,"missing healing or incorrect XP "+bot.totalExperience);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_ice_stone",timeoutTicks=250)
    public static void iceSpellstone(GameTestHelper h) throws Exception { spellstone(h,0); }

    @GameTest(template="arena",batch="npc_ice_bystander",timeoutTicks=250)
    public static void iceBystander(GameTestHelper h) throws Exception { spellstone(h,1); }

    @GameTest(template="arena",batch="npc_ether_blessing",timeoutTicks=250)
    public static void etheriumBlessing(GameTestHelper h) throws Exception { spellstone(h,2); }

    @GameTest(template="arena",batch="npc_ether_plain",timeoutTicks=250)
    public static void plainEtherium(GameTestHelper h) throws Exception { spellstone(h,3); }

    @SuppressWarnings("unchecked")
    private static void spellstone(GameTestHelper h,int mode) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        for (int x=1;x<16;x++) for (int z=1;z<16;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,7,1,7);
        var inv = bot.getInventory();
        inv.clearContent();
        var stone = stack("enigmaticlegacyplus:"+(mode<2 ? "forgotten_ice" : "etherium_core"));
        var type = stone.getItem();
        if (mode==2) {
            var flag = (java.util.function.Supplier<?>)Class.forName("auviotre.enigmatic.legacy.registries.EnigmaticComponents")
                .getField("BOOLEAN").get(null);
            stone.set((net.minecraft.core.component.DataComponentType<Boolean>)flag.get(),true);
        }
        inv.add(stone);
        h.assertTrue(Wearables.equip(bot,s -> s.is(type)).size()==1,"equip "+type);
        var enemy = h.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.VINDICATOR,new net.minecraft.core.BlockPos(11,1,7));
        enemy.setNoAi(true);
        var other = mode==1 ? h.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.COW,new net.minecraft.core.BlockPos(7,1,10)) : null;
        var blessing = (net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect>)Class.forName(
            "auviotre.enigmatic.legacy.registries.EnigmaticEffects").getField("STARLIGHT_BLESSING").get(null);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.attack(enemy.getUUID(),dev.autisnautics.npc.ai.Order.stay(bot.blockPosition())));
        var lookup = Class.forName("auviotre.enigmatic.legacy.api.item.ISpellstone").getMethod("get",net.minecraft.world.entity.LivingEntity.class);
        h.runAfterDelay(24,() -> {
            try {
                System.out.println("NPC_STONE "+mode+" "+lookup.invoke(null,bot)+" "+bot.brain.debugAction()+" "+bot.tickCount+" "+enemy.getTicksFrozen()+" "+bot.hasEffect(blessing)+" "+bot.hasLineOfSight(enemy)+" "+enemy.getTags()+" "+bot.distanceTo(enemy));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            boolean active = bot.getCooldowns().isOnCooldown(type);
            if (mode==0) h.assertTrue(active && enemy.getTicksFrozen()>0 && enemy.getLastHurtByMob()==bot,"ice cast "+active+" "+enemy.getTicksFrozen());
            if (mode==1) h.assertTrue(!active && other.getTicksFrozen()==0 && other.getHealth()==other.getMaxHealth(),"cow caught in blast");
            if (mode>=2) h.assertTrue(active==(mode==2) && bot.hasEffect(blessing)==(mode==2),"blessing "+active);
            h.assertTrue(bot.hasLineOfSight(enemy) && bot.distanceTo(enemy)<5,"outside combat range");
            if (mode==1) {
                other.discard();
                h.succeedWhen(() -> {
                    h.assertTrue(bot.getCooldowns().isOnCooldown(type) && enemy.getTicksFrozen()>0,"no cast after cow left");
                    NpcGameTests.done(bot);
                });
                return;
            }
            NpcGameTests.done(bot);
            h.succeed();
        });
    }

    @GameTest(template="arena",batch="npc_radaway",timeoutTicks=300)
    public static void packedRadaway(GameTestHelper h) throws Exception { medicine(h,"radaway"); }

    @GameTest(template="arena",batch="npc_rad_slow",timeoutTicks=300)
    public static void packedSlowRadaway(GameTestHelper h) throws Exception { medicine(h,"radaway_slow"); }

    @GameTest(template="arena",batch="npc_rad_x",timeoutTicks=300)
    public static void packedRadX(GameTestHelper h) throws Exception { medicine(h,"rad_x"); }

    @GameTest(template="arena",batch="npc_rad_defense",timeoutTicks=500)
    public static void defendDuringRadaway(GameTestHelper h) throws Exception { medicine(h,"radaway",true); }

    private static void medicine(GameTestHelper h,String name) throws Exception { medicine(h,name,false); }

    private static void medicine(GameTestHelper h,String name,boolean defend) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("nuclearcraftneohaul") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=0;x<24;x++) for (int z=0;z<8;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,2,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        Wearables.equip(bot,Packs::isPack);
        var item = stack("nuclearcraftneohaul:"+name).getItem();
        inv.add(new ItemStack(item,2));
        h.assertTrue(Packs.stow(bot,s -> s.is(item))==2,"packing medicine");
        var reserved = new ItemStack(item);
        reserved.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,net.minecraft.network.chat.Component.literal("Reserve"));
        inv.add(reserved);
        var read = Class.forName("com.nred.nuclearcraft.radiation.RadiationHelper")
                .getMethod("getEntityRadiation",net.minecraft.world.entity.LivingEntity.class);
        var type = read.getReturnType();
        var rads = read.invoke(null,bot);
        boolean x = name.equals("rad_x");
        var rate = type.getMethod("setRadiationLevel",double.class);
        var dose = type.getMethod("setTotalRads",double.class,boolean.class);
        var cooldown = type.getMethod(x ? "setRadXCooldown" : "setRadawayCooldown",double.class);
        var buffer = type.getMethod("getRadawayBuffer",boolean.class);
        var resistance = type.getMethod("getInternalRadiationResistance");
        var total = type.getMethod("getTotalRads");
        bot.record.autoEquip = true;
        rate.invoke(rads,0d);
        dose.invoke(rads,0d,false);
        h.assertTrue(!Radiation.treat(bot),"unnecessary treatment");
        if (x) rate.invoke(rads,2d);
        else dose.invoke(rads,370d,false);
        bot.record.autoEquip = false;
        h.assertTrue(!Radiation.treat(bot),"ignored opt-out");
        bot.record.autoEquip = true;
        cooldown.invoke(rads,100d);
        h.assertTrue(!Radiation.treat(bot) && inv.countItem(item)==1,"ignored medicine cooldown");
        cooldown.invoke(rads,0d);
        var destination = h.absolutePos(new net.minecraft.core.BlockPos(21,1,4));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(destination));
        boolean[] used = {false}, effect = {false}, interrupted = {false};
        var enemy = new net.minecraft.world.entity.monster.Zombie[1];
        if (defend) {
            inv.add(new ItemStack(Items.DIAMOND_SWORD));
            h.assertTrue(Radiation.treat(bot),"unable to start treatment before ambush");
        }
        h.onEachTick(() -> {
            try {
                if (x) rate.invoke(rads,2d);
                if (defend && Radiation.treating(bot) && enemy[0]==null) {
                    var z = h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,new net.minecraft.core.BlockPos(5,1,4));
                    z.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.LEATHER_HELMET));
                    z.setTarget(bot);
                    z.setHealth(7);
                    enemy[0] = z;
                }
                if (defend && enemy[0]!=null && !Radiation.treating(bot) && inv.countItem(item)==2
                        && (double)buffer.invoke(rads,false)==0) interrupted[0] = true;
                used[0] |= Radiation.treating(bot);
                effect[0] |= x ? (double)resistance.invoke(rads)>0 : (double)buffer.invoke(rads,name.endsWith("slow"))>0;
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        h.succeedWhen(() -> {
            double remaining;
            try { remaining = (double)total.invoke(rads); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            int packed = Packs.contents(bot).stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
            if (defend) h.assertTrue(interrupted[0] && enemy[0]!=null && !enemy[0].isAlive()
                    && enemy[0].getLastHurtByMob()==bot, "defense interrupted="+interrupted[0]+" used="+used[0]+" effect="+effect[0]+" enemy="+enemy[0]+" "+bot.brain.debugAction());
            h.assertTrue(used[0] && effect[0] && !bot.isUsingItem() && bot.blockPosition().closerThan(destination,3)
                    && (x || remaining < 369.99) && packed==1 && inv.countItem(item)==1
                    && inv.items.stream().anyMatch(s -> s.is(item) && s.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)),
                    name+" use "+used[0]+" effect "+effect[0]+" remaining "+remaining+" packed "+packed+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_hazmat",timeoutTicks=240)
    public static void packedHazmat(GameTestHelper h) throws Exception { radiation(h,false); }

    @GameTest(template="arena",batch="npc_hazmat_partial",timeoutTicks=240)
    public static void occupiedHazmatSlot(GameTestHelper h) throws Exception { radiation(h,true); }

    private static void radiation(GameTestHelper h, boolean occupied) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("nuclearcraftneohaul") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=0;x<24;x++) for (int z=0;z<8;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,2,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        Wearables.equip(bot,Packs::isPack);
        if (occupied) bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
        for (String part : java.util.List.of("helmet","chestplate","leggings","boots"))
            inv.add(stack("nuclearcraftneohaul:hazmat_"+part));
        h.assertTrue(Packs.stow(bot,s -> BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().startsWith("hazmat_"))==4,
                "packing hazmat");
        var helper = Class.forName("com.nred.nuclearcraft.radiation.RadiationHelper");
        var resistance = helper.getMethod("getArmorInventoryRadResistance",net.minecraft.world.entity.LivingEntity.class);
        var read = helper.getMethod("getEntityRadiation",net.minecraft.world.entity.LivingEntity.class);
        var rads = read.invoke(null,bot);
        var set = read.getReturnType().getMethod("setRadiationLevel",double.class);
        set.invoke(rads,0d);
        bot.record.autoEquip = true;
        Radiation.protect(bot);
        h.assertTrue(Packs.contents(bot).size()==4,"used suit without exposure");
        bot.record.autoEquip = false;
        set.invoke(rads,2d);
        Radiation.protect(bot);
        h.assertTrue(Packs.contents(bot).size()==4,"ignored autoequip opt-out");
        bot.record.autoEquip = true;
        var order = dev.autisnautics.npc.ai.Order.goTo(h.absolutePos(new net.minecraft.core.BlockPos(21,1,4)));
        bot.brain.accept(order);
        h.onEachTick(() -> {
            try { set.invoke(rads,2d); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        h.succeedWhen(() -> {
            double value;
            try { value = (double)resistance.invoke(null,bot); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            h.assertTrue(bot.record.order==order && bot.getX()>h.absolutePos(new net.minecraft.core.BlockPos(3,1,4)).getX()
                    && value >= (occupied ? 7 : 9) && Packs.contents(bot).size()==(occupied ? 1 : 0),
                    "armor resistance "+value+" pack "+Packs.contents(bot)+" "+bot.brain.debugAction());
            if (occupied) h.assertTrue(bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).is(Items.IRON_HELMET)
                    && Packs.contents(bot).getFirst().is(stack("nuclearcraftneohaul:hazmat_helmet").getItem()),"replaced helmet");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_claw_smelt",timeoutTicks=1800)
    public static void packedClawsSmeltIron(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("artifacts") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=0;x<16;x++) for (int z=0;z<16;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.BEDROCK);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        Wearables.equip(bot,Packs::isPack);
        var claws = stack("artifacts:digging_claws").getItem();
        inv.add(new ItemStack(claws));
        h.assertTrue(Packs.stow(bot,s -> s.is(claws))==1,"packing claws");
        var iron = net.minecraft.world.level.block.Blocks.IRON_ORE.defaultBlockState();
        h.assertTrue(!Wearables.miningTier(bot,Packs.contents(bot)).harvests(iron),"forecast ignored opt-out");
        bot.record.autoEquip = true;
        h.assertTrue(Wearables.miningTier(bot,Packs.contents(bot)).harvests(iron)
                && !DiggingClaws.snapshot(bot).harvests(iron),"forecast must leave claws packed");
        var target = new net.minecraft.core.BlockPos(11,1,4);
        h.setBlock(target,iron);
        inv.add(new ItemStack(Items.FURNACE));
        inv.add(new ItemStack(Items.COAL,2));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:iron_ingot",1,bot.blockPosition(),9,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && inv.countItem(Items.IRON_INGOT)>0 && h.getBlockState(target).isAir()
                    && DiggingClaws.snapshot(bot).harvests(iron) && inv.countItem(Items.FURNACE)==1,
                    "iron order "+bot.brain.debugAction()+" "+inv.items);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_claw_ore",timeoutTicks=540)
    public static void clawsMineIron(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("artifacts") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=0;x<16;x++) for (int z=0;z<16;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        Wearables.equip(bot,Packs::isPack);
        var claws = stack("artifacts:digging_claws").getItem();
        inv.add(new ItemStack(claws));
        h.assertTrue(Packs.stow(bot,s -> s.is(claws))==1,"packing claws");
        var iron = net.minecraft.world.level.block.Blocks.IRON_ORE.defaultBlockState();
        var diamond = net.minecraft.world.level.block.Blocks.DIAMOND_ORE.defaultBlockState();
        var before = DiggingClaws.snapshot(bot);
        h.assertTrue(!before.harvests(iron) && !dev.autisnautics.npc.ai.InventoryHelper.canHarvest(bot,iron),"unworn bonus");
        var target = new net.minecraft.core.BlockPos(11,1,4);
        h.setBlock(target,iron);
        var product = NpcGameTests.ironDrop(h,h.absolutePos(target),bot);
        bot.record.autoEquip = true;
        bot.brain.accept(dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore",h.absolutePos(target),4,1));
        h.succeedWhen(() -> {
            var active = DiggingClaws.snapshot(bot);
            h.assertTrue(active.harvests(iron) && !active.harvests(diamond) && !before.harvests(iron),
                    "expected configured stone tier "+active);
            h.assertTrue(!dev.autisnautics.npc.ai.InventoryHelper.canHarvest(bot,diamond),"diamond with stone tier");
            h.assertTrue(inv.countItem(product)>0 && h.getBlockState(target).isAir()
                    && inv.items.stream().noneMatch(s -> s.is(net.minecraft.tags.ItemTags.PICKAXES)),
                    "expected "+product+" in "+inv.items+" "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_glove_attack",timeoutTicks=400)
    public static void packedPowerGlove(GameTestHelper h) { gloves(h,"power_glove"); }

    @GameTest(template="arena",batch="npc_glove_mine",timeoutTicks=400)
    public static void packedDiggingClaws(GameTestHelper h) { gloves(h,"digging_claws"); }

    @GameTest(template="arena",batch="npc_glove_speed",timeoutTicks=400)
    public static void packedFeralClaws(GameTestHelper h) { gloves(h,"feral_claws"); }

    @GameTest(template="arena",batch="npc_glove_fire",timeoutTicks=400)
    public static void packedFireGauntlet(GameTestHelper h) { gloves(h,"fire_gauntlet"); }

    @GameTest(template="arena",batch="npc_glove_absorb",timeoutTicks=400)
    public static void packedVampiricGlove(GameTestHelper h) { gloves(h,"vampiric_glove"); }

    private static void gloves(GameTestHelper h,String glove) {
        boolean fight = !glove.equals("digging_claws");
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("artifacts") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=0;x<16;x++) for (int z=0;z<16;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        Wearables.equip(bot,Packs::isPack);
        var desired = stack("artifacts:"+glove).getItem();
        inv.add(new ItemStack(desired));
        h.assertTrue(Packs.stow(bot,s -> s.is(desired))==1,"packing glove");
        var other = stack(fight ? "artifacts:digging_claws" : "artifacts:power_glove").getItem();
        inv.add(new ItemStack(other));
        Wearables.prepareHands(bot,fight);
        h.assertTrue(Packs.contents(bot).stream().anyMatch(s -> s.is(desired)),"ignored opt out");
        bot.record.autoEquip = true;
        Wearables.autoEquip(bot);
        h.assertTrue(inv.countItem(other)==1 && Packs.contents(bot).stream().anyMatch(s -> s.is(desired)),"idle chose glove");
        var attribute = switch (glove) {
            case "feral_claws" -> net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED;
            case "digging_claws" -> net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_BREAK_SPEED;
            default -> net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE;
        };
        double initial = bot.getAttributeValue(attribute);
        var target = new net.minecraft.core.BlockPos(11,1,4);
        var enemy = fight ? h.spawn(net.minecraft.world.entity.EntityType.ZOMBIE,target) : null;
        if (fight) {
            enemy.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.LEATHER_HELMET));
            enemy.setNoAi(true);
            enemy.setHealth(5);
            if (glove.equals("fire_gauntlet")) enemy.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,new ItemStack(Items.NETHERITE_HELMET));
            bot.brain.accept(dev.autisnautics.npc.ai.Order.attack(enemy.getUUID(),dev.autisnautics.npc.ai.Order.stay(bot.blockPosition())));
        } else {
            h.setBlock(target,net.minecraft.world.level.block.Blocks.CLAY);
            bot.brain.accept(dev.autisnautics.npc.ai.Order.gather("minecraft:clay",h.absolutePos(target),4,1));
        }
        h.succeedWhen(() -> {
            h.assertTrue(Wearables.slots(bot).stream().anyMatch(s -> s.get().is(desired))
                && Packs.contents(bot).stream().noneMatch(s -> s.is(desired)), "glove transfer failed");
            if (glove.equals("fire_gauntlet")) {
                h.assertTrue(enemy.getLastHurtByMob()==bot && enemy.isOnFire(),"no ignition");
                enemy.discard();
            } else if (glove.equals("vampiric_glove")) {
                try {
                    var type = ((java.util.function.Supplier<?>)Class.forName("artifacts.registry.ModDataComponents")
                        .getField("DAMAGE_ABSORPTION").get(null)).get();
                    h.assertTrue((boolean)Class.forName("artifacts.equipment.EquipmentHelper").getMethod("hasAbilityActive",
                        net.minecraft.core.component.DataComponentType.class,net.minecraft.world.entity.LivingEntity.class,
                        boolean.class).invoke(null,type,bot,true),"absorption ability inactive");
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            } else h.assertTrue(bot.getAttributeValue(attribute)>initial,"glove bonus missing "+bot.getAttributeValue(attribute));
            if (!glove.equals("fire_gauntlet")) h.assertTrue(fight ? !enemy.isAlive() && enemy.getLastHurtByMob()==bot : inv.countItem(Items.CLAY_BALL)>0,
                "task incomplete "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_magnet_toggle", timeoutTicks = 200)
    public static void ringSwitch(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus")) { h.succeed(); return; }
        var ring = stack("enigmaticlegacyplus:magnet_ring");
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.getInventory().add(ring.copy());
        var disabled = ring.getItem().getClass().getMethod("hasMagnetEffectsDisabled",net.minecraft.world.entity.LivingEntity.class);
        var toggle = "npc toggle "+bot.record.name+" enigmaticlegacyplus:magnet_ring";
        Wearables.autoEquip(bot);
        h.assertTrue(bot.getInventory().countItem(ring.getItem())==1,"equipped despite opt-out");
        bot.record.autoEquip = true;
        Wearables.autoEquip(bot);
        h.assertTrue(!(boolean)disabled.invoke(ring.getItem(),bot),"ring did not activate");
        command(h,toggle);
        var attractor = stack("artifacts:universal_attractor");
        if (!attractor.isEmpty()) bot.getInventory().add(attractor.copy());
        Wearables.autoEquip(bot);
        Wearables.prepareMagnet(bot);
        if (!attractor.isEmpty()) h.assertTrue(bot.getInventory().countItem(attractor.getItem())==1,"stacked two magnets");
        h.assertTrue((boolean)disabled.invoke(ring.getItem(),bot),"overrode disabled ring");
        command(h,toggle);
        h.assertTrue(!(boolean)disabled.invoke(ring.getItem(),bot),"ring not reactivated");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_toggle")
    public static void switchWornGoggles(GameTestHelper h) throws Exception {
        var goggles = stack("artifacts:night_vision_goggles");
        if (goggles.isEmpty()) { h.succeed(); return; }
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.getInventory().add(goggles.copy());
        var worn = Wearables.equip(bot, s -> s.is(goggles.getItem()));
        h.assertTrue(!worn.isEmpty(), "no goggles");
        var server = h.getLevel().getServer();
        String command = "npc toggle " + bot.record.name + " artifacts:night_vision_goggles";
        var source = server.createCommandSourceStack().withPermission(2);
        for (boolean disabled : new boolean[]{true,false}) {
            server.getCommands().getDispatcher().execute(command, source);
            h.assertTrue(Wearables.slots(bot).stream().anyMatch(s -> s.get().is(worn.getFirst().getItem())
                && ArtifactActions.disabled(s.get()) == disabled), "toggle failed");
        }
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_moving_saw")
    @SuppressWarnings("unchecked")
    public static void predictMovingSaw(GameTestHelper h) throws Exception {
        if (!Contraptions.active()) { h.succeed(); return; }
        String root = "com.simibubi.create.content.contraptions.";
        Class<?> base = Class.forName(root + "Contraption");
        Object machine = Class.forName(root + "mounted.MountedContraption").getConstructor().newInstance();
        var zero = net.minecraft.core.BlockPos.ZERO;
        base.getField("bounds").set(machine, new net.minecraft.world.phys.AABB(zero));
        base.getField("anchor").set(machine, zero);
        var blocks = (java.util.Map<Object,Object>)base.getMethod("getBlocks").invoke(machine);
        var saw = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:mechanical_saw"));
        blocks.put(zero,new net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo(zero,saw.defaultBlockState(),null));
        Class<?> type = Class.forName(root + "OrientedContraptionEntity");
        var entity = (net.minecraft.world.entity.Entity)type.getMethod("create",net.minecraft.world.level.Level.class,base,net.minecraft.core.Direction.class)
            .invoke(null,h.getLevel(),machine,net.minecraft.core.Direction.NORTH);
        var pos = h.absolutePos(new net.minecraft.core.BlockPos(6,1,6));
        entity.setPos(pos.getX(),pos.getY(),pos.getZ());
        entity.setOldPosAndRot();
        entity.xo -= 0.5;
        var valid = Class.forName(root+"AbstractContraptionEntity").getDeclaredField("prevPosInvalid");
        valid.setAccessible(true);
        valid.setBoolean(entity,false);
        var center = (net.minecraft.world.phys.Vec3)type.getMethod("toGlobalVector",net.minecraft.world.phys.Vec3.class,float.class)
            .invoke(entity,net.minecraft.world.phys.Vec3.atCenterOf(zero),1f);
        var ahead = center.add(2,-0.9,0);
        h.assertTrue(Contraptions.moving(entity), "no motion");
        h.assertTrue(Contraptions.threatens(entity,ahead,net.minecraft.world.phys.Vec3.ZERO), "missed crossing saw");
        h.assertTrue(!Contraptions.threatens(entity,ahead.add(0,0,3),net.minecraft.world.phys.Vec3.ZERO), "blocked safe lane");
        for (int x=2;x<13;x++) for (int z=2;z<13;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,8,1,6);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        bot.setOnGround(true);
        h.getLevel().addFreshEntity(entity);
        try {
            bot.brain.tick(1);
            h.assertTrue(bot.brain.debugAction().equals("avoid moving machine") && bot.zza > 0,
                "did not steer out of saw path: " + bot.brain.debugAction() + " at " + bot.position() + " saw " + center);
        } finally {
            entity.discard();
        }
        bot.brain.tick(1);
        h.assertTrue(bot.record.order == home && !bot.brain.debugAction().equals("avoid moving machine"), "order lost after hazard");
        NpcGameTests.done(bot);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_toolbelt", timeoutTicks = 400)
    public static void mineFromBelt(GameTestHelper h) {
        var belt = stack("toolbelt:belt");
        if (belt.isEmpty()) { h.succeed(); return; }
        for (int x=2; x<=9; x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(6,1,4,net.minecraft.world.level.block.Blocks.IRON_ORE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var expectedIron = NpcGameTests.ironDrop(h, h.absolutePos(new net.minecraft.core.BlockPos(6,1,4)), bot);
        bot.getInventory().add(belt.copy());
        h.assertTrue(!Wearables.equip(bot, s -> s.is(belt.getItem())).isEmpty(), "belt not worn");
        bot.getInventory().add(new ItemStack(Items.IRON_PICKAXE));
        h.assertTrue(Packs.stow(bot, s -> s.is(Items.IRON_PICKAXE)) == 1, "belt storage failed");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore", bot.blockPosition(), 6, 1));
        h.succeedWhen(() -> {
            h.assertTrue(bot.getInventory().countItem(expectedIron) == 1 && bot.getInventory().countItem(Items.IRON_PICKAXE) == 1, "pick or ore missing");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_flight", timeoutTicks = 650)
    public static void flyToRaisedPlatform(GameTestHelper h) throws Exception {
        crossing(h, true, Landing.SAFE);
    }

    @GameTest(template = "arena", batch = "npc_flight_manual", timeoutTicks = 650)
    public static void flyWithoutHover(GameTestHelper h) throws Exception {
        crossing(h, false, Landing.SAFE);
    }

    @GameTest(template = "arena", batch = "npc_flight_danger", timeoutTicks = 300)
    public static void refuseMagmaLanding(GameTestHelper h) throws Exception {
        crossing(h, true, Landing.MAGMA);
    }

    private enum Landing { SAFE, MAGMA, COIL }

    @GameTest(template = "arena", batch = "npc_flight_coil", timeoutTicks = 300)
    public static void refuseElectrifiedLanding(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("createaddition")) { h.succeed(); return; }
        crossing(h, true, Landing.COIL);
    }

    @SuppressWarnings("unchecked")
    private static void crossing(GameTestHelper h, boolean hover, Landing landing) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create_jetpack")) { h.succeed(); return; }
        var pack = stack("create_jetpack:jetpack");
        var air = (net.minecraft.core.component.DataComponentType<Integer>)Class.forName("com.simibubi.create.AllDataComponents")
            .getField("BACKTANK_AIR").get(null);
        for (int x=1;x<=17;x++) for (int z=2;z<=10;z++) {
            if (x < 6) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.BEDROCK);
            if (x >= 12) h.setBlock(x,6,z,net.minecraft.world.level.block.Blocks.BEDROCK);
            if (x == 9) for (int y=0;y<=8;y++) h.setBlock(x,y,z,net.minecraft.world.level.block.Blocks.BEDROCK);
        }
        var bot = NpcGameTests.spawn(h,3,1,6);
        bot.getInventory().clearContent();
        pack.set(air, 1);
        bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, pack);
        h.assertTrue(!bot.jetpacks.ready(bot, 35), "would launch with empty reserve");
        pack.set(air, 600);
        var destination = h.absolutePos(new net.minecraft.core.BlockPos(14,7,6));
        setHover(bot, hover);
        if (landing == Landing.COIL) h.setBlock(14,6,8,
                BuiltInRegistries.BLOCK.get(ResourceLocation.parse("createaddition:tesla_coil")).defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.DOWN));
        if (landing == Landing.MAGMA) h.setBlock(14,6,6,net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(destination));
        if (landing != Landing.SAFE) {
            h.onEachTick(() -> h.assertTrue(bot.getY() < destination.getY(), "flew toward " + landing));
            h.runAtTickTime(250, () -> {
                h.assertTrue(!bot.blockPosition().equals(destination), "landed near " + landing);
                NpcGameTests.done(bot);
                h.succeed();
            });
            return;
        }
        boolean[] airborne = {false};
        h.succeedWhen(() -> {
            var p = bot.blockPosition().subtract(h.absolutePos(net.minecraft.core.BlockPos.ZERO));
            if (p.getX() == 9 && p.getY() >= 9 && !bot.onGround()) airborne[0] = true;
            h.assertTrue(airborne[0] && bot.onGround() && bot.blockPosition().equals(destination)
                && bot.record.order.type == dev.autisnautics.npc.ai.Order.Type.STAY && pack.getOrDefault(air,600) < 600,
                "flight at " + p + " airborne=" + airborne[0] + " air=" + pack.get(air) + " " + bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    private static void setHover(dev.autisnautics.npc.bot.BotPlayer bot, boolean hover) throws Exception {
        var key = Class.forName("com.possible_triangle.flightlib.api.FlightKey");
        var event = Class.forName("com.possible_triangle.flightlib.logic.network.KeyPressedEvent");
        var mode = event.getConstructor(key, boolean.class, boolean.class)
            .newInstance(key.getField("TOGGLE_HOVER").get(null), hover, false);
        event.getMethod("access$handle", event, net.minecraft.server.level.ServerPlayer.class).invoke(null, mode, bot);
    }

    @GameTest(template = "arena", batch = "npc_jetpack", timeoutTicks = 500)
    public static void brakeWithJetpack(GameTestHelper h) throws Exception {
        jetpackLanding(h, false);
    }

    @GameTest(template = "arena", batch = "npc_hover", timeoutTicks = 500)
    public static void hoverWithJetpack(GameTestHelper h) throws Exception {
        jetpackLanding(h, true);
    }

    @SuppressWarnings("unchecked")
    private static void jetpackLanding(GameTestHelper h, boolean hover) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create_jetpack")) { h.succeed(); return; }
        var pack = stack("create_jetpack:jetpack");
        var air = (net.minecraft.core.component.DataComponentType<Integer>)Class.forName("com.simibubi.create.AllDataComponents")
            .getField("BACKTANK_AIR").get(null);
        pack.set(air, 600);
        dryFlightArena(h,6,5);
        var bot = NpcGameTests.spawn(h,6,1,6);
        bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, pack);
        var floor = h.absolutePos(new net.minecraft.core.BlockPos(6,1,6));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(floor));
        var key = Class.forName("com.possible_triangle.flightlib.api.FlightKey");
        setHover(bot, hover);
        var up = key.getField("UP").get(null);
        var pressed = key.getMethod("isPressed", net.minecraft.world.entity.LivingEntity.class);
        // Create bills compressed air only on world ticks divisible by 20.
        // Begin a fast descent just before that boundary so a short pulse is billed.
        boolean[] started = {false}, thrust = {false}, slowed = {false};
        h.succeedWhen(() -> {
            if (!started[0] && h.getLevel().getGameTime() % 20 == 18) {
                bot.teleportTo(floor.getX() + 0.5, floor.getY() + 10, floor.getZ() + 0.5);
                bot.setOnGround(false);
                bot.setDeltaMovement(0, -0.65, 0);
                started[0] = true;
            }
            h.assertTrue(started[0], "waiting for charge boundary");
            try {
                boolean held = (boolean)pressed.invoke(up, bot);
                if (held) thrust[0] = true;
                if ((hover || thrust[0]) && !bot.onGround() && bot.getDeltaMovement().y > -0.4
                        && bot.getY() < floor.getY() + 9) slowed[0] = true;
                h.assertTrue(!held && (hover || thrust[0]) && slowed[0] && bot.onGround()
                    && bot.blockPosition().getY() == floor.getY() && pack.getOrDefault(air,600) < 600,
                    "thrust=" + thrust[0] + " slowed=" + slowed[0] + " air=" + pack.get(air) + " pos=" + bot.position());
                NpcGameTests.done(bot);
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        });
    }

    // A generated ocean can otherwise flood the arena during a hover or descent.
    private static void dryFlightArena(GameTestHelper h, int center, int r) {
        for (int x=center-r;x<=center+r;x++) for (int z=center-r;z<=center+r;z++) for (int y=0;y<=15;y++) {
            boolean wall = Math.abs(x-center)==r || Math.abs(z-center)==r || y==0 || y==15;
            h.setBlock(x,y,z,wall ? net.minecraft.world.level.block.Blocks.GLASS : net.minecraft.world.level.block.Blocks.AIR);
        }
    }

    @GameTest(template = "arena", batch = "npc_cave_dive", timeoutTicks = 1500)
    public static void caveDivingGear(GameTestHelper h) { swimKit(h,true,false); }

    @GameTest(template = "arena", batch = "npc_fins", timeoutTicks = 1500)
    public static void turtleAndFlippers(GameTestHelper h) { swimKit(h,false,false); }

    @GameTest(template = "arena", batch = "npc_keep_helmet", timeoutTicks = 1500)
    public static void keepHelmetOnDive(GameTestHelper h) { swimKit(h,true,true); }

    private static void swimKit(GameTestHelper h,boolean caves,boolean occupied) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("sophisticatedbackpacks") || !mods.isLoaded(caves ? "alexscaves" : "artifacts")) {
            h.succeed(); return;
        }
        NpcGameTests.pool(h,false);
        var bot = NpcGameTests.spawn(h,2,11,3);
        var head = net.minecraft.world.entity.EquipmentSlot.HEAD;
        var legs = net.minecraft.world.entity.EquipmentSlot.LEGS;
        var inv = bot.getInventory();
        inv.clearContent();
        var helmet = stack(caves ? "alexscaves:diving_helmet" : "minecraft:turtle_helmet");
        var fins = stack(caves ? "alexscaves:diving_leggings" : "artifacts:flippers");
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(helmet.copy());
        inv.add(fins.copy());
        h.assertTrue(Packs.stow(bot,s -> true)==2,"swim kit not packed");
        if (occupied) bot.setItemSlot(head,new ItemStack(Items.IRON_HELMET));
        inv.add(new ItemStack(Items.IRON_SHOVEL));
        var speed = net.neoforged.neoforge.common.NeoForgeMod.SWIM_SPEED;
        double base = bot.getAttributeValue(speed);
        bot.record.autoEquip = true;
        var gather = dev.autisnautics.npc.ai.Order.gather("minecraft:clay",h.absolutePos(new net.minecraft.core.BlockPos(10,1,3)),12,1);
        bot.brain.accept(gather);
        boolean[] used = {false};
        h.succeedWhen(() -> {
            if (bot.record.order==gather && bot.isUnderWater() && bot.getAttributeValue(speed)>base) {
                boolean worn = caves ? bot.getItemBySlot(legs).is(fins.getItem())
                    : Wearables.slots(bot).stream().anyMatch(s -> s.get().is(fins.getItem()));
                used[0] |= worn && (occupied ? bot.getItemBySlot(head).is(Items.IRON_HELMET)
                    : bot.getItemBySlot(head).is(helmet.getItem()) && net.minecraft.world.effect.MobEffectUtil.hasWaterBreathing(bot));
            }
            h.assertTrue(used[0] && inv.countItem(Items.CLAY_BALL)>0
                && (occupied ? bot.getItemBySlot(head).is(Items.IRON_HELMET)
                    && Packs.contents(bot).stream().anyMatch(s -> s.is(helmet.getItem())) : Packs.contents(bot).isEmpty()),
                "swim gear active="+used[0]+" speed="+bot.getAttributeValue(speed)+" base="+base+" head="+bot.getItemBySlot(head)
                    +" legs="+bot.getItemBySlot(legs)+" clay="+inv.countItem(Items.CLAY_BALL)+" cargo="+Packs.contents(bot));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_snorkel", timeoutTicks = 1500)
    public static void packedSnorkel(GameTestHelper h) throws Exception { dive(h,"snorkel",true); }

    @GameTest(template = "arena", batch = "npc_copper_dive", timeoutTicks = 1500)
    public static void copperDive(GameTestHelper h) throws Exception { dive(h,"copper",true); }

    @GameTest(template = "arena", batch = "npc_netherite_dive", timeoutTicks = 1500)
    public static void netheriteDive(GameTestHelper h) throws Exception { dive(h,"netherite",true); }

    @GameTest(template = "arena", batch = "npc_manual_dive", timeoutTicks = 1500)
    public static void manualDive(GameTestHelper h) throws Exception { dive(h,"copper",false); }

    @SuppressWarnings("unchecked")
    private static void dive(GameTestHelper h,String material,boolean automatic) throws Exception {
        boolean snorkel = material.equals("snorkel");
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("sophisticatedbackpacks") || !mods.isLoaded(snorkel ? "artifacts" : "create")) {
            h.succeed(); return;
        }
        NpcGameTests.pool(h,false);
        var bot = NpcGameTests.spawn(h,2,11,3);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        var gear = stack(snorkel ? "artifacts:snorkel" : "create:"+material+"_diving_helmet");
        inv.add(gear.copy());
        var air = snorkel ? null : (net.minecraft.core.component.DataComponentType<Integer>)Class.forName("com.simibubi.create.AllDataComponents")
            .getField("BACKTANK_AIR").get(null);
        if (!snorkel) {
            var tank = stack("create:"+material+"_backtank");
            var empty = tank.copy();
            empty.set(air,0);
            inv.add(empty);
            tank.set(air,600);
            inv.add(tank);
        }
        h.assertTrue(Packs.stow(bot,s -> true)==(snorkel?1:3),"diving kit not packed");
        inv.add(new ItemStack(Items.IRON_SHOVEL));
        bot.record.autoEquip = automatic;
        var gather = dev.autisnautics.npc.ai.Order.gather("minecraft:clay",h.absolutePos(new net.minecraft.core.BlockPos(10,1,3)),12,1);
        bot.brain.accept(gather);
        boolean[] used = {false};
        h.succeedWhen(() -> {
            var chest = bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
            var head = bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD);
            if (bot.record.order==gather && bot.isUnderWater()) {
                if (snorkel) used[0] |= net.minecraft.world.effect.MobEffectUtil.hasWaterBreathing(bot)
                    && Wearables.slots(bot).stream().anyMatch(s -> s.get().is(gear.getItem()));
                else used[0] |= head.is(gear.getItem()) && chest.getOrDefault(air,0)>0 && chest.getOrDefault(air,600)<600;
            }
            h.assertTrue(inv.countItem(Items.CLAY_BALL)>0 && (automatic ? used[0] : head.isEmpty() && chest.isEmpty())
                && Packs.contents(bot).size()==(automatic ? (snorkel?0:1) : 3),
                material+" used="+used[0]+" head="+head+" chest="+chest+" cargo="+Packs.contents(bot)+" clay="+inv.countItem(Items.CLAY_BALL));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_flamingo", timeoutTicks = 320)
    public static void flamingoLanding(GameTestHelper h) throws Exception { flamingo(h,false,false); }

    @GameTest(template = "arena", batch = "npc_flamingo_cooldown", timeoutTicks = 200)
    public static void flamingoCooldown(GameTestHelper h) throws Exception { flamingo(h,true,false); }

    @GameTest(template = "arena", batch = "npc_flamingo_wings", timeoutTicks = 320)
    public static void wingsBeforeFlamingo(GameTestHelper h) throws Exception { flamingo(h,false,true); }

    private static void flamingo(GameTestHelper h, boolean cooldown, boolean wings) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("artifacts")) { h.succeed(); return; }
        dryFlightArena(h,11,6);
        var bot = NpcGameTests.spawn(h,11,1,11);
        var gear = stack("artifacts:helium_flamingo");
        bot.getInventory().add(gear.copy());
        h.assertTrue(!Wearables.equip(bot,s -> s.is(gear.getItem())).isEmpty(),"flamingo not worn");
        var target = bot.blockPosition();
        var home = dev.autisnautics.npc.ai.Order.stay(target);
        bot.brain.accept(home);
        var platform = Class.forName("artifacts.platform.PlatformServices").getMethod("getPlatformHelper").invoke(null);
        var state = Class.forName("artifacts.platform.PlatformHelper").getMethod("getSwimData",net.minecraft.world.entity.LivingEntity.class).invoke(platform,bot);
        var type = Class.forName("artifacts.component.SwimData");
        var swimming = type.getMethod("isSwimming");
        var charge = type.getMethod("getSwimProgress");
        float health = bot.getHealth();
        boolean[] slowed = {false}, gliding = {false}, usedFlamingo = {false}, falling = {false};
        if (cooldown) {
            bot.getCooldowns().addCooldown(gear.getItem(),240);
            h.setBlock(11,0,11,net.minecraft.world.level.block.Blocks.HAY_BLOCK);
        }
        if (wings) bot.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,new ItemStack(Items.ELYTRA));
        h.runAfterDelay(3,() -> bot.teleportTo(target.getX()+0.5,target.getY()+11,target.getZ()+0.5));
        h.succeedWhen(() -> {
            try {
                boolean active = (boolean)swimming.invoke(state);
                double used = (double)charge.invoke(state);
                if (active && used>0 && !bot.onGround() && bot.getDeltaMovement().y > -0.35) slowed[0] = true;
                falling[0] |= bot.getDeltaMovement().y <= -0.6;
                usedFlamingo[0] |= active || used>0;
                gliding[0] |= bot.isFallFlying();
                boolean expected = cooldown ? falling[0] && !usedFlamingo[0] && bot.getCooldowns().isOnCooldown(gear.getItem())
                    : wings ? gliding[0] && !usedFlamingo[0] : slowed[0];
                h.assertTrue(expected && !active && bot.onGround() && (cooldown || bot.getHealth()>=health) && bot.record.order==home,
                    "flamingo slowed="+slowed[0]+" active="+active+" used="+used+" hp="+bot.getHealth()+" y="+bot.getY());
                NpcGameTests.done(bot);
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        });
    }

    @GameTest(template = "arena", batch = "npc_majestic_wings", timeoutTicks = 260)
    public static void majesticWings(GameTestHelper h) { wings(h,"enigmaticlegacyplus:majestic_elytra",false); }

    @GameTest(template = "arena", batch = "npc_elytra", timeoutTicks = 260)
    public static void vanillaWings(GameTestHelper h) { wings(h,"minecraft:elytra",false); }

    @GameTest(template = "arena", batch = "npc_back_wings", timeoutTicks = 260)
    public static void armoredWings(GameTestHelper h) { wings(h,"minecraft:elytra",true); }

    @GameTest(template = "arena", batch = "npc_soul_wings", timeoutTicks = 260)
    public static void soulWings(GameTestHelper h) { wings(h,"deeperdarker:soul_elytra",false); }

    @GameTest(template = "arena", batch = "npc_hawk_wings", timeoutTicks = 260)
    public static void hawkWings(GameTestHelper h) { wings(h,"alexsmobs:tarantula_hawk_elytra",false); }

    @GameTest(template = "arena", batch = "npc_ignitium_wings", timeoutTicks = 260)
    public static void ignitiumWings(GameTestHelper h) { wings(h,"cataclysm:ignitium_elytra_chestplate",false); }

    @GameTest(template = "arena", batch = "npc_machine_bounds")
    public static void machineBounds(GameTestHelper h) {
        var start = new net.minecraft.world.phys.Vec3(12000000,64,9000000);
        var near = start.add(-35,50,80);
        var local = dev.autisnautics.npc.ai.PathService.movingBounds(start,near);
        h.assertTrue(local.equals(new net.minecraft.world.phys.AABB(start,near).inflate(24)),"near route truncated");
        var box = dev.autisnautics.npc.ai.PathService.movingBounds(start,new net.minecraft.world.phys.Vec3(0,64,0));
        h.assertTrue(Math.abs(box.minX-(start.x-512*0.8-24)) < 1e-6
            && Math.abs(box.minZ-(start.z-512*0.6-24)) < 1e-6 && box.contains(start)
            && box.maxX == start.x+24,"unbounded or misdirected machine scan "+box);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_slime_wings", timeoutTicks = 260)
    public static void slimeWings(GameTestHelper h) { wings(h,"modernfoundry:slime_wings",false); }

    private static ItemStack flightGear(String id) {
        var item = stack(id);
        if (!id.equals("modernfoundry:slime_wings")) return item;
        // Bare registry stacks lack the material and modifier data on a finished tool.
        try {
            String tools = "modernmods.modernfoundry.library.tools.";
            return (ItemStack) Class.forName(tools+"helper.ToolBuildHandler")
                .getMethod("buildItemRandomMaterials",Class.forName(tools+"item.IModifiable"),net.minecraft.util.RandomSource.class)
                .invoke(null,item.getItem(),net.minecraft.util.RandomSource.create(717L));
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Could not build Slimelytra",ex);
        }
    }

    private static void wings(GameTestHelper h,String id,boolean armored) {
        if (armored && !net.neoforged.fml.ModList.get().isLoaded("elytraslot")
                || !id.startsWith("minecraft:") && !net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) {
            h.succeed(); return;
        }
        dryFlightArena(h,11,8);
        var bot = NpcGameTests.spawn(h,11,1,11);
        var wings = flightGear(id);
        var chest = net.minecraft.world.entity.EquipmentSlot.CHEST;
        // Flight Lib registers the diamond chestplate as a hover jetpack in development.
        if (armored) {
            bot.setItemSlot(chest,new ItemStack(Items.IRON_CHESTPLATE));
            bot.getInventory().add(wings.copy());
            h.assertTrue(!Wearables.equip(bot,s -> s.is(wings.getItem())).isEmpty(),"no back slot for "+id);
        } else {
            bot.getInventory().add(wings.copy());
            Wearables.equip(bot,s -> s.is(wings.getItem()));
            h.assertTrue(ItemStack.isSameItemSameComponents(bot.getItemBySlot(chest),wings),"chest equip failed for "+id);
        }
        var target = h.absolutePos(new net.minecraft.core.BlockPos(11,1,11));
        var home = dev.autisnautics.npc.ai.Order.stay(target);
        bot.brain.accept(home);
        float health = bot.getHealth();
        boolean[] flying = {false};
        h.runAfterDelay(2, () -> {
            bot.teleportTo(target.getX()+0.5,target.getY()+11,target.getZ()+0.5);
            if (armored) h.setBlock(11,0,11,net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
        });
        h.succeedWhen(() -> {
            if (bot.isFallFlying() && bot.getDeltaMovement().y > -0.35) flying[0] = true;
            h.assertTrue(flying[0] && bot.onGround() && bot.getHealth()>=health && bot.blockPosition().closerThan(target,4)
                && bot.record.order==home && (!armored || !bot.blockPosition().equals(target)) && (!armored || bot.getItemBySlot(chest).is(Items.IRON_CHESTPLATE)),
                id+" glide="+flying[0]+" hp="+bot.getHealth()+" relative="+h.relativePos(bot.blockPosition()));
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_glider", timeoutTicks = 300)
    public static void glideToGround(GameTestHelper h) throws Exception {
        var glider = stack("vc_gliders:paraglider_diamond");
        if (!net.neoforged.fml.ModList.get().isLoaded("vc_gliders")) { h.succeed(); return; }
        dryFlightArena(h,8,7);
        var bot = NpcGameTests.spawn(h,8,12,8);
        bot.getInventory().add(glider.copy());
        h.assertTrue(!Wearables.equip(bot, s -> s.is(glider.getItem())).isEmpty(), "glider not worn");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(h.absolutePos(new net.minecraft.core.BlockPos(8,1,8))));
        var active = Class.forName("net.venturecraft.gliders.util.GliderUtil")
            .getMethod("isGlidingWithActiveGlider", net.minecraft.world.entity.LivingEntity.class);
        boolean[] gliding = {false};
        h.succeedWhen(() -> {
            try {
                if (!bot.onGround() && (boolean)active.invoke(null, bot) && bot.getDeltaMovement().y > -0.5) gliding[0] = true;
            } catch (Exception ex) { throw new IllegalStateException(ex); }
            h.assertTrue(gliding[0] && bot.onGround(), "no controlled descent " + bot.position());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_cloud_ledge",timeoutTicks=260)
    public static void cloudLedge(GameTestHelper h) { ledge(h,2,Ledge.SAFE); }

    @GameTest(template="arena",batch="npc_angel_ledge",timeoutTicks=260)
    public static void angelLedge(GameTestHelper h) { ledge(h,5,Ledge.SAFE); }

    @GameTest(template="arena",batch="npc_angel_cooldown",timeoutTicks=260)
    public static void angelCooldown(GameTestHelper h) { ledge(h,5,Ledge.COOLDOWN); }

    @GameTest(template="arena",batch="npc_angel_ceiling",timeoutTicks=260)
    public static void angelCeiling(GameTestHelper h) { ledge(h,5,Ledge.CEILING); }

    @GameTest(template="arena",batch="npc_angel_high",timeoutTicks=260)
    public static void angelHighLedge(GameTestHelper h) { ledge(h,6,Ledge.SAFE); }

    @GameTest(template="arena",batch="npc_angel_magma",timeoutTicks=260)
    public static void angelMagma(GameTestHelper h) { ledge(h,5,Ledge.MAGMA); }

    private enum Ledge { SAFE, COOLDOWN, CEILING, MAGMA }

    private static void ledge(GameTestHelper h,int rise,Ledge condition) {
        boolean cooldown = condition==Ledge.COOLDOWN;
        boolean angel = rise>2;
        var gear = stack(angel ? "enigmaticlegacyplus:angel_blessing" : "artifacts:cloud_in_a_bottle");
        if (gear.isEmpty()) { h.succeed(); return; }
        var stone = net.minecraft.world.level.block.Blocks.BEDROCK;
        for (int x=2;x<=9;x++) for (int z=3;z<=7;z++)
            for (int y=0;y<=(x>=6 ? rise : 0);y++) h.setBlock(x,y,z,stone);
        if (condition==Ledge.CEILING) h.setBlock(5,6,5,stone);
        if (condition==Ledge.MAGMA) h.setBlock(6,rise,5,net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
        var bot = NpcGameTests.spawn(h,5,1,5);
        bot.getInventory().clearContent();
        bot.getInventory().add(gear.copy());
        h.assertTrue(!Wearables.equip(bot,s -> s.is(gear.getItem())).isEmpty(),"gear not worn");
        if (cooldown) bot.getCooldowns().addCooldown(gear.getItem(),400);
        var dest = h.absolutePos(new net.minecraft.core.BlockPos(6,rise+1,5));
        bot.brain.accept(dev.autisnautics.npc.ai.Order.goTo(dest));
        if (condition!=Ledge.SAFE) {
            h.onEachTick(() -> h.assertTrue(bot.getY()<dest.getY() && bot.getCooldowns().isOnCooldown(gear.getItem())==cooldown,"unsafe boost"));
            h.runAtTickTime(120,() -> { NpcGameTests.done(bot); h.succeed(); });
            return;
        }
        boolean[] boost = {false};
        h.succeedWhen(() -> {
            if (bot.getY()>dest.getY()-rise+1 && bot.getDeltaMovement().y>0.25) boost[0]=true;
            h.assertTrue(boost[0] && bot.onGround() && bot.blockPosition().equals(dest)
                    && bot.getHealth()==bot.getMaxHealth() && (!angel || bot.getCooldowns().isOnCooldown(gear.getItem())),
                    "ledge "+rise+" "+bot.blockPosition().subtract(dest)+" boost "+boost[0]+" hp "+bot.getHealth());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_cloud", timeoutTicks = 160)
    public static void cloudBreaksFall(GameTestHelper h) {
        var cloud = stack("artifacts:cloud_in_a_bottle");
        if (cloud.isEmpty()) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,9,4);
        bot.getInventory().add(cloud.copy());
        h.assertTrue(!Wearables.equip(bot, s -> s.is(cloud.getItem())).isEmpty(), "cloud not worn");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(h.absolutePos(new net.minecraft.core.BlockPos(4,1,4))));
        boolean[] motion = new boolean[2];
        h.succeedWhen(() -> {
            if (bot.getDeltaMovement().y < -0.4) motion[0] = true;
            if (motion[0] && bot.getDeltaMovement().y > 0.2) motion[1] = true;
            h.assertTrue(motion[1] && bot.onGround(), "no midair jump and landing " + java.util.Arrays.toString(motion) + bot.position());
            NpcGameTests.done(bot);
        });
    }

    private static ItemStack linked(String id, net.minecraft.core.GlobalPos access) throws Exception {
        ItemStack device = stack("ae2:" + id);
        Class<?> action = Class.forName("appeng.api.config.Actionable");
        device.getItem().getClass().getMethod("injectAEPower", ItemStack.class, double.class, action)
            .invoke(device.getItem(), device, 10000d, action.getField("MODULATE").get(null));
        Object handler = Class.forName("appeng.api.features.GridLinkables")
            .getMethod("get", net.minecraft.world.level.ItemLike.class).invoke(null, device.getItem());
        Class.forName("appeng.api.features.IGridLinkableHandler").getMethod("link", ItemStack.class, net.minecraft.core.GlobalPos.class)
            .invoke(handler, device, access);
        return device;
    }

    @GameTest(template = "arena", batch = "npc_ae2_network", timeoutTicks = 400)
    public static void terminalAndCraftingTerminalShareGrid(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.TRANSFER);
    }

    @GameTest(template = "arena", batch = "npc_auto_grid", timeoutTicks = 1000)
    public static void craftMissingOnGrid(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.CRAFT);
    }

    @GameTest(template = "arena", batch = "npc_partitioned_grid", timeoutTicks = 320)
    public static void routeMixedOresToPartitionedCell(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h, GridTest.PARTITION);
    }

    @GameTest(template = "arena", batch = "npc_packed_auto_grid", timeoutTicks = 1000)
    public static void craftFromPackedWirelessTerminal(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h, GridTest.PACKED_CRAFT);
    }

    @GameTest(template = "arena", batch = "npc_partial_supply", timeoutTicks = 1400)
    public static void mineAfterPartialSupply(GameTestHelper h) {
        for (int x=1;x<=16;x++) for (int z=1;z<=10;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(12,1,4);
        h.setBlock(pos, net.minecraft.world.level.block.Blocks.BARREL);
        h.setBlock(5,1,6,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
        h.setBlock(4,1,8,net.minecraft.world.level.block.Blocks.DIAMOND_ORE);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        barrel.setItem(0, new ItemStack(Items.DIAMOND, 8));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.IRON_PICKAXE));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        command(h, "npc supply " + bot.record.name + " set " + h.absolutePos(pos).toShortString().replace(",", "") + " minecraft:diamond");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,home));
        var withdraw = dev.autisnautics.npc.ai.Order.Type.WITHDRAW;
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order.type == withdraw, "did not try supply"))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.load(bot.record.order.save())))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == dev.autisnautics.npc.ai.Order.Type.CRAFT
                && barrel.isEmpty() && inv.countItem(Items.DIAMOND) == 8, "did not collect partial supply"))
            .thenWaitUntil(() -> {
                if (bot.record.order.type == withdraw) h.fail("retried exhausted supply");
                h.assertTrue(bot.record.order.type == dev.autisnautics.npc.ai.Order.Type.STAY
                    && inv.countItem(Items.DIAMOND_BLOCK) == 1 && inv.countItem(Items.DIAMOND) == 0,
                    "did not finish after mining " + bot.brain.debugAction());
            }).thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_supply", timeoutTicks = 750)
    public static void craftUsingBarrelSupply(GameTestHelper h) {
        for (int x=1;x<=16;x++) for (int z=2;z<=7;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(13,1,4);
        h.setBlock(pos, net.minecraft.world.level.block.Blocks.BARREL);
        h.setBlock(4,1,5,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var named = new ItemStack(Items.DIAMOND, 12);
        named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Keep"));
        barrel.setItem(0, named.copy());
        barrel.setItem(1, new ItemStack(Items.DIAMOND, 15));
        var bot = NpcGameTests.spawn(h,3,1,4);
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.DIAMOND, 2));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        command(h, "npc supply " + bot.record.name + " set " + h.absolutePos(pos).toShortString().replace(",", "") + " #c:gems/diamond");
        var saved = dev.autisnautics.npc.bot.BotRecord.load(bot.record.save());
        h.assertTrue(saved.supplies.describe().equals(bot.record.supplies.describe()) && saved.routes.describe().equals("[]"),
            "supply rules did not persist independently");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,home));
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order == home && inv.countItem(Items.DIAMOND_BLOCK) == 1,
                "no block: " + bot.brain.debugAction() + " carried=" + inv.countItem(Items.DIAMOND));
            h.assertTrue(inv.countItem(Items.DIAMOND) == 0 && ItemStack.matches(named,barrel.getItem(0))
                && barrel.getItem(1).getCount() == 8, "wrong ingredients or excess withdrawal");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_wireless_pair", timeoutTicks = 1100)
    public static void wirelessPigFeed(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h,GridTest.PAIR);
    }

    @GameTest(template = "arena", batch = "npc_wireless_hut", timeoutTicks = 6000)
    public static void wirelessSupplyHut(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h,GridTest.HUT);
    }

    @GameTest(template = "arena", batch = "npc_wireless_supply", timeoutTicks = 800)
    public static void craftUsingLinkedSupply(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h, GridTest.SUPPLY);
    }

    @GameTest(template = "arena", batch = "npc_wireless_route", timeoutTicks = 420)
    public static void sortViaLinkedWirelessTerminal(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h, GridTest.WIRELESS_ROUTE);
    }

    @GameTest(template = "arena", batch = "npc_supply_craft", timeoutTicks = 1000)
    public static void requestIngredientOnGrid(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.REQUEST);
    }

    @GameTest(template = "arena", batch = "npc_supply_wireless_craft", timeoutTicks = 1000)
    public static void requestIngredientOnWirelessGrid(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        terminalGrid(h, GridTest.WIRELESS_REQUEST);
    }

    @GameTest(template = "arena", batch = "npc_supply_revoke", timeoutTicks = 1000)
    public static void revokeIngredientRequest(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.REVOKE);
    }

    @GameTest(template = "arena", batch = "npc_cable_interface", timeoutTicks = 600)
    public static void cableInterfaceAndTerminal(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.CABLE_INTERFACE);
    }

    @GameTest(template = "arena", batch = "npc_face_grid", timeoutTicks = 1100)
    public static void routeToSelectedCableFace(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.FACE);
    }

    @GameTest(template = "arena", batch = "npc_up_terminal", timeoutTicks = 900)
    public static void floorPatternEncodingTerminal(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.FLOOR);
    }

    @GameTest(template = "arena", batch = "npc_down_terminal", timeoutTicks = 900)
    public static void ceilingPatternEncodingTerminal(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.CEILING);
    }

    @GameTest(template = "arena", batch = "npc_encode", timeoutTicks = 1200)
    public static void encodeAndUsePattern(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.ENCODE);
    }

    @GameTest(template = "arena", batch = "npc_process", timeoutTicks = 1800)
    public static void encodeFurnacePattern(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.FURNACE);
    }

    @GameTest(template = "arena", batch = "npc_mill_pattern", timeoutTicks = 1800)
    public static void encodeMillPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.MILL);
    }

    @GameTest(template = "arena", batch = "npc_mix_pattern", timeoutTicks = 1600)
    public static void encodeMixerPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.MIX);
    }

    @GameTest(template = "arena", batch = "npc_compact_pattern", timeoutTicks = 1600)
    public static void encodeCompactorPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.COMPACT);
    }

    @GameTest(template = "arena", batch = "npc_smoke_pattern", timeoutTicks = 1600)
    public static void encodeSmokerPattern(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.SMOKE);
    }

    @GameTest(template = "arena", batch = "npc_blast_pattern", timeoutTicks = 1600)
    public static void encodeBlastFurnacePattern(GameTestHelper h) throws Exception {
        terminalGrid(h, GridTest.BLAST);
    }

    @GameTest(template = "arena", batch = "npc_lava_pattern", timeoutTicks = 1800)
    public static void encodeLavaPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.LAVA);
    }

    @GameTest(template = "arena", batch = "npc_chocolate_pattern", timeoutTicks = 1800)
    public static void encodeChocolatePattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.CHOCOLATE);
    }

    private static long gridFluid(Object part, String fluidId, boolean seed) {
        try {
            var node = Class.forName("appeng.api.parts.IPart").getMethod("getGridNode").invoke(part);
            var grid = Class.forName("appeng.api.networking.IGridNode").getMethod("getGrid").invoke(node);
            var service = Class.forName("appeng.api.networking.IGrid").getMethod("getStorageService").invoke(grid);
            var inventory = Class.forName("appeng.api.networking.storage.IStorageService").getMethod("getInventory").invoke(service);
            var fluid = BuiltInRegistries.FLUID.get(ResourceLocation.parse(fluidId));
            var key = Class.forName("appeng.api.stacks.AEFluidKey").getMethod("of",net.minecraft.world.level.material.Fluid.class).invoke(null,fluid);
            var storage = Class.forName("appeng.api.storage.MEStorage");
            var keyClass = Class.forName("appeng.api.stacks.AEKey");
            if (seed) {
                var action = Class.forName("appeng.api.config.Actionable");
                var source = Class.forName("appeng.api.networking.security.IActionSource");
                return (long)storage.getMethod("insert",keyClass,long.class,action,source).invoke(inventory,key,1000L,
                    action.getField("MODULATE").get(null),source.getMethod("empty").invoke(null));
            }
            var available = storage.getMethod("getAvailableStacks").invoke(inventory);
            return (long)Class.forName("appeng.api.stacks.KeyCounter").getMethod("get",keyClass).invoke(available,key);
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }

    @GameTest(template = "arena", batch = "npc_melt_pattern", timeoutTicks = 1800)
    public static void encodeMeltPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.MELT);
    }

    @GameTest(template = "arena", batch = "npc_drain_pattern", timeoutTicks = 1800)
    public static void encodeDrainPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.DRAIN);
    }

    @GameTest(template = "arena", batch = "npc_fill_pattern", timeoutTicks = 1800)
    public static void encodeSpoutPattern(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        terminalGrid(h, GridTest.FILL);
    }

    @GameTest(template = "arena", batch = "npc_waystone", timeoutTicks = 500)
    public static void waystoneTravel(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("waystones")) { h.succeed(); return; }
        for (int x=1; x<=22; x++) for (int z=1; z<=12; z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var api = Class.forName("net.blay09.mods.waystones.api.WaystonesAPI");
        var style = Class.forName("net.blay09.mods.waystones.api.WaystoneStyle");
        var place = api.getMethod("placeWaystone", net.minecraft.world.level.Level.class, net.minecraft.core.BlockPos.class, style);
        var normal = Class.forName("net.blay09.mods.waystones.api.WaystoneStyles").getField("DEFAULT").get(null);
        var a = h.absolutePos(new net.minecraft.core.BlockPos(2,1,4));
        var b = a.east(19);
        for (var p : java.util.List.of(a,b))
            h.assertTrue(((java.util.Optional<?>) place.invoke(null,h.getLevel(),p,normal)).isPresent(),"place stone");
        var bot = NpcGameTests.spawn(h,3,1,4);
        String cmd = "npc waystone " + bot.record.name + " ";
        String first = a.toShortString().replace(",","");
        String second = b.toShortString().replace(",","");
        int selected = bot.getInventory().selected;
        var held = bot.getMainHandItem().copy();
        command(h,cmd + first);
        h.assertTrue(selected == bot.getInventory().selected && ItemStack.matches(held,bot.getMainHandItem()),"restore held item");
        h.assertTrue("Unknown destination.".equals(dev.autisnautics.npc.ai.WaystoneTravel.use(bot,a,b)), "unknown stone");
        bot.teleportTo(b.getX()-0.5,b.getY(),b.getZ()+0.5);
        bot.giveExperienceLevels(20);
        command(h,cmd + second);
        h.assertTrue(selected == bot.getInventory().selected && ItemStack.matches(held,bot.getMainHandItem()),"restore after second activation");
        h.assertTrue(dev.autisnautics.npc.ai.WaystoneTravel.use(bot,a,b) != null, "reject remote source");
        command(h,cmd + second + " " + first);
        h.assertTrue(bot.blockPosition().closerThan(a,3), "arrival");
        h.assertTrue(!bot.record.autoWaystones, "XP spending must be opt-in");
        command(h,"npc autowaystones " + bot.record.name + " true");
        h.assertTrue(dev.autisnautics.npc.bot.BotRecord.load(bot.record.save()).autoWaystones, "persist choice");
        for (int z=0; z<24; z++) for (int y=1; y<11; y++)
            h.setBlock(11,y,z,net.minecraft.world.level.block.Blocks.BARRIER);
        var barrel = b.south(2);
        h.getLevel().setBlockAndUpdate(barrel,net.minecraft.world.level.block.Blocks.BARREL.defaultBlockState());
        var storage = (net.minecraft.world.Container) h.getLevel().getBlockEntity(barrel);
        bot.getInventory().add(new ItemStack(Items.IRON_ORE,3));
        var stay = dev.autisnautics.npc.ai.Order.stay(barrel.north());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(barrel,"minecraft:iron_ore",3,stay));
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.blockPosition().closerThan(b,5)
            && storage.countItem(Items.IRON_ORE) == 3 && bot.record.order == stay,
            "automatic delivery " + bot.brain.debugAction() + " " + bot.blockPosition()))
            .thenExecute(() -> {
                var sand = a.south(2);
                h.getLevel().setBlockAndUpdate(sand,net.minecraft.world.level.block.Blocks.SAND.defaultBlockState());
                bot.teleportTo(b.getX()+0.5,b.getY(),b.getZ()+6.5);
                h.assertTrue(!bot.canInteractWithBlock(b,0), "must approach the return stone");
                bot.brain.accept(dev.autisnautics.npc.ai.Order.gather("minecraft:sand",sand,4,1));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.blockPosition().closerThan(a,6)
                && bot.getInventory().countItem(Items.SAND) > 0 && h.getLevel().isEmptyBlock(a.south(2)),
                "automatic gathering " + bot.brain.debugAction() + " " + bot.blockPosition()))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_me_buckets",timeoutTicks=700)
    public static void networkBuckets(GameTestHelper h) throws Exception { terminalGrid(h,GridTest.BUCKETS); }

    @GameTest(template="arena",batch="npc_me_milk",timeoutTicks=1200)
    public static void networkCake(GameTestHelper h) throws Exception { terminalGrid(h,GridTest.MILK); }

    @GameTest(template="arena",batch="npc_access_terminal",timeoutTicks=1600)
    public static void patternAccessTerminal(GameTestHelper h) throws Exception {
        terminalGrid(h,GridTest.ACCESS);
    }

    private enum GridTest { ACCESS, PAIR, HUT, BUCKETS, MILK, FILL, DRAIN, MELT, LAVA, CHOCOLATE, MIX, COMPACT, SMOKE, BLAST, MILL, FURNACE, ENCODE, FLOOR, CEILING, FACE, CABLE_INTERFACE, REVOKE, TRANSFER, CRAFT, PARTITION, PACKED_CRAFT, WIRELESS_ROUTE, SUPPLY, REQUEST, WIRELESS_REQUEST }

    private static void terminalGrid(GameTestHelper h, GridTest test) throws Exception {
        boolean ingredient = test == GridTest.REVOKE || test == GridTest.REQUEST || test == GridTest.WIRELESS_REQUEST;
        boolean mix = test == GridTest.MIX;
        boolean lava = test == GridTest.LAVA;
        boolean chocolate = test == GridTest.CHOCOLATE;
        boolean melt = test == GridTest.MELT;
        boolean drain = test == GridTest.DRAIN;
        boolean fill = test == GridTest.FILL;
        String fluidId = drain || fill ? "create:honey" : lava ? "minecraft:lava" : "create:chocolate";
        boolean fluid = lava || chocolate || melt || drain || fill;
        boolean basin = fluid || mix || test == GridTest.COMPACT;
        boolean machine = basin || test == GridTest.SMOKE || test == GridTest.BLAST || test == GridTest.FURNACE || test == GridTest.MILL;
        boolean autocraft = machine || test == GridTest.ACCESS || test == GridTest.ENCODE || ingredient || test == GridTest.CRAFT || test == GridTest.PACKED_CRAFT;
        boolean packedDevice = test == GridTest.PACKED_CRAFT;
        boolean partitioned = test == GridTest.PARTITION;
        if (!net.neoforged.fml.ModList.get().isLoaded("ae2")) { h.succeed(); return; }
        // Worldgen can put this arena underwater. Seal it before placing waterloggable cables.
        int roof = test == GridTest.CEILING || machine ? 7 : 4;
        for (int x=1; x<=11; x++) for (int z=2; z<=9; z++) for (int y=0; y<=roof; y++) {
            boolean wall = x==1 || x==11 || z==2 || z==9 || y==0 || y==roof;
            h.setBlock(x,y,z,wall ? net.minecraft.world.level.block.Blocks.GLASS : net.minecraft.world.level.block.Blocks.AIR);
        }
        var drive = new net.minecraft.core.BlockPos(6,test == GridTest.CEILING || machine ? 4 : 1,5);
        var bus = drive.west();
        h.setBlock(drive, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:drive")));
        h.setBlock(drive.east(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:creative_energy_cell")));
        var antenna = drive.east().above();
        h.setBlock(antenna, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:wireless_access_point")).defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING, net.minecraft.core.Direction.UP));
        var link = net.minecraft.core.GlobalPos.of(h.getLevel().dimension(), h.absolutePos(antenna));
        var wireless = linked("wireless_terminal", link);
        var crafting = linked("wireless_crafting_terminal", link);
        var port = drive.south();
        h.setBlock(port, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:interface")));
        Object be = h.getBlockEntity(drive);
        Object inv = be.getClass().getMethod("getInternalInventory").invoke(be);
        ItemStack cell = stack("ae2:item_storage_cell_1k");
        if (partitioned) {
            Object config = Class.forName("appeng.api.storage.cells.ICellWorkbenchItem")
                    .getMethod("getConfigInventory", ItemStack.class).invoke(cell.getItem(), cell);
            Class<?> generic = Class.forName("appeng.api.stacks.GenericStack");
            Object iron = generic.getMethod("fromItemStack", ItemStack.class).invoke(null, new ItemStack(Items.IRON_ORE));
            Class.forName("appeng.util.ConfigInventory").getMethod("setStack", int.class, generic).invoke(config, 0, iron);
        }
        Class.forName("appeng.api.inventories.InternalInventory").getMethod("setItemDirect", int.class, ItemStack.class)
            .invoke(inv, 0, cell);
        if (fluid || test==GridTest.BUCKETS || test==GridTest.MILK) Class.forName("appeng.api.inventories.InternalInventory").getMethod("setItemDirect", int.class, ItemStack.class)
            .invoke(inv, 1, stack("ae2:fluid_storage_cell_1k"));
        var bot = NpcGameTests.spawn(h, 3,1,5);
        h.setBlock(bus, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:cable_bus")));
        Object cable = h.getBlockEntity(bus);
        var add = cable.getClass().getMethod("addPart", Class.forName("appeng.api.parts.IPartItem"),
            net.minecraft.core.Direction.class, net.minecraft.world.entity.player.Player.class);
        add.invoke(cable, stack("ae2:fluix_glass_cable").getItem(), null, bot);
        add.invoke(cable, stack(test == GridTest.CABLE_INTERFACE || test == GridTest.FACE ? "ae2:cable_interface" : "ae2:terminal").getItem(), net.minecraft.core.Direction.WEST, bot);
        add.invoke(cable, stack(test==GridTest.ACCESS ? "ae2:pattern_access_terminal" : "ae2:crafting_terminal").getItem(), net.minecraft.core.Direction.SOUTH, bot);
        if (test==GridTest.BUCKETS || test==GridTest.MILK) {
            var part = cable.getClass().getMethod("getPart", net.minecraft.core.Direction.class)
                .invoke(cable,net.minecraft.core.Direction.WEST);
            var bag = bot.getInventory();
            bag.clearContent();
            var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            bot.brain.accept(home);
            var at = h.absolutePos(bus);
            String where = " "+at.toShortString().replace(",","");
            String name = bot.record.name;
            if (test==GridTest.MILK) {
                var milk = net.neoforged.neoforge.fluids.FluidUtil.getFluidContained(new ItemStack(Items.MILK_BUCKET)).orElseThrow();
                String id = BuiltInRegistries.FLUID.getKey(milk.getFluid()).toString();
                bag.add(new ItemStack(Items.IRON_INGOT,9));
                bag.add(new ItemStack(Items.WHEAT,3));
                bag.add(new ItemStack(Items.EGG));
                bag.add(new ItemStack(Items.SUGAR,2));
                h.setBlock(3,1,3,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
                h.startSequence().thenExecuteAfter(65,() -> {
                    for (int n=0;n<3;n++) h.assertTrue(gridFluid(part,id,true)==1000,"seed milk");
                    command(h,"npc supply "+name+" set"+where+" minecraft:milk_bucket");
                    command(h,"npc craft "+name+" minecraft:cake 1");
                }).thenWaitUntil(() -> h.assertTrue(bag.countItem(Items.CAKE)==1 && bag.countItem(Items.BUCKET)==3
                    && bag.countItem(Items.IRON_INGOT)==0 && gridFluid(part,id,false)==0 && bot.record.order.type==home.type,"ME milk "+bot.brain.debugAction()))
                    .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
                return;
            }
            bag.add(wireless);
            bag.add(new ItemStack(Items.WATER_BUCKET));
            bag.add(new ItemStack(Items.BUCKET,2));
            h.startSequence().thenExecuteAfter(65,() -> command(h,"npc meempty "+name+" minecraft:water_bucket 1"+where))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type==home.type && gridFluid(part,"minecraft:water",false)==1000
                    && bag.countItem(Items.BUCKET)==3 && bag.countItem(Items.WATER_BUCKET)==0,"ME empty "+bot.brain.debugAction()))
                .thenExecute(() -> command(h,"npc mefill "+name+" minecraft:lava_bucket 1"))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type==home.type && gridFluid(part,"minecraft:water",false)==1000
                    && bag.countItem(Items.BUCKET)==3,"wrong fluid"))
                .thenExecute(() -> command(h,"npc mefill "+name+" minecraft:water_bucket 1"))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type==home.type && gridFluid(part,"minecraft:water",false)==0
                    && bag.countItem(Items.BUCKET)==2 && bag.countItem(Items.WATER_BUCKET)==1,"ME fill "+bot.brain.debugAction()))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (test == GridTest.FLOOR || test == GridTest.CEILING) {
            var side = test == GridTest.FLOOR ? net.minecraft.core.Direction.UP : net.minecraft.core.Direction.DOWN;
            add.invoke(cable, stack("ae2:pattern_encoding_terminal").getItem(), side, bot);
            add.invoke(cable, stack("ae2:pattern_access_terminal").getItem(), net.minecraft.core.Direction.NORTH, bot);
            var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            bot.brain.accept(home);
            var at = h.absolutePos(bus);
            var bag = bot.getInventory();
            bag.add(new ItemStack(Items.DIAMOND, 17));
            h.setBlock(3,1,3,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
            String arg = bot.record.name + " face " + at.toShortString().replace(",", "") + " ";
            var server = h.getLevel().getServer();
            var north = cable.getClass().getMethod("getPart", net.minecraft.core.Direction.class)
                .invoke(cable, net.minecraft.core.Direction.NORTH);
            h.assertTrue(north != null && north.getClass().getName().contains("PatternAccess"), "pattern access part missing");
            try {
                server.getCommands().getDispatcher().execute("npc route " + arg + "north minecraft:diamond",
                    server.createCommandSourceStack().withPermission(2));
                h.fail("accepted a pattern access part as general storage");
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException expected) {
                h.assertTrue(bot.record.routes.describe().equals("[]"), "invalid rule persisted");
            }
            h.startSequence().thenExecuteAfter(60, () -> {
                command(h,"npc route " + arg + side.getName() + " minecraft:diamond");
                command(h,"npc supply " + arg + side.getName() + " minecraft:diamond");
                h.assertTrue(bot.record.routes.describe().contains("ae2:pattern_encoding_terminal"), "encoding rule");
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND) == 0,
                "vertical deposit " + bot.brain.debugAction() + " " + bot.position()))
            .thenExecute(() -> {
                command(h,"npc route " + bot.record.name + " remove minecraft:diamond");
                bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND_BLOCK) == 1
                && bag.countItem(Items.DIAMOND) == 0, "encoding supply " + bot.brain.debugAction()))
            .thenExecute(() -> {
                var dest = h.absolutePos(new net.minecraft.core.BlockPos(3,1,5));
                bot.teleportTo(dest.getX()+0.5,dest.getY(),dest.getZ()+0.5);
                bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:diamond",9,home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND) == 8,
                "network balance " + bot.brain.debugAction()))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (test == GridTest.FACE) {
            var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            bot.brain.accept(home);
            var at = h.absolutePos(bus);
            var bag = bot.getInventory();
            var dest = h.absolutePos(bus.south(2));
            bot.teleportTo(dest.getX()+0.5, dest.getY(), dest.getZ()+0.5);
            h.setBlock(3,1,3,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
            bag.add(new ItemStack(Items.DIAMOND, 17));
            String arg = bot.record.name + " face " + at.toShortString().replace(",", "");
            h.startSequence().thenExecuteAfter(60, () -> {
                command(h,"npc route " + arg + " west #c:gems");
                command(h,"npc supply " + arg + " south minecraft:diamond");
                var saved = dev.autisnautics.npc.bot.BotRecord.load(bot.record.save());
                h.assertTrue(saved.routes.describe().contains("west ae2:cable_interface")
                    && saved.supplies.describe().contains("south ae2:crafting_terminal"), "lost selected faces");
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order.save().getString("cableFace").equals("west"),
                "face order missing " + bot.brain.debugAction()))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.load(bot.record.order.save())))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == home.type && bag.countItem(Items.DIAMOND) == 0
                && bot.getX() < at.getX(), "did not walk west for deposit " + bot.brain.debugAction()))
            .thenExecute(() -> {
                command(h,"npc route " + bot.record.name + " remove #c:gems");
                bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND_BLOCK) == 1
                && bag.countItem(Items.DIAMOND) == 0, "south terminal supply " + bot.brain.debugAction()))
            .thenExecute(() -> command(h,"npc route " + arg + " west minecraft:diamond_block"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order.save().getString("cableFace").equals("west"),
                "second deposit not started"))
            .thenExecute(() -> {
                try {
                    var west = net.minecraft.core.Direction.WEST;
                    cable.getClass().getMethod("removePartFromSide", net.minecraft.core.Direction.class).invoke(cable, west);
                    add.invoke(cable, stack("ae2:terminal").getItem(), west, bot);
                    var changed = dev.autisnautics.npc.ai.CableFace.find(h.getLevel(), at, west);
                    h.assertTrue(changed != null && changed.part().equals("ae2:terminal"), "part replacement failed");
                } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND_BLOCK) == 1,
                "deposited through a replacement terminal"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (test == GridTest.CABLE_INTERFACE) {
            var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            bot.brain.accept(home);
            var at = h.absolutePos(bus);
            var bag = bot.getInventory();
            bag.add(new ItemStack(Items.DIAMOND, 17));
            var probe = dev.autisnautics.npc.ai.Order.withdraw(at, "minecraft:diamond", 1, home);
            h.startSequence().thenExecuteAfter(60, () ->
                bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(at, "minecraft:diamond", 12, home)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND) == 5,
                    "interface insert " + bot.brain.debugAction()))
                .thenExecuteAfter(40, () -> bot.brain.accept(probe))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && probe.progress == 0
                    && bag.countItem(Items.DIAMOND) == 5, "unconfigured interface pulled network stock"))
                .thenExecute(() -> {
                    var dest = h.absolutePos(bus.south(2));
                    bot.teleportTo(dest.getX()+0.5, dest.getY(), dest.getZ()+0.5);
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at, "minecraft:diamond", 12, home));
                })
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND) == 17,
                    "terminal on same cable could not retrieve grid stock"))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (test == GridTest.PAIR) {
            var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            var pos = h.absolutePos(bus);
            NpcGameTests.packGear(h,bot,wireless.copy());
            var bag = bot.getInventory();
            bag.add(new ItemStack(Items.POTATO,12));
            bot.brain.accept(home);
            var a = h.spawn(net.minecraft.world.entity.EntityType.PIG,new net.minecraft.core.BlockPos(3,1,6));
            var b = h.spawn(net.minecraft.world.entity.EntityType.PIG,new net.minecraft.core.BlockPos(4,1,7));
            h.startSequence().thenExecuteAfter(75,() ->
                bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos,"minecraft:potato",12,home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && bag.countItem(Items.POTATO)==0,"seed potatoes"))
            .thenExecute(() -> {
                bag.add(new ItemStack(Items.CARROT));
                command(h,"npc supply "+bot.record.name+" wireless "+link.pos().toShortString().replace(",","")+" minecraft:potato");
                command(h,"npc breed "+bot.record.name+" pig");
            }).thenWaitUntil(() -> h.assertTrue(a.getAge()>0 && b.getAge()>0 && bot.record.order==home
                    && bag.countItem(Items.CARROT)==0 && bag.countItem(Items.POTATO)==0,"mixed pair "+bot.brain.debugAction()))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos,"minecraft:potato",12,home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && bag.countItem(Items.POTATO)==11
                    && Packs.contents(bot).stream().anyMatch(s -> s.is(wireless.getItem())),"wrong ME feed surplus"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (test == GridTest.HUT) {
            for (int x=1;x<=16;x++) for (int z=9;z<=21;z++) {
                h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
                for (int y=1;y<=5;y++) h.setBlock(x,y,z,net.minecraft.world.level.block.Blocks.AIR);
            }
            var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            var pos = h.absolutePos(bus);
            NpcGameTests.packGear(h,bot,wireless.copy());
            var bag = bot.getInventory();
            bag.add(new ItemStack(Items.OAK_PLANKS,64));
            bot.brain.accept(home);
            h.startSequence().thenExecuteAfter(75,() ->
                bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos,"minecraft:oak_planks",64,home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && bag.countItem(Items.OAK_PLANKS)==0,"seed planks"))
            .thenExecute(() -> {
                command(h,"npc supply "+bot.record.name+" wireless "+link.pos().toShortString().replace(",","")+" minecraft:oak_planks");
                BuildTests.suppliedHut(h,bot,new net.minecraft.core.BlockPos(8,1,15),left -> {
                    h.assertTrue(Packs.contents(bot).stream().anyMatch(s -> s.is(wireless.getItem())),"missing terminal");
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos,"minecraft:oak_planks",64,home));
                    h.succeedWhen(() -> {
                        h.assertTrue(bot.record.order==home && bag.countItem(Items.OAK_PLANKS)==left,"wrong ME surplus");
                        NpcGameTests.done(bot);
                    });
                });
            });
            return;
        }
        if (test == GridTest.SUPPLY) {
            var origin = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            var pos = h.absolutePos(bus);
            var bag = bot.getInventory();
            NpcGameTests.packGear(h, bot, wireless.copy());
            bag.add(new ItemStack(Items.DIAMOND, 14));
            bot.brain.accept(origin);
            h.setBlock(3,1,4,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
            h.startSequence().thenExecuteAfter(75, () ->
                bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos,"minecraft:diamond",14,origin)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.DIAMOND) == 0, "seed grid"))
            .thenExecute(() -> {
                command(h, "npc supply " + bot.record.name + " wireless " + link.pos().toShortString().replace(",", "") + " minecraft:diamond");
                bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,origin));
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.DIAMOND_BLOCK) == 1
                && bag.countItem(Items.DIAMOND) == 0, "wireless supply: " + bot.brain.debugAction()))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos, "minecraft:diamond", 5, origin)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.DIAMOND) == 5
                && Packs.contents(bot).stream().anyMatch(s -> s.is(wireless.getItem())), "missing surplus or terminal"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (test == GridTest.WIRELESS_ROUTE) {
            var origin = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            var pos = h.absolutePos(bus);
            var bag = bot.getInventory();
            bot.brain.accept(origin);
            NpcGameTests.packGear(h, bot, crafting.copy(), new ItemStack(Items.IRON_ORE, 11));
            var other = linked("wireless_terminal", net.minecraft.core.GlobalPos.of(h.getLevel().dimension(),
                h.absolutePos(new net.minecraft.core.BlockPos(10,1,8))));
            bag.add(other.copy());
            var barrel = new net.minecraft.core.BlockPos(3,1,3);
            h.setBlock(barrel, net.minecraft.world.level.block.Blocks.BARREL);
            net.minecraft.world.Container exact = h.getBlockEntity(barrel);
            String route = "npc route " + bot.record.name;
            h.startSequence().thenExecuteAfter(75, () -> {
                command(h, route + " wireless " + link.pos().toShortString().replace(",", "") + " #c:ores");
                command(h, route + " set " + h.absolutePos(barrel).toShortString().replace(",", "") + " minecraft:copper_ore");
                var saved = dev.autisnautics.npc.bot.BotRecord.load(bot.record.save());
                h.assertTrue(saved.routes.describe().equals(bot.record.routes.describe())
                    && saved.routes.describe().contains("wireless"), "lost route type on reload");
                bag.add(new ItemStack(Items.IRON_ORE, 5));
                bag.add(new ItemStack(Items.COPPER_ORE, 3));
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.IRON_ORE) == 0
                && Packs.contents(bot).stream().noneMatch(s -> s.is(Items.IRON_ORE))
                && exact.countItem(Items.COPPER_ORE) == 3, "wireless or exact route failed " + bot.brain.debugAction()))
            .thenExecute(() -> {
                h.assertTrue(bag.items.stream().anyMatch(s -> ItemStack.matches(s, other))
                    && Packs.contents(bot).stream().anyMatch(s -> s.is(crafting.getItem())), "wrong device");
                command(h, route + " remove #c:ores");
                bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos, "minecraft:iron_ore", 16, origin));
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.IRON_ORE) == 16,
                "wireless cargo missing on wired grid"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (partitioned) {
            var origin = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            var pos = h.absolutePos(bus);
            var bag = bot.getInventory();
            bot.brain.accept(origin);
            bag.add(stack("sophisticatedbackpacks:backpack"));
            bag.add(new ItemStack(Items.COPPER_ORE, 4));
            bag.add(new ItemStack(Items.IRON_ORE, 7));
            h.assertTrue(Packs.stow(bot, s -> s.is(Items.COPPER_ORE) || s.is(Items.IRON_ORE)) == 11, "pack ores");
            bag.add(new ItemStack(Items.COPPER_ORE, 2));
            int cargo = fillCargo(bot);
            h.startSequence().thenExecuteAfter(75, () ->
                    bot.record.routes.set(h.getLevel().dimension().location(), pos, "#c:ores"))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.IRON_ORE) == 0
                    && Packs.contents(bot).stream().noneMatch(s -> s.is(Items.IRON_ORE)), "packed iron was not deposited"))
                .thenExecute(() -> {
                    h.assertTrue(flint(bot) == cargo && bag.getFreeSlot() >= 0, "lost cargo on grid deposit");
                    bag.setItem(bag.getFreeSlot(), new ItemStack(Items.FLINT,64));
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos, "minecraft:iron_ore", 7, origin));
                })
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.IRON_ORE) == 7
                    && flint(bot) == cargo + 64 && bag.countItem(Items.COPPER_ORE) == 2 && Packs.contents(bot).stream().filter(s -> s.is(Items.COPPER_ORE))
                    .mapToInt(ItemStack::getCount).sum() == 4, "iron round trip or copper partition failed"))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        if (autocraft) {
            // The drive's front face does not carry channels.
            h.setBlock(bus.north(), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:cable_bus")));
            add.invoke(h.getBlockEntity(bus.north()), stack("ae2:fluix_glass_cable").getItem(), null, bot);
            h.setBlock(bus.north(2), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:1k_crafting_storage")));
            var providerBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:pattern_provider"));
            if (basin) h.setBlock(drive.north(),providerBlock.getStateDefinition().getPossibleStates().stream()
                .filter(s -> s.toString().contains("push_direction=east")).findFirst().orElseThrow());
            else h.setBlock(drive.north(), providerBlock);
            if (machine) {
                // Leave channels for the provider, crafting CPU and furnace return interface.
                h.setBlock(antenna, net.minecraft.world.level.block.Blocks.AIR);
                h.setBlock(port, net.minecraft.world.level.block.Blocks.AIR);
                var top = drive.north();
                var work = top.below();
                boolean mill = test == GridTest.MILL;
                net.minecraft.world.Container oven;
                var result = switch (test) {
                    case FILL -> Items.HONEY_BOTTLE;
                    case MIX -> stack("create:andesite_alloy").getItem();
                    case COMPACT -> Items.ICE;
                    case LAVA -> Items.ANDESITE;
                    case CHOCOLATE -> stack("create:bar_of_chocolate").getItem();
                    case MILL -> Items.SUGAR;
                    case SMOKE -> Items.COOKED_BEEF;
                    default -> Items.IRON_INGOT;
                };
                if (fill) {
                    oven = null;
                    // The provider points at a separate ME network. Two filtered storage buses
                    // deliver items to the depot and fluids to the spout above it.
                    var power = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:creative_energy_cell"));
                    h.setBlock(drive.east(),net.minecraft.world.level.block.Blocks.AIR);
                    h.setBlock(port,power);
                    h.setBlock(top.east(),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:interface")));
                    var line = top.east(2);
                    var depot = line.east();
                    h.setBlock(line.north(),power);
                    h.setBlock(depot,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:depot")));
                    h.setBlock(depot.above(2),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:spout")));
                    for (var p : java.util.List.of(line,line.above(),line.above(2),port.east(),port.east(2),port.east(3),depot.south())) {
                        h.setBlock(p,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:cable_bus")));
                        add.invoke(h.getBlockEntity(p),stack("ae2:fluix_glass_cable").getItem(),null,bot);
                    }
                    for (var p : java.util.List.of(line,line.above(2),depot.south())) {
                        var host = h.getBlockEntity(p);
                        boolean returning = p.equals(depot.south());
                        var face = returning ? net.minecraft.core.Direction.NORTH : net.minecraft.core.Direction.EAST;
                        add.invoke(host, stack(returning ? "ae2:import_bus" : "ae2:storage_bus").getItem(),face,bot);
                        var device = host.getClass().getMethod("getPart",net.minecraft.core.Direction.class).invoke(host,face);
                        var filters = device.getClass().getMethod("getConfig").invoke(device);
                        if (p.equals(line.above(2))) filters.getClass().getMethod("addFilter",net.minecraft.world.level.material.Fluid.class)
                            .invoke(filters,BuiltInRegistries.FLUID.get(ResourceLocation.parse(fluidId)));
                        else filters.getClass().getMethod("addFilter",net.minecraft.world.level.ItemLike.class)
                            .invoke(filters, returning ? Items.HONEY_BOTTLE : Items.GLASS_BOTTLE);
                    }
                } else if (drain) {
                    oven = null;
                    var tray = top.east();
                    h.setBlock(tray,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:item_drain")));
                    h.setBlock(tray.east(),net.minecraft.world.level.block.Blocks.GLASS);
                    for (var p : java.util.List.of(top.north(),tray.north(),top.below(),tray.below())) {
                        h.setBlock(p,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:cable_bus")));
                        add.invoke(h.getBlockEntity(p),stack("ae2:fluix_glass_cable").getItem(),null,bot);
                    }
                    for (var face : java.util.List.of(net.minecraft.core.Direction.SOUTH, net.minecraft.core.Direction.UP)) {
                        var host = h.getBlockEntity(tray.relative(face.getOpposite()));
                        add.invoke(host,stack("ae2:import_bus").getItem(),face,bot);
                        var importer = host.getClass().getMethod("getPart",net.minecraft.core.Direction.class).invoke(host,face);
                        var filters = importer.getClass().getMethod("getConfig").invoke(importer);
                        if (face == net.minecraft.core.Direction.UP)
                            filters.getClass().getMethod("addFilter",net.minecraft.world.level.material.Fluid.class)
                                .invoke(filters,BuiltInRegistries.FLUID.get(ResourceLocation.parse(fluidId)));
                        else filters.getClass().getMethod("addFilter",net.minecraft.world.level.ItemLike.class)
                            .invoke(filters,Items.GLASS_BOTTLE);
                    }
                } else if (basin) {
                    oven = null;
                    var vessel = top.east();
                    h.setBlock(vessel,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:basin")));
                    var machineBlock = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(mix || melt ? "create:mechanical_mixer" : "create:mechanical_press"));
                    var motor = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState();
                    var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
                    if (mix || melt) {
                        h.setBlock(vessel.above(2),machineBlock);
                        h.setBlock(vessel.above(2).east(),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:cogwheel")).defaultBlockState()
                            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS, net.minecraft.core.Direction.Axis.Y));
                        h.setBlock(vessel.above().east(),motor.setValue(facing,net.minecraft.core.Direction.UP));
                        var motorEntity = h.getBlockEntity(vessel.above().east());
                        var speed = motorEntity.getClass().getField("generatedSpeed").get(motorEntity);
                        speed.getClass().getMethod("setValue",int.class).invoke(speed,64);
                    } else {
                        h.setBlock(vessel.above(2),machineBlock.defaultBlockState().setValue(
                            net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING,net.minecraft.core.Direction.EAST));
                        h.setBlock(vessel.above(2).east(),motor.setValue(facing,net.minecraft.core.Direction.WEST));
                    }
                    // A vanilla hopper under a basin also removes unprocessed inputs.
                    if (melt) {
                        var burner = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:blaze_burner"));
                        h.setBlock(vessel.below(),burner.getStateDefinition().getPossibleStates().stream()
                            .filter(s -> s.toString().contains("=kindled")).findFirst().orElseThrow());
                        var heater = h.getBlockEntity(vessel.below());
                        heater.getClass().getField("isCreative").setBoolean(heater,true);
                    }
                    var collector = melt ? vessel.north() : vessel.below();
                    for (var p : java.util.List.of(melt ? top.north() : work,collector)) {
                        h.setBlock(p,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:cable_bus")));
                        add.invoke(h.getBlockEntity(p),stack("ae2:fluix_glass_cable").getItem(),null,bot);
                    }
                    var returnCable = h.getBlockEntity(collector);
                    var up = melt ? net.minecraft.core.Direction.SOUTH : net.minecraft.core.Direction.UP;
                    add.invoke(returnCable,stack("ae2:import_bus").getItem(),up,bot);
                    var importer = returnCable.getClass().getMethod("getPart",net.minecraft.core.Direction.class).invoke(returnCable,up);
                    var filters = importer.getClass().getMethod("getConfig").invoke(importer);
                    if (melt) filters.getClass().getMethod("addFilter",net.minecraft.world.level.material.Fluid.class)
                        .invoke(filters,BuiltInRegistries.FLUID.get(ResourceLocation.parse("create:chocolate")));
                    else filters.getClass().getMethod("addFilter",net.minecraft.world.level.ItemLike.class)
                        .invoke(filters,result);
                } else if (mill) {
                    oven = null;
                    h.setBlock(work,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:millstone")));
                    h.setBlock(work.east(),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:cogwheel")).defaultBlockState()
                        .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS, net.minecraft.core.Direction.Axis.Y));
                    h.setBlock(work.east().below(),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:creative_motor")).defaultBlockState()
                        .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING,net.minecraft.core.Direction.UP));
                } else {
                    h.setBlock(work,switch (test) {
                        case BLAST -> net.minecraft.world.level.block.Blocks.BLAST_FURNACE;
                        case SMOKE -> net.minecraft.world.level.block.Blocks.SMOKER;
                        default -> net.minecraft.world.level.block.Blocks.FURNACE;
                    });
                    oven = h.getBlockEntity(work);
                    oven.setItem(1, new ItemStack(Items.COAL, 2));
                }
                if (!basin) {
                    h.setBlock(work.below(),net.minecraft.world.level.block.Blocks.HOPPER.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.HopperBlock.FACING,net.minecraft.core.Direction.SOUTH));
                    h.setBlock(drive.below(2),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:interface")));
                    h.setBlock(drive.below(),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:cable_bus")));
                    add.invoke(h.getBlockEntity(drive.below()), stack("ae2:fluix_glass_cable").getItem(), null, bot);
                }
                var down = net.minecraft.core.Direction.DOWN;
                add.invoke(cable, stack("ae2:pattern_encoding_terminal").getItem(), down, bot);
                var part = cable.getClass().getMethod("getPart", net.minecraft.core.Direction.class).invoke(cable, down);
                var terminal = part.getClass().getMethod("getLogic").invoke(part);
                var mode = Class.forName("appeng.parts.encoding.EncodingMode");
                terminal.getClass().getMethod("setMode",mode).invoke(terminal,mode.getField("PROCESSING").get(null));
                var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
                bot.brain.accept(home);
                var bag = bot.getInventory();
                var blank = stack("ae2:blank_pattern").getItem();
                var encoded = stack("ae2:processing_pattern").getItem();
                bag.add(new ItemStack(blank,2));
                var material = switch (test) {
                    case FILL -> Items.GLASS_BOTTLE;
                    case DRAIN -> Items.HONEY_BOTTLE;
                    case MELT -> stack("create:bar_of_chocolate").getItem();
                    case LAVA -> Items.FLINT;
                    case CHOCOLATE -> Items.STICK;
                    case MIX -> Items.ANDESITE;
                    case COMPACT -> Items.SNOW_BLOCK;
                    case MILL -> Items.SUGAR_CANE;
                    case SMOKE -> Items.BEEF;
                    default -> Items.RAW_IRON;
                };

                String recipe = switch (test) {
                    case FILL -> "create:filling/honey_bottle";
                    case DRAIN -> "create:emptying/honey_bottle";
                    case MELT -> "create:mixing/chocolate_melting";
                    case LAVA -> "create:compacting/andesite_from_flint";
                    case CHOCOLATE -> "create:compacting/chocolate";
                    case MIX -> "create:mixing/andesite_alloy";
                    case COMPACT -> "create:compacting/ice";
                    case MILL -> "create:milling/sugar_cane";
                    case SMOKE -> "minecraft:cooked_beef_from_smoking";
                    case BLAST -> "minecraft:iron_ingot_from_blasting_raw_iron";
                    default -> "minecraft:iron_ingot_from_smelting_raw_iron";
                };
                int amount = mill ? 4 : 2;
                int count = test == GridTest.COMPACT ? 18 : lava ? 4 : chocolate ? 0 : 2;
                bag.add(new ItemStack(material,count+1));
                var second = lava ? Items.GRAVEL : Items.IRON_NUGGET;
                if (mix || lava) bag.add(new ItemStack(second,3));
                var pos = h.absolutePos(bus);
                String args = bot.record.name + " " + recipe + " ";
                var seq = h.startSequence();
                if (fluid && !melt && !drain) seq.thenExecuteAfter(60, () -> h.assertTrue(gridFluid(part,fluidId,true) == 1000L,"fluid cell not stocked"));
                if (basin) {
                    seq.thenExecuteAfter(60, () -> command(h,"npc encode " + bot.record.name
                        + " minecraft:diamond_block " + pos.toShortString().replace(",", "") + " down"))
                        .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == home.type && bag.countItem(blank) == 2
                            && bag.countItem(encoded) == 0,"encoded a crafting recipe in processing mode"));
                }
                seq.thenExecuteAfter(75, () ->
                    command(h,"npc encode " + args + pos.toShortString().replace(",", "") + " down"))
                .thenWaitUntil(() -> h.assertTrue(bag.countItem(encoded) == 1 && bag.countItem(blank) == 1
                    && bag.countItem(material) == count+1, "processing pattern " + bot.brain.debugAction()))
                .thenExecute(() -> command(h,"npc installpattern " + args + h.absolutePos(top).toShortString().replace(",", "")))
                .thenWaitUntil(() -> h.assertTrue(bag.countItem(encoded) == 0 && bot.record.order.type == home.type,
                    "provider installation " + bot.brain.debugAction()));
                if (!chocolate) seq.thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos,BuiltInRegistries.ITEM.getKey(material).toString(),count,home)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(material) == 1, "machine input deposit"));
                if (mix || lava) seq.thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos,BuiltInRegistries.ITEM.getKey(second).toString(),2,home)))
                    .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(second) == 1, "second material"));
                if (drain || melt) {
                    seq.thenExecute(() -> {
                        command(h, "npc mefluid " + bot.record.name + " " + fluidId + " 500 " + pos.toShortString().replace(",",""));
                        bot.brain.accept(dev.autisnautics.npc.ai.Order.load(bot.record.order.save()));
                    }).thenWaitUntil(() -> h.assertTrue(bot.record.order.type == home.type && gridFluid(part,fluidId,false) == 500L
                        && bag.countItem(material) == 1,"fluid output " + gridFluid(part,fluidId,false) + " " + bot.brain.debugAction()));
                    if (drain) seq.thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(
                        pos,"minecraft:glass_bottle",3,home)))
                        .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.GLASS_BOTTLE) == 2,
                            "missing empty bottles " + bag.countItem(Items.GLASS_BOTTLE)));
                    seq.thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
                    return;
                }
                seq.thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.meCraft(pos,BuiltInRegistries.ITEM.getKey(result).toString(),amount,home,false)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(result) == amount
                    && bag.countItem(material) == 1 && (oven == null || oven.getItem(1).getCount() == 1)
                    && (!(mix || lava) || bag.countItem(second) == 1)
                    && (!fluid || gridFluid(part,fluidId,false) == (lava ? 800L : 500L)),
                    "processing " + bot.brain.debugAction() + " result " + bag.countItem(result)))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
                return;
            }
            h.setBlock(drive.north(2), BuiltInRegistries.BLOCK.get(ResourceLocation.parse("ae2:molecular_assembler")));
            var provider = h.getBlockEntity(drive.north());
            var logic = provider.getClass().getMethod("getLogic").invoke(provider);
            var patterns = logic.getClass().getMethod("getPatternInv").invoke(logic);
            if (test == GridTest.ENCODE || test == GridTest.ACCESS) {
                add.invoke(cable, stack("ae2:pattern_encoding_terminal").getItem(), net.minecraft.core.Direction.UP, bot);
                var pos = h.absolutePos(bus);
                var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
                bot.brain.accept(home);
                var bag = bot.getInventory();
                var blank = stack("ae2:blank_pattern").getItem();
                var encoded = stack("ae2:crafting_pattern").getItem();
                bag.add(new ItemStack(blank, 2));
                bag.add(new ItemStack(Items.DIAMOND, 9));
                var providerPos = h.absolutePos(drive.north());
                String via=test==GridTest.ACCESS ? " via "+pos.toShortString().replace(",","")+" south" : "";
                String install="npc installpattern "+bot.record.name+" minecraft:diamond_block "
                        +providerPos.toShortString().replace(",","")+via;
                var part = cable.getClass().getMethod("getPart", net.minecraft.core.Direction.class)
                    .invoke(cable, net.minecraft.core.Direction.UP);
                var terminal = part.getClass().getMethod("getLogic").invoke(part);
                var grid = terminal.getClass().getMethod("getEncodedInputInv").invoke(terminal);
                var generic = Class.forName("appeng.api.stacks.GenericStack");
                var existing = generic.getMethod("fromItemStack", ItemStack.class).invoke(null, new ItemStack(Items.EMERALD));
                var set = grid.getClass().getMethod("setStack", int.class, generic);
                var get = grid.getClass().getMethod("getStack", int.class);
                set.invoke(grid, 0, existing);
                String encode = "npc encode " + bot.record.name + " minecraft:diamond_block " + pos.toShortString().replace(",", "") + " up";
                h.startSequence().thenExecuteAfter(65, () -> command(h, encode))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == home.type && bag.countItem(blank) == 2
                    && bag.countItem(encoded) == 0, "occupied terminal used a blank"))
                .thenExecute(() -> {
                    try {
                        h.assertTrue(existing.equals(get.invoke(grid,0)), "existing layout changed");
                        set.invoke(grid, 0, null);
                    } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
                    command(h, encode);
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.load(bot.record.order.save()));
                }).thenWaitUntil(() -> h.assertTrue(bag.countItem(encoded) == 1 && bag.countItem(blank) == 1
                    && bag.countItem(Items.DIAMOND) == 9, "encoding " + bot.brain.debugAction() + " " + bag.items))
                .thenExecute(() -> {
                    command(h,install);
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.load(bot.record.order.save()));
                }).thenWaitUntil(() -> h.assertTrue(bag.countItem(encoded) == 0 && bot.record.order.type == home.type,
                    "pattern installation " + bot.brain.debugAction()))
                .thenExecute(() -> {
                    var dest = h.absolutePos(bus.west(2));
                    bot.teleportTo(dest.getX()+0.5,dest.getY(),dest.getZ()+0.5);
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos,"minecraft:diamond",9,home));
                }).thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND) == 0, "deposit"))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.meCraft(pos,"minecraft:diamond_block",1,home,false)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bag.countItem(Items.DIAMOND_BLOCK) == 1
                    && bag.countItem(blank) == 1, "encoded pattern didn't craft"))
                .thenExecute(() -> command(h, encode))
                .thenWaitUntil(() -> h.assertTrue(bag.countItem(encoded) == 1 && bag.countItem(blank) == 0, "second pattern"))
                .thenExecute(() -> command(h,install))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == home.type && bag.countItem(encoded) == 1
                    && bag.countItem(Items.DIAMOND_BLOCK) == 1, "provider consumed a duplicate"))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
                return;
            }
            var recipe = h.getLevel().getRecipeManager().byKey(ResourceLocation.parse(
                    ingredient ? "minecraft:paper" : "minecraft:diamond_block")).orElseThrow();
            ItemStack[] inputs = new ItemStack[9];
            java.util.Arrays.setAll(inputs, i -> ingredient ? i < 3 ? new ItemStack(Items.SUGAR_CANE) : ItemStack.EMPTY
                : new ItemStack(Items.DIAMOND));
            var pattern = Class.forName("appeng.api.crafting.PatternDetailsHelper").getMethod("encodeCraftingPattern",
                net.minecraft.world.item.crafting.RecipeHolder.class, ItemStack[].class, ItemStack.class, boolean.class, boolean.class)
                .invoke(null, recipe, inputs, ingredient ? new ItemStack(Items.PAPER, 3) : new ItemStack(Items.DIAMOND_BLOCK), false, false);
            Class.forName("appeng.api.inventories.InternalInventory").getMethod("setItemDirect", int.class, ItemStack.class)
                .invoke(patterns, 0, pattern);
            logic.getClass().getMethod("updatePatterns").invoke(logic);
            var origin = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
            var pos = h.absolutePos(bus);
            if (ingredient) {
                boolean remote = test == GridTest.WIRELESS_REQUEST;
                var bag = bot.getInventory();
                if (remote) NpcGameTests.packGear(h, bot, crafting.copy());
                bag.add(new ItemStack(Items.SUGAR_CANE, 6));
                bag.add(new ItemStack(Items.PAPER));
                bag.add(new ItemStack(Items.LEATHER));
                bot.brain.accept(origin);
                var destination = remote ? link.pos() : pos;
                String rule = "npc supply " + bot.record.name + (remote ? " wireless " : " set ")
                    + destination.toShortString().replace(",", "") + " minecraft:paper autocraft";
                var sequence = h.startSequence().thenExecuteAfter(75, () ->
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos, "minecraft:sugar_cane", 6, origin)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.SUGAR_CANE) == 0, "seed cane"))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos, "minecraft:paper", 1, origin)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.PAPER) == 0, "seed paper"))
                .thenExecute(() -> {
                    command(h, rule);
                    var restored = dev.autisnautics.npc.bot.BotRecord.load(bot.record.save());
                    h.assertTrue(restored.supplies.describe().contains("autocraft"), "autocrafting opt-in lost");
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:book",1,bot.blockPosition(),5,origin));
                });
                if (test == GridTest.REVOKE) {
                    sequence.thenWaitUntil(() -> h.assertTrue(bag.countItem(Items.PAPER) == 1, "missing stored paper"))
                        .thenExecute(() -> command(h, "npc supply " + bot.record.name + " remove minecraft:paper"))
                        .thenWaitUntil(() -> h.assertTrue(bot.record.order.type != dev.autisnautics.npc.ai.Order.Type.WITHDRAW, "request still active"))
                        .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos, "minecraft:sugar_cane", 6, origin)))
                        .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.SUGAR_CANE) == 6
                            && bag.countItem(Items.PAPER) == 1 && bag.countItem(Items.LEATHER) == 1, "consumed stock after revocation"))
                        .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
                    return;
                }
                sequence.thenWaitUntil(() -> h.assertTrue(bot.record.order.save().getBoolean("meSubmitted"), "no AE2 request " + bot.brain.debugAction()))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.load(bot.record.order.save())))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == origin.type && bag.countItem(Items.BOOK) == 1
                    && bag.countItem(Items.PAPER) == 0 && bag.countItem(Items.LEATHER) == 0,
                    "book not finished " + bot.brain.debugAction() + " paper=" + bag.countItem(Items.PAPER)))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos, "minecraft:sugar_cane", 6, origin)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.SUGAR_CANE) == 3, "duplicate job or missed request"))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(pos, "minecraft:paper", 3, origin)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bag.countItem(Items.PAPER) == 1, "missing surplus paper"))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
                return;
            }
            bot.getInventory().add(new ItemStack(Items.DIAMOND, 18));
            bot.getInventory().add(new ItemStack(Items.DIAMOND_BLOCK));
            bot.brain.accept(origin);
            h.startSequence().thenExecuteAfter(75, () -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos, "minecraft:diamond", 18, origin)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bot.getInventory().countItem(Items.DIAMOND) == 0, "diamond deposit"))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(pos, "minecraft:diamond_block", 1, origin)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bot.getInventory().countItem(Items.DIAMOND_BLOCK) == 0, "block deposit"))
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.load(
                    dev.autisnautics.npc.ai.Order.meCraft(pos, "minecraft:diamond_block", 2, origin, false).save())))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == origin.type && origin.pos.equals(bot.record.order.pos)
                    && bot.getInventory().countItem(Items.DIAMOND_BLOCK) == 2,
                    "wired shortfall, have " + bot.getInventory().countItem(Items.DIAMOND_BLOCK)))
                .thenExecute(() -> {
                    if (packedDevice) {
                        bot.getInventory().add(stack("sophisticatedbackpacks:backpack"));
                        bot.getInventory().add(crafting.copy());
                        h.assertTrue(Packs.stow(bot, s -> s.is(crafting.getItem())) == 1, "pack linked terminal");
                    }
                    else bot.getInventory().add(wireless);
                    command(h, "npc mecraft " + bot.record.name + " minecraft:diamond_block 1");
                })
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == origin.type && bot.getInventory().countItem(Items.DIAMOND_BLOCK) == 3
                    && (!packedDevice || Packs.contents(bot).stream().filter(s -> s.is(crafting.getItem())).count() == 1),
                    "wireless craft or return to pack"))
                // No diamonds remain. Reject an unfulfillable job and an unknown pattern without hanging.
                .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.meCraft(pos, "minecraft:diamond_block", 1, origin, true)))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == origin && bot.getInventory().countItem(Items.DIAMOND_BLOCK) == 3, "missing ingredients"))
                .thenExecute(() -> command(h, "npc mecraft " + bot.record.name + " minecraft:emerald 1 "
                    + pos.getX() + " " + pos.getY() + " " + pos.getZ()))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order.type == origin.type && bot.getInventory().countItem(Items.EMERALD) == 0, "missing pattern"))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 17));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var at = h.absolutePos(bus);
        bot.brain.accept(home);
        h.startSequence().thenExecuteAfter(50, () -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(at, "minecraft:diamond", 12, home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 5, "ME terminal deposit"))
            .thenExecute(() -> {
                var dest = h.absolutePos(bus.south(2));
                bot.teleportTo(dest.getX()+0.5, dest.getY(), dest.getZ()+0.5);
                bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at, "minecraft:diamond", 5, home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 10, "crafting terminal withdrawal"))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.deposit(h.absolutePos(port), "minecraft:diamond", 3, home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 7, "interface deposit"))
            .thenExecuteAfter(20, () -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at, "minecraft:diamond", 10, home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 17, "interface did not feed grid"))
            .thenExecute(() -> {
                bot.getInventory().add(wireless);
                bot.brain.accept(dev.autisnautics.npc.ai.Order.handheld(true, at, "minecraft:diamond", 6, home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 11, "wireless terminal insert"))
            .thenExecute(() -> {
                bot.setItemInHand(InteractionHand.MAIN_HAND, crafting);
                bot.brain.accept(dev.autisnautics.npc.ai.Order.handheld(false, at, "minecraft:diamond", 6, home));
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 17, "wireless crafting terminal extract"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_recover_totem")
    public static void recoverOwnTotem(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("quark")) { h.succeed(); return; }
        var module = Class.forName("org.violetmoon.quark.addons.oddities.module.TotemOfHoldingModule");
        var type = (net.minecraft.world.entity.EntityType<?>)module.getField("totemType").get(null);
        if (type == null) { h.succeed(); return; } // Optional Oddities module
        for (int x=3;x<=6;x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var owner = NpcGameTests.spawn(h,4,1,4);
        var other = NpcGameTests.spawn(h,6,1,4);
        for (int i = 0; i < 9; i++) owner.getInventory().setItem(i, new ItemStack(Items.STICK, i + 1));
        var totem = type.create(h.getLevel());
        totem.getClass().getMethod("setOwner", net.minecraft.world.entity.player.Player.class).invoke(totem, owner);
        totem.getClass().getMethod("addItem", ItemStack.class).invoke(totem, new ItemStack(Items.DIAMOND, 7));
        totem.setPos(owner.position().add(1,0,0));
        h.getLevel().addFreshEntity(totem);
        h.assertTrue(Recovery.owned(totem, owner.getUUID()), "missing owner");
        Recovery.collect(other);
        h.assertTrue(NpcGameTests.storedDiamonds(h, owner.getUUID(), totem.getBoundingBox().inflate(2)) == 7,
            "another player opened the totem");
        String result = Recovery.collect(owner);
        Recovery.collect(owner);
        for (int i = 0; i < 9; i++)
            h.assertTrue(owner.getInventory().getItem(i).is(Items.STICK)
                && owner.getInventory().getItem(i).getCount() == i + 1, "hotbar changed");
        int loose = h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
            totem.getBoundingBox().inflate(2), e -> e.getItem().is(Items.DIAMOND))
            .stream().mapToInt(e -> e.getItem().getCount()).sum();
        h.assertTrue(owner.getInventory().countItem(Items.DIAMOND) + loose == 7, result);
        NpcGameTests.done(other);
        NpcGameTests.done(owner);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_recover")
    public static void recoverCorpse(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("corpse")) { h.succeed(); return; }
        for (int x=3;x<=6;x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var owner = NpcGameTests.spawn(h,4,1,4);
        var other = NpcGameTests.spawn(h,5,1,4);
        var death = Class.forName("de.maxhenkel.corpse.corelib.death.Death");
        var player = net.minecraft.world.entity.player.Player.class;
        owner.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
        var data = death.getMethod("fromPlayer", player).invoke(null, owner);
        owner.getInventory().setItem(0, ItemStack.EMPTY);
        var corpse = (net.minecraft.world.entity.Entity)Class.forName("de.maxhenkel.corpse.entities.CorpseEntity")
            .getMethod("createFromDeath", player, death).invoke(null, owner, data);
        corpse.setPos(owner.position().add(1,0,0));
        h.getLevel().addFreshEntity(corpse);
        Recovery.collect(other);
        h.assertTrue(other.getInventory().countItem(Items.DIAMOND) == 0, "took another bot's items");
        String result = Recovery.collect(owner);
        h.assertTrue(owner.getInventory().countItem(Items.DIAMOND) == 7 && owner.containerMenu == owner.inventoryMenu, result);
        Recovery.collect(owner);
        h.assertTrue(owner.getInventory().countItem(Items.DIAMOND) == 7, "duplicate recovery");
        NpcGameTests.done(other);
        NpcGameTests.done(owner);
        h.succeed();
    }

    @GameTest(template = "arena", batch = "npc_filtered_drawer", timeoutTicks = 200)
    public static void routeMixedOresToDrawer(GameTestHelper h) {
        drawerOres(h, false);
    }

    @GameTest(template = "arena", batch = "npc_filtered_drawer_full", timeoutTicks = 300)
    public static void fullPackDrawerRoute(GameTestHelper h) {
        drawerOres(h, true);
    }

    @GameTest(template = "arena", batch = "npc_drawer_network", timeoutTicks = 900)
    public static void drawerNetwork(GameTestHelper h) throws Exception { drawerNetwork(h,false); }

    @GameTest(template = "arena", batch = "npc_framed_drawer_network", timeoutTicks = 900)
    public static void framedDrawerNetwork(GameTestHelper h) throws Exception { drawerNetwork(h,true); }

    private static void drawerNetwork(GameTestHelper h, boolean framed) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("functionalstorage") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=1;x<=14;x++) for (int z=1;z<=9;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var center = new net.minecraft.core.BlockPos(5,1,4);
        var extension = center.south(3);
        String prefix = framed ? "functionalstorage:framed_" : "functionalstorage:";
        h.setBlock(center,BuiltInRegistries.BLOCK.get(ResourceLocation.parse(prefix+"storage_controller")));
        h.setBlock(extension,BuiltInRegistries.BLOCK.get(ResourceLocation.parse(prefix+"controller_extension")));
        h.setBlock(3,1,5,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
        var drawers = new net.minecraft.core.BlockPos[4];
        var ports = new net.neoforged.neoforge.items.IItemHandler[3];
        var materials = java.util.List.of(Items.IRON_ORE,Items.COPPER_ORE,Items.DIAMOND);
        for (int i=0;i<3;i++) {
            var pos = center.east(6).south(i);
            h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("functionalstorage:oak_1")));
            drawers[i] = h.absolutePos(pos);
            ports[i] = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                drawers[i], net.minecraft.core.Direction.WEST);
            h.assertTrue(ports[i] != null && ports[i].insertItem(0,new ItemStack(materials.get(i),i==2?12:1),false).isEmpty(),"seed drawer "+i);
        }
        drawers[3] = h.absolutePos(extension);
        var controller = h.getLevel().getBlockEntity(h.absolutePos(center));
        var action = Class.forName("com.buuz135.functionalstorage.item.LinkingToolItem$ActionMode");
        h.assertTrue((boolean)controller.getClass().getMethod("addConnectedDrawers",action,drawers.getClass())
            .invoke(controller,action.getField("ADD").get(null),drawers),"link drawer network");
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.IRON_ORE,6));
        inv.add(new ItemStack(Items.COPPER_ORE,7));
        inv.add(new ItemStack(Items.OAK_SAPLING,3));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.IRON_ORE) || s.is(Items.COPPER_ORE))==13,"pack ores");
        String set = bot.record.name+" set ";
        command(h,"npc route "+set+h.absolutePos(center).toShortString().replace(",","")+" #c:ores");
        command(h,"npc supply "+set+drawers[3].toShortString().replace(",","")+" #c:gems/diamond");
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home
            && ports[0].getStackInSlot(0).getCount()==7 && ports[1].getStackInSlot(0).getCount()==8
            && inv.countItem(Items.OAK_SAPLING)==3 && Packs.contents(bot).stream().noneMatch(s -> s.is(Items.IRON_ORE)||s.is(Items.COPPER_ORE)),
            "network deposit "+ports[0].getStackInSlot(0)+" "+ports[1].getStackInSlot(0)+" "+bot.brain.debugAction()))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && inv.countItem(Items.DIAMOND_BLOCK)==1
                && ports[2].getStackInSlot(0).getCount()==3 && inv.countItem(Items.DIAMOND)==0,
                "network supply "+ports[2].getStackInSlot(0)+" "+bot.brain.debugAction()))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    private static void drawerOres(GameTestHelper h, boolean full) {
        var drawer = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("functionalstorage:oak_1"));
        var pack = stack("sophisticatedbackpacks:backpack");
        if (!net.neoforged.fml.ModList.get().isLoaded("functionalstorage")
                || !net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos, drawer);
        var port = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                h.absolutePos(pos), net.minecraft.core.Direction.WEST);
        h.assertTrue(port != null && port.insertItem(0, new ItemStack(Items.IRON_ORE), false).isEmpty(), "seed iron");
        var bot = NpcGameTests.spawn(h, 4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        var inv = bot.getInventory();
        inv.add(pack);
        inv.add(new ItemStack(Items.COPPER_ORE, 4));
        inv.add(new ItemStack(Items.IRON_ORE, 7));
        h.assertTrue(Packs.stow(bot, s -> s.is(Items.COPPER_ORE) || s.is(Items.IRON_ORE)) == 11, "pack ores");
        inv.add(new ItemStack(Items.COPPER_ORE, 2));
        if (!full) inv.add(new ItemStack(Items.IRON_ORE, 3));
        int cargo = full ? fillCargo(bot) : flint(bot);
        bot.record.routes.set(h.getLevel().dimension().location(), h.absolutePos(pos), "#c:ores");
        h.succeedWhen(() -> {
            h.assertTrue(port.getStackInSlot(0).is(Items.IRON_ORE) && port.getStackInSlot(0).getCount() == (full ? 8 : 11) && flint(bot) == cargo,
                    "accepted ore stranded behind copper");
            h.assertTrue(inv.countItem(Items.COPPER_ORE) == 2 && inv.countItem(Items.IRON_ORE) == 0
                    && Packs.contents(bot).stream().filter(s -> s.is(Items.COPPER_ORE)).mapToInt(ItemStack::getCount).sum() == 4
                    && Packs.contents(bot).stream().noneMatch(s -> s.is(Items.IRON_ORE)), "wrong inventory after sorting");
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_drawer")
    public static void drawers(GameTestHelper h) { container(h, "functionalstorage:oak_1"); }

    @GameTest(template = "arena", batch = "npc_storage_network", timeoutTicks = 800)
    public static void sophisticatedNetworkPorts(GameTestHelper h) {
        storageNetwork(h, false);
    }

    @GameTest(template = "arena", batch = "npc_storage_craft", timeoutTicks = 1000)
    public static void sophisticatedNetworkSupply(GameTestHelper h) {
        storageNetwork(h, true);
    }

    private static void storageNetwork(GameTestHelper h, boolean craft) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("sophisticatedstorage") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        for (int x=1;x<=10;x++) for (int z=1;z<=9;z++) for (int y=0;y<=4;y++)
            h.setBlock(x,y,z,x==1 || x==10 || z==1 || z==9 || y==0 || y==4
                ? net.minecraft.world.level.block.Blocks.GLASS : net.minecraft.world.level.block.Blocks.AIR);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var center = new net.minecraft.core.BlockPos(6,1,5);
        var pieces = java.util.List.of(center.east(),center.north(),center.west(),center.south(),center);
        var names = java.util.List.of("barrel","storage_io","storage_input","storage_output","controller");
        for (int i=0; i<pieces.size(); i++) {
            var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("sophisticatedstorage:" + names.get(i)));
            var p = pieces.get(i);
            h.setBlock(p, block);
            var absolute = h.absolutePos(p);
            block.setPlacedBy(h.getLevel(), absolute, h.getLevel().getBlockState(absolute), bot, block.asItem().getDefaultInstance());
        }
        var controller = h.absolutePos(center);
        var io = h.absolutePos(center.north());
        var input = h.absolutePos(center.west());
        var output = h.absolutePos(center.south());
        var inv = bot.getInventory();
        var barrel = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
            h.absolutePos(center.east()), net.minecraft.core.Direction.UP);
        h.assertTrue(barrel != null, "barrel automation unavailable");
        java.util.function.IntSupplier diamonds = () -> {
            int total = 0;
            for (int i=0; i<barrel.getSlots(); i++) if (barrel.getStackInSlot(i).is(Items.DIAMOND))
                total += barrel.getStackInSlot(i).getCount();
            return total;
        };
        inv.add(new ItemStack(Items.DIAMOND,17));
        if (craft) {
            h.setBlock(3,1,4,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
            inv.add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot, s -> s.is(Items.DIAMOND)) == 17, "pack diamonds");
            h.startSequence().thenExecuteAfter(20, () ->
                command(h, "npc route "+bot.record.name+" set "+input.toShortString().replace(",", "")+" #c:gems"))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && diamonds.getAsInt() == 17,
                    "input route " + bot.brain.debugAction() + " stored=" + diamonds.getAsInt()))
                .thenExecute(() -> {
                    command(h,"npc route "+bot.record.name+" remove #c:gems");
                    command(h,"npc supply "+bot.record.name+" set "+output.toShortString().replace(",", "")+" minecraft:diamond");
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:diamond_block",1,bot.blockPosition(),6,home));
                }).thenWaitUntil(() -> h.assertTrue(bot.record.order == home && inv.countItem(Items.DIAMOND_BLOCK) == 1
                    && diamonds.getAsInt() == 8 && inv.countItem(Items.DIAMOND) == 0, "output supply " + bot.brain.debugAction()))
                .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
            return;
        }
        var seq = h.startSequence().thenExecuteAfter(20, () -> bot.brain.accept(
            dev.autisnautics.npc.ai.Order.deposit(controller,"minecraft:diamond",12,home)));
        seq.thenWaitUntil(() -> h.assertTrue(bot.record.order == home && diamonds.getAsInt() == 12
            && inv.countItem(Items.DIAMOND) == 5, "controller insert " + bot.brain.debugAction()));
        var orders = java.util.List.of(
            dev.autisnautics.npc.ai.Order.withdraw(input,"minecraft:diamond",1,home),
            dev.autisnautics.npc.ai.Order.deposit(output,"minecraft:diamond",1,home),
            dev.autisnautics.npc.ai.Order.withdraw(io,"minecraft:diamond",5,home),
            dev.autisnautics.npc.ai.Order.deposit(io,"minecraft:diamond",3,home),
            dev.autisnautics.npc.ai.Order.withdraw(controller,"minecraft:diamond",4,home));
        int[] amounts = {12,12,7,10,6};
        for (int i=0; i<orders.size(); i++) {
            var order = orders.get(i);
            int expected = amounts[i];
            seq.thenExecute(() -> bot.brain.accept(order))
                .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && diamonds.getAsInt() == expected
                    && inv.countItem(Items.DIAMOND) == 17 - expected, "port " + order.type + " expected " + expected
                    + " got " + diamonds.getAsInt()));
        }
        seq.thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_sophisticated")
    public static void upgradedBarrel(GameTestHelper h) { container(h, "sophisticatedstorage:barrel"); }

    @GameTest(template = "arena", batch = "npc_store_depot")
    public static void depot(GameTestHelper h) { container(h, "create:depot"); }

    @GameTest(template = "arena", batch = "npc_ie_toolbox", timeoutTicks = 500)
    public static void mineFromEngineeringToolbox(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("immersiveengineering")) { h.succeed(); return; }
        for (int x=2; x<=9; x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(6,1,4,net.minecraft.world.level.block.Blocks.IRON_ORE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var iron = NpcGameTests.ironDrop(h,h.absolutePos(new net.minecraft.core.BlockPos(6,1,4)),bot);
        var inv = bot.getInventory();
        inv.clearContent();
        var box = stack("immersiveengineering:toolbox");
        var wire = stack("immersiveengineering:wirecoil_copper");
        inv.setItem(0,box);
        inv.add(new ItemStack(Items.DIAMOND,3));
        inv.add(new ItemStack(Items.IRON_PICKAXE));
        inv.add(wire.copyWithCount(5));
        inv.add(new ItemStack(Items.BREAD,2));
        h.assertTrue(Packs.stow(bot,s -> true)==11,"pack toolbox");
        var slots = box.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.ITEM);
        h.assertTrue(slots.getStackInSlot(0).is(Items.BREAD) && slots.getStackInSlot(3).is(Items.IRON_PICKAXE)
            && slots.getStackInSlot(10).is(wire.getItem()) && slots.getStackInSlot(16).is(Items.DIAMOND),
            "toolbox categories "+slots.getStackInSlot(0)+" "+slots.getStackInSlot(3)+" "+slots.getStackInSlot(10)+" "+slots.getStackInSlot(16));
        h.assertTrue(Packs.fetch(bot,s -> s.is(wire.getItem()),2)==2,"partial wire retrieval");
        bot.brain.accept(dev.autisnautics.npc.ai.Order.gather("minecraft:iron_ore",bot.blockPosition(),6,1));
        h.succeedWhen(() -> {
            h.assertTrue(inv.countItem(iron)==1 && inv.countItem(Items.IRON_PICKAXE)==1
                && inv.countItem(wire.getItem())==2 && slots.getStackInSlot(10).getCount()==3
                && slots.getStackInSlot(3).isEmpty() && slots.getStackInSlot(16).getCount()==3
                && slots.getStackInSlot(0).getCount()==2,"toolbox mining "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_ie_route", timeoutTicks = 500)
    public static void routeFromEngineeringToolbox(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("immersiveengineering") || !mods.isLoaded("functionalstorage")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("functionalstorage:oak_1")));
        var port = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
            h.absolutePos(pos),net.minecraft.core.Direction.WEST);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("immersiveengineering:toolbox"));
        for (int i=0;i<4;i++) inv.add(new ItemStack(Items.BREAD,64));
        inv.add(new ItemStack(Items.IRON_ORE,19));
        inv.add(new ItemStack(Items.SHULKER_BOX));
        h.assertTrue(Packs.stow(bot,s -> true)==211 && inv.countItem(Items.BREAD)==64
            && inv.countItem(Items.SHULKER_BOX)==1 && inv.countItem(Items.IRON_ORE)==0,"overfilled or nested toolbox");
        command(h,"npc route "+bot.record.name+" set "+h.absolutePos(pos).toShortString().replace(",","")+" #c:ores");
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && port.getStackInSlot(0).is(Items.IRON_ORE)
                && port.getStackInSlot(0).getCount()==19 && inv.countItem(Items.IRON_ORE)==0
                && Packs.contents(bot).stream().noneMatch(s -> s.is(Items.IRON_ORE))
                && Packs.contents(bot).stream().filter(s -> s.is(Items.BREAD)).mapToInt(ItemStack::getCount).sum()==192,
                "toolbox route "+bot.brain.debugAction());
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_ie_placed")
    public static void placedEngineeringToolbox(GameTestHelper h) { container(h,"immersiveengineering:toolbox_block"); }

    @GameTest(template = "arena", batch = "npc_sophisticated_shulker")
    public static void upgradedShulkerBox(GameTestHelper h) { container(h,"sophisticatedstorage:netherite_shulker_box"); }

    @GameTest(template = "arena", batch = "npc_ender_chest")
    public static void personalEnderChest(GameTestHelper h) { container(h,"minecraft:ender_chest"); }

    @GameTest(template = "arena", batch = "npc_store_toolbox")
    public static void toolbox(GameTestHelper h) { container(h, "create:red_toolbox"); }

    @GameTest(template = "arena", batch = "npc_store_compacting")
    public static void compacting(GameTestHelper h) { container(h, "functionalstorage:compacting_drawer"); }

    @GameTest(template = "arena", batch = "npc_store_simplecompacting")
    public static void simpleCompacting(GameTestHelper h) { container(h, "functionalstorage:simple_compacting_drawer"); }

    @GameTest(template = "arena", batch = "npc_store_limitedbarrel")
    public static void limitedBarrel(GameTestHelper h) { container(h, "sophisticatedstorage:limited_barrel_2"); }

    @GameTest(template = "arena", batch = "npc_store_diamondchest")
    public static void diamondChest(GameTestHelper h) { container(h, "sophisticatedstorage:diamond_chest"); }

    @GameTest(template = "arena", batch = "npc_store_oakcabinet")
    public static void oakCabinet(GameTestHelper h) { container(h, "farmersdelight:oak_cabinet"); }

    @GameTest(template = "arena", batch = "npc_store_oakdrawer")
    public static void oakDrawer(GameTestHelper h) { container(h, "storagedelight:oak_drawer"); }

    @GameTest(template = "arena", batch = "npc_store_woodcrate")
    public static void woodCrate(GameTestHelper h) { container(h, "immersiveengineering:crate"); }

    @GameTest(template = "arena", batch = "npc_store_reinforcedcrate")
    public static void reinforcedCrate(GameTestHelper h) { container(h, "immersiveengineering:reinforced_crate"); }

    @GameTest(template = "arena", batch = "npc_store_quarkchest")
    public static void quarkChest(GameTestHelper h) { container(h, "quark:oak_chest"); }

    @GameTest(template = "arena", batch = "npc_drawer_approach", timeoutTicks = 240)
    public static void approachDrawerFromBehind(GameTestHelper h) {
        container(h, "functionalstorage:compacting_drawer", true);
    }

    @GameTest(template = "arena", batch = "npc_lootr_chest", timeoutTicks = 220)
    public static void personalLootChest(GameTestHelper h) throws Exception { personalLoot(h,"lootr_chest"); }

    @GameTest(template = "arena", batch = "npc_lootr_barrel", timeoutTicks = 220)
    public static void personalLootBarrel(GameTestHelper h) throws Exception { personalLoot(h,"lootr_barrel"); }

    @GameTest(template = "arena", batch = "npc_lootr_shulker", timeoutTicks = 220)
    public static void personalLootShulker(GameTestHelper h) throws Exception { personalLoot(h,"lootr_shulker"); }

    @GameTest(template = "arena", batch = "npc_lootr_trapped", timeoutTicks = 220)
    public static void personalLootTrapped(GameTestHelper h) throws Exception { personalLoot(h,"lootr_trapped_chest"); }

    private static void personalLoot(GameTestHelper h,String name) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("lootr")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        for (int x=4;x<=6;x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("lootr:"+name)));
        var at = h.absolutePos(pos);
        var tile = h.getLevel().getBlockEntity(at);
        var api = Class.forName("noobanidus.mods.lootr.common.api.data.blockentity.ILootrBlockEntity");
        api.getMethod("setLootTableInternal",net.minecraft.resources.ResourceKey.class,long.class)
            .invoke(tile,net.minecraft.world.level.storage.loot.BuiltInLootTables.BURIED_TREASURE,77L);
        var first = NpcGameTests.spawn(h,4,1,4);
        var second = NpcGameTests.spawn(h,6,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(first.blockPosition());
        var other = dev.autisnautics.npc.ai.Order.stay(second.blockPosition());
        // The pack changes buried treasure. Drain the actual roll, then prove a second UUID
        // can still withdraw after the first bot has reopened the empty container.
        first.getInventory().clearContent();
        second.getInventory().clearContent();
        var drain = dev.autisnautics.npc.ai.Order.withdraw(at,null,0,home);
        var retry = dev.autisnautics.npc.ai.Order.withdraw(at,null,1,home);
        var single = dev.autisnautics.npc.ai.Order.withdraw(at,null,1,other);
        second.brain.accept(other);
        first.brain.accept(drain);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(first.record.order==home && drain.progress>0
                && !first.getInventory().isEmpty(),name+" first personal loot"))
            .thenExecute(() -> first.brain.accept(retry))
            .thenWaitUntil(() -> h.assertTrue(first.record.order==home && retry.progress==0,name+" duplicate roll"))
            .thenExecute(() -> second.brain.accept(single))
            .thenWaitUntil(() -> h.assertTrue(second.record.order==other && single.progress==1
                && second.getInventory().items.stream().mapToInt(ItemStack::getCount).sum()==1,name+" second personal loot"))
            .thenExecute(() -> { NpcGameTests.done(first); NpcGameTests.done(second); }).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_tank",timeoutTicks=400)
    public static void createTank(GameTestHelper h) { buckets(h,"create:fluid_tank"); }

    @GameTest(template="arena",batch="npc_drawer_fluid",timeoutTicks=400)
    public static void fluidDrawer(GameTestHelper h) { buckets(h,"functionalstorage:fluid_1"); }

    @GameTest(template="arena",batch="npc_drawer_framed",timeoutTicks=400)
    public static void framedFluids(GameTestHelper h) { buckets(h,"functionalstorage:framed_fluid_4"); }

    @GameTest(template="arena",batch="npc_chocolate_tank",timeoutTicks=400)
    public static void chocolateTank(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("create") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:fluid_tank")));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        String id = "create:chocolate_bucket";
        var item = stack(id).getItem();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(stack(id));
        h.assertTrue(Packs.stow(bot,s -> s.is(item))==1,"pack chocolate");
        var at = h.absolutePos(pos);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var put = dev.autisnautics.npc.ai.Order.deposit(at,id,1,home);
        var blocked = dev.autisnautics.npc.ai.Order.withdraw(at,id,1,home);
        var take = dev.autisnautics.npc.ai.Order.withdraw(at,id,1,home);
        bot.brain.accept(put);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && put.progress==1
                && Packs.contents(bot).isEmpty() && inv.countItem(Items.BUCKET)==1,"packed chocolate fill"))
            .thenExecute(() -> {
                inv.add(new ItemStack(Items.BUCKET));
                fillCargo(bot);
                bot.brain.accept(blocked);
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && blocked.progress==0
                && inv.countItem(Items.BUCKET)==2,"drained without room"))
            .thenExecute(() -> {
                h.assertTrue(Packs.stow(bot,s -> s.is(Items.BUCKET))==2,"pack empties");
                bot.brain.accept(take);
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && take.progress==1
                && inv.countItem(item)==1 && Packs.contents(bot).stream().filter(s -> s.is(Items.BUCKET))
                    .mapToInt(ItemStack::getCount).sum()==1,"packed empty drain"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_skytank",timeoutTicks=250)
    public static void skyTank(GameTestHelper h) { buckets(h,"ae2:sky_stone_tank"); }

    @GameTest(template="arena",batch="npc_fluidvessel",timeoutTicks=250)
    public static void fluidVessel(GameTestHelper h) { buckets(h,"create_connected:fluid_vessel"); }

    @GameTest(template="arena",batch="npc_fueltank",timeoutTicks=250)
    public static void fuelTank(GameTestHelper h) { buckets(h,"railways:fuel_tank"); }

    @GameTest(template="arena",batch="npc_fragiletank",timeoutTicks=250)
    public static void fragileTank(GameTestHelper h) { buckets(h,"create_dragons_plus:fragile_fluid_tank"); }

    @GameTest(template="arena",batch="npc_levititetank",timeoutTicks=250)
    public static void levititeTank(GameTestHelper h) { buckets(h,"create_dragons_plus:levitite_fragile_fluid_tank"); }

    @GameTest(template="arena",batch="npc_coppertank",timeoutTicks=250)
    public static void copperTank(GameTestHelper h) { buckets(h,"youkaisfeasts:copper_tank"); }

    @GameTest(template="arena",batch="npc_stellartank1",timeoutTicks=250)
    public static void stellarTank1(GameTestHelper h) { buckets(h,"stellaris:t1_tank"); }

    @GameTest(template="arena",batch="npc_stellartank2",timeoutTicks=250)
    public static void stellarTank2(GameTestHelper h) { buckets(h,"stellaris:t2_tank"); }

    @GameTest(template="arena",batch="npc_stellartank3",timeoutTicks=250)
    public static void stellarTank3(GameTestHelper h) { buckets(h,"stellaris:t3_tank"); }

    @GameTest(template="arena",batch="npc_stellartank4",timeoutTicks=250)
    public static void stellarTank4(GameTestHelper h) { buckets(h,"stellaris:t4_tank"); }

    @GameTest(template="arena",batch="npc_tank_lock",timeoutTicks=250)
    public static void lockedStellarTank(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("stellaris")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("stellaris:t1_tank")));
        var at = h.absolutePos(pos);
        var tank = h.getLevel().getBlockEntity(at);
        var registries = h.getLevel().registryAccess();
        var tag = tank.saveCustomOnly(registries);
        tag.putString("Lock","Owner key");
        tank.loadCustomOnly(tag,registries);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(new ItemStack(Items.WATER_BUCKET));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var put = dev.autisnautics.npc.ai.Order.deposit(at,"minecraft:water_bucket",1,home);
        bot.brain.accept(put);
        h.succeedWhen(() -> {
            h.assertTrue(bot.record.order==home && put.progress==0 && inv.countItem(Items.WATER_BUCKET)==1,"locked tank changed");
            NpcGameTests.done(bot);
        });
    }

    private static void buckets(GameTestHelper h,String id) {
        if (!net.neoforged.fml.ModList.get().isLoaded(id.split(":")[0])) { h.succeed(); return; }
        String cargo = id.equals("railways:fuel_tank") ? "createdieselgenerators:diesel_bucket" : "minecraft:water_bucket";
        var item = stack(cargo).getItem();
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(new ItemStack(item));
        inv.add(new ItemStack(Items.BUCKET,2));
        var at = h.absolutePos(pos);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var put = dev.autisnautics.npc.ai.Order.deposit(at,cargo,1,home);
        var wrong = dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:lava_bucket",1,home);
        var take = dev.autisnautics.npc.ai.Order.withdraw(at,cargo,1,home);
        bot.brain.accept(put);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && put.progress==1
                && inv.countItem(item)==0 && inv.countItem(Items.BUCKET)==3,id+" fill"))
            .thenExecute(() -> bot.brain.accept(wrong))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && wrong.progress==0
                && inv.countItem(Items.BUCKET)==3,id+" wrong fluid"))
            .thenExecute(() -> bot.brain.accept(take))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && take.progress==1
                && inv.countItem(item)==1 && inv.countItem(Items.BUCKET)==2,id+" drain"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    private static void container(GameTestHelper h, String id) {
        container(h, id, false);
    }

    @GameTest(template="arena",batch="npc_create_dock_empty",timeoutTicks=250)
    public static void disconnectedStorageInterface(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:portable_storage_interface")));
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.getInventory().add(new ItemStack(Items.IRON_ORE,20));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var deposit = dev.autisnautics.npc.ai.Order.deposit(h.absolutePos(pos),"minecraft:iron_ore",20,home);
        bot.brain.accept(deposit);
        h.startSequence().thenIdle(40)
            .thenExecute(() -> h.assertTrue(bot.record.order==deposit,"did not wait for docking"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && deposit.progress==0
                    && bot.getInventory().countItem(Items.IRON_ORE)==20,"lost cargo or wait did not expire"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_create_dock",timeoutTicks=500)
    public static void dockedVaultRoute(GameTestHelper h) throws Exception { dockedVault(h,false); }

    @GameTest(template="arena",batch="npc_create_dock_swap",timeoutTicks=500)
    public static void dockChangeStopsDelivery(GameTestHelper h) throws Exception { dockedVault(h,true); }

    private record Vehicle(Object machine, net.minecraft.world.entity.Entity entity,
                           net.neoforged.neoforge.items.IItemHandler cargo,
                           net.neoforged.neoforge.fluids.capability.IFluidHandler fluids) {}

    private static Vehicle mountStorage(GameTestHelper h,net.minecraft.core.BlockPos source) throws Exception {
        String root = "com.simibubi.create.content.contraptions.";
        var base = Class.forName(root+"Contraption");
        var zero = net.minecraft.core.BlockPos.ZERO;
        var machine = Class.forName(root+"mounted.MountedContraption").getConstructor().newInstance();
        base.getField("bounds").set(machine,new net.minecraft.world.phys.AABB(zero));
        base.getField("anchor").set(machine,zero);
        var storage = base.getMethod("getStorage").invoke(machine);
        storage.getClass().getMethod("addBlock",net.minecraft.world.level.Level.class,
                net.minecraft.world.level.block.state.BlockState.class,net.minecraft.core.BlockPos.class,net.minecraft.core.BlockPos.class,
                net.minecraft.world.level.block.entity.BlockEntity.class)
            .invoke(storage,h.getLevel(),h.getBlockState(source),h.absolutePos(source),zero,h.getLevel().getBlockEntity(h.absolutePos(source)));
        storage.getClass().getMethod("initialize").invoke(storage);
        var cargo = (net.neoforged.neoforge.items.IItemHandler)storage.getClass().getMethod("getAllItems").invoke(storage);
        var fluids = (net.neoforged.neoforge.fluids.capability.IFluidHandler)storage.getClass().getMethod("getFluids").invoke(storage);
        var entity = (net.minecraft.world.entity.Entity)Class.forName(root+"OrientedContraptionEntity")
            .getMethod("create",net.minecraft.world.level.Level.class,base,net.minecraft.core.Direction.class)
            .invoke(null,h.getLevel(),machine,net.minecraft.core.Direction.NORTH);
        entity.setPos(net.minecraft.world.phys.Vec3.atCenterOf(h.absolutePos(source)));
        base.getField("entity").set(machine,entity);
        return new Vehicle(machine,entity,cargo,fluids);
    }

    @GameTest(template="arena",batch="npc_dock_milk",timeoutTicks=1400)
    public static void bakeWithDockedMilk(GameTestHelper h) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded("create")) { h.succeed(); return; }
        for (int x=0;x<20;x++) for (int z=0;z<16;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(14,1,8);
        var at = h.absolutePos(pos);
        h.setBlock(7,1,8,net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:portable_fluid_interface")));
        h.setBlock(pos.east(3),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:fluid_tank")));
        var vehicle = mountStorage(h,pos.east(3));
        var milk = net.neoforged.neoforge.fluids.FluidUtil.getFluidContained(new ItemStack(Items.MILK_BUCKET)).orElseThrow();
        h.assertTrue(vehicle.fluids().fill(milk.copyWithAmount(6500),
            net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE)==6500,"mount milk");
        var dock = h.getLevel().getBlockEntity(at);
        var connect = dock.getClass().getMethod("startTransferringTo",
                Class.forName("com.simibubi.create.content.contraptions.Contraption"),float.class);
        var bot = NpcGameTests.spawn(h,8,1,8);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(new ItemStack(Items.IRON_INGOT,9));
        inv.add(new ItemStack(Items.WHEAT,6));
        inv.add(new ItemStack(Items.EGG,2));
        inv.add(new ItemStack(Items.SUGAR,4));
        h.assertTrue(bot.record.supplies.set(h.getLevel().dimension().location(),at,"minecraft:milk_bucket"),"dock supply");
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(dev.autisnautics.npc.ai.Order.craft("minecraft:cake",2,bot.blockPosition(),8,home));
        h.onEachTick(() -> {
            if (bot.record.order.type==dev.autisnautics.npc.ai.Order.Type.WITHDRAW && !Contraptions.docked(h.getLevel(),at)) {
                try { connect.invoke(dock,vehicle.machine(),1f); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
        });
        h.succeedWhen(() -> {
            var rest = vehicle.fluids().getFluidInTank(0);
            h.assertTrue(bot.record.order==home && inv.countItem(Items.CAKE)==2 && inv.countItem(Items.BUCKET)==3
                && inv.countItem(Items.IRON_INGOT)==0 && inv.countItem(Items.MILK_BUCKET)==0 && rest.getAmount()==500,
                "milk left "+rest+" cakes "+inv.countItem(Items.CAKE)+" buckets "+inv.countItem(Items.BUCKET)+" "+bot.brain.debugAction());
            vehicle.entity().discard();
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template="arena",batch="npc_dock_fluid",timeoutTicks=450)
    public static void dockedTankRoute(GameTestHelper h) throws Exception { fluidDock(h,false); }

    @GameTest(template="arena",batch="npc_dock_fluid_swap",timeoutTicks=450)
    public static void fluidDockChange(GameTestHelper h) throws Exception { fluidDock(h,true); }

    private static void fluidDock(GameTestHelper h,boolean swap) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("create") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        var at = h.absolutePos(pos);
        var tank = BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:fluid_tank"));
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:portable_fluid_interface")));
        h.setBlock(pos.east(3),tank);
        var first = mountStorage(h,pos.east(3));
        var fluid = first.fluids();
        h.assertTrue(fluid.getTanks()==1 && fluid.getTankCapacity(0)>=2000,"tank failed to mount");
        var dock = h.getLevel().getBlockEntity(at);
        var base = Class.forName("com.simibubi.create.content.contraptions.Contraption");
        var connect = dock.getClass().getMethod("startTransferringTo",base,float.class);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.WATER_BUCKET));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.WATER_BUCKET))==1,"packing water");
        inv.add(new ItemStack(Items.WATER_BUCKET));
        inv.add(new ItemStack(Items.LAVA_BUCKET));
        command(h,"npc route "+bot.record.name+" set "+at.toShortString().replace(",","")+" minecraft:water_bucket");
        var sequence = h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order!=home,"route pending"))
            .thenIdle(24).thenExecute(() -> {
                h.assertTrue(bot.record.order!=home && inv.countItem(Items.WATER_BUCKET)==1
                        && fluid.getFluidInTank(0).isEmpty(),"transfer before connection");
                try { connect.invoke(dock,first.machine(),1f); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
        if (swap) {
            h.setBlock(pos.east(6),tank);
            var second = mountStorage(h,pos.east(6));
            sequence.thenWaitUntil(() -> h.assertTrue(fluid.getFluidInTank(0).getAmount()==1000,"first bucket"))
                .thenExecute(() -> {
                    try { connect.invoke(dock,second.machine(),1f); }
                    catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                })
                .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && fluid.getFluidInTank(0).getAmount()==1000
                        && second.fluids().getFluidInTank(0).isEmpty() && inv.countItem(Items.BUCKET)==1
                        && Packs.contents(bot).stream().anyMatch(s -> s.is(Items.WATER_BUCKET)),"fluid crossed connections"))
                .thenExecute(() -> { second.entity().discard(); first.entity().discard(); NpcGameTests.done(bot); }).thenSucceed();
            return;
        }
        var wrong = dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:lava_bucket",1,home);
        var take = dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:water_bucket",1,home);
        sequence.thenWaitUntil(() -> h.assertTrue(bot.record.order==home && fluid.getFluidInTank(0).getAmount()==2000
                    && inv.countItem(Items.BUCKET)==2 && inv.countItem(Items.LAVA_BUCKET)==1 && Packs.contents(bot).isEmpty(),
                    "fill "+fluid.getFluidInTank(0)+" "+bot.brain.debugAction()))
            .thenExecute(() -> {
                bot.record.routes.remove(h.getLevel().dimension().location(),"minecraft:water_bucket");
                bot.brain.accept(wrong);
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order==home && wrong.progress==0
                    && fluid.getFluidInTank(0).getAmount()==2000 && inv.countItem(Items.BUCKET)==2,"wrong fluid drained"))
            .thenExecute(() -> bot.brain.accept(take))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && take.progress==1 && inv.countItem(Items.WATER_BUCKET)==1
                    && inv.countItem(Items.BUCKET)==1 && fluid.getFluidInTank(0).getAmount()==1000,"drain "+fluid.getFluidInTank(0)))
            .thenExecute(() -> { first.entity().discard(); NpcGameTests.done(bot); }).thenSucceed();
    }

    private static void dockedVault(GameTestHelper h,boolean swap) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("create") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        var at = h.absolutePos(pos);
        var vault = pos.east(3);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:portable_storage_interface")));
        h.setBlock(vault,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:item_vault")));
        var dock = h.getLevel().getBlockEntity(at);
        var base = Class.forName("com.simibubi.create.content.contraptions.Contraption");
        var first = mountStorage(h,vault);
        var cargo = first.cargo();
        h.assertTrue(cargo.getSlots()>1,"vault failed to mount");
        var machine = first.machine();
        var entity = first.entity();
        var connect = dock.getClass().getMethod("startTransferringTo",base,float.class);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.IRON_ORE,64));
        h.assertTrue(Packs.stow(bot,s -> true)==64,"packing ore");
        inv.add(new ItemStack(Items.IRON_ORE,19));
        inv.add(new ItemStack(Items.DIAMOND,3));
        java.util.function.IntSupplier count = () -> java.util.stream.IntStream.range(0,cargo.getSlots())
            .mapToObj(cargo::getStackInSlot).filter(s -> s.is(Items.IRON_ORE)).mapToInt(ItemStack::getCount).sum();
        command(h,"npc route "+bot.record.name+" set "+at.toShortString().replace(",","")+" #c:ores");
        var withdrawal = dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:iron_ore",71,home);
        var sequence = h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order!=home,"route pending"))
            .thenIdle(25).thenExecute(() -> {
                h.assertTrue(count.getAsInt()==0 && inv.countItem(Items.IRON_ORE)==19 && bot.record.order!=home,"premature transfer");
                try { connect.invoke(dock,machine,1f); }
                catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            });
        if (swap) {
            h.setBlock(vault.east(3),BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:item_vault")));
            var second = mountStorage(h,vault.east(3));
            sequence.thenWaitUntil(() -> h.assertTrue(count.getAsInt()==19,"first stack"))
                .thenExecute(() -> {
                    try { connect.invoke(dock,second.machine(),1f); }
                    catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                })
                .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && count.getAsInt()==19
                        && Packs.contents(bot).stream().filter(s -> s.is(Items.IRON_ORE)).mapToInt(ItemStack::getCount).sum()==64
                        && java.util.stream.IntStream.range(0,second.cargo().getSlots())
                                .allMatch(i -> second.cargo().getStackInSlot(i).isEmpty()),"cargo crossed connections"))
                .thenExecute(() -> { second.entity().discard(); entity.discard(); NpcGameTests.done(bot); }).thenSucceed();
            return;
        }
        sequence.thenWaitUntil(() -> h.assertTrue(bot.record.order==home && count.getAsInt()==83 && inv.countItem(Items.DIAMOND)==3
                    && inv.countItem(Items.IRON_ORE)==0 && Packs.contents(bot).isEmpty(),"mounted cargo "+count.getAsInt()+" "+bot.brain.debugAction()))
            .thenExecute(() -> {
                bot.record.routes.remove(h.getLevel().dimension().location(),"#c:ores");
                bot.brain.accept(withdrawal);
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && withdrawal.progress==71 && inv.countItem(Items.IRON_ORE)==71
                    && count.getAsInt()==12,"vault remainder "+count.getAsInt()+" "+bot.brain.debugAction()))
            .thenExecute(() -> { entity.discard(); NpcGameTests.done(bot); }).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_create_toolbox",timeoutTicks=1300)
    public static void createToolboxRoute(GameTestHelper h) {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("create") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        var at = h.absolutePos(pos);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos.below(),net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("create:red_toolbox")));
        var port = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                at,net.minecraft.core.Direction.WEST);
        h.assertTrue(port!=null && port.getSlots()==32,"missing Create compartments");
        java.util.function.ToIntFunction<net.minecraft.world.item.Item> count = item ->
                java.util.stream.IntStream.range(0,port.getSlots()).mapToObj(port::getStackInSlot)
                    .filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.clearContent();
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.COPPER_ORE,39));
        inv.add(new ItemStack(Items.IRON_ORE,64));
        h.assertTrue(Packs.stow(bot,s -> true)==103,"packing ores");
        inv.add(new ItemStack(Items.IRON_ORE,19));
        inv.add(new ItemStack(Items.DIAMOND,4));
        command(h,"npc route "+bot.record.name+" set "+at.toShortString().replace(",","")+" #c:ores");
        var withdrawal = dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:iron_ore",71,home);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && count.applyAsInt(Items.IRON_ORE)==83
                && count.applyAsInt(Items.COPPER_ORE)==39 && Packs.contents(bot).isEmpty()
                && inv.countItem(Items.DIAMOND)==4 && inv.countItem(Items.IRON_ORE)==0 && inv.countItem(Items.COPPER_ORE)==0,
                "toolbox iron "+count.applyAsInt(Items.IRON_ORE)+" copper "+count.applyAsInt(Items.COPPER_ORE)+" "+bot.brain.debugAction()))
            .thenExecute(() -> {
                bot.record.routes.remove(h.getLevel().dimension().location(),"#c:ores");
                bot.brain.accept(withdrawal);
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order==home && withdrawal.progress==71 && inv.countItem(Items.IRON_ORE)==71
                && count.applyAsInt(Items.IRON_ORE)==12 && count.applyAsInt(Items.COPPER_ORE)==39,
                "withdraw "+inv.countItem(Items.IRON_ORE)+" left "+count.applyAsInt(Items.IRON_ORE)+" "+bot.brain.debugAction()))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena",batch="npc_tackle_string",timeoutTicks=420)
    public static void tackleString(GameTestHelper h) throws Exception {
        specialty(h,"aquaculture:tackle_box","minecraft:string","#aquaculture:tackle_box");
    }

    @GameTest(template="arena",batch="npc_tackle_hooks",timeoutTicks=420)
    public static void tackleHooks(GameTestHelper h) throws Exception {
        specialty(h,"aquaculture:tackle_box","aquaculture:iron_hook","#aquaculture:hook");
    }

    @GameTest(template="arena",batch="npc_tinkers_chest",timeoutTicks=420)
    public static void tinkersChest(GameTestHelper h) throws Exception {
        specialty(h,"modernfoundry:tinkers_chest","minecraft:iron_ore","#c:ores");
    }

    @GameTest(template="arena",batch="npc_cast_chest",timeoutTicks=420)
    public static void castChest(GameTestHelper h) throws Exception {
        specialty(h,"modernfoundry:cast_chest","modernfoundry:ingot_cast","#modernfoundry:casts");
    }

    @GameTest(template="arena",batch="npc_part_chest",timeoutTicks=420)
    public static void partChest(GameTestHelper h) throws Exception {
        specialty(h,"modernfoundry:part_chest","modernfoundry:pattern","#modernfoundry:chest_parts");
    }

    private static void specialty(GameTestHelper h,String id,String item,String category) throws Exception {
        if (!net.neoforged.fml.ModList.get().isLoaded(ResourceLocation.parse(id).getNamespace())) { h.succeed(); return; }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        for (int x=3;x<=6;x++) for (int z=3;z<=6;z++) h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
        var entity = h.getBlockEntity(pos);
        var storage = (net.neoforged.neoforge.items.IItemHandler)(id.startsWith("aquaculture:")
                ? entity.getClass().getField("handler").get(entity)
                : entity.getClass().getMethod("getItemHandler").invoke(entity));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var sample = stack(item);
        h.assertTrue(!sample.isEmpty(),"unknown "+item);
        var type = sample.getItem();
        boolean crowded = item.equals("aquaculture:iron_hook");
        var rod = stack("aquaculture:iron_fishing_rod");
        if (crowded) {
            h.assertTrue(storage.insertItem(0,rod.copy(),false).isEmpty(),"rod setup");
            for (int i=1;i<=15;i++) h.assertTrue(storage.insertItem(i,new ItemStack(Items.STRING),false).isEmpty(),"grid setup");
        }
        java.util.function.ToIntFunction<net.minecraft.world.item.Item> count = t -> {
            int total=0;
            for (int i=0;i<storage.getSlots();i++) {
                var s=storage.getStackInSlot(i);
                if (s.is(t)) total+=s.getCount();
            }
            return total;
        };
        var at=h.absolutePos(pos);
        var home=dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        inv.add(new ItemStack(Items.DIAMOND,2));
        for (int i=0;i<7;i++) inv.add(sample.copy());
        if (crowded && net.neoforged.fml.ModList.get().isLoaded("sophisticatedbackpacks")) {
            inv.add(stack("sophisticatedbackpacks:backpack"));
            h.assertTrue(Packs.stow(bot,s -> s.is(type))==7,"stow hooks");
        }
        command(h,"npc route "+bot.record.name+" set "+at.toShortString().replace(",","")+" "+category);
        var take=dev.autisnautics.npc.ai.Order.withdraw(at,item,3,home);
        var rejected=dev.autisnautics.npc.ai.Order.deposit(at,"minecraft:diamond",2,home);
        var sequence=h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && count.applyAsInt(type)==7
                && inv.countItem(type)==0 && inv.countItem(Items.DIAMOND)==2
                && (!crowded || storage.getStackInSlot(16).getCount()==7
                    && ItemStack.isSameItemSameComponents(rod,storage.getStackInSlot(0))),
                item+" route storage="+count.applyAsInt(type)+" bot="+inv.countItem(type)+" "+bot.brain.debugAction()))
            .thenExecute(() -> {
                bot.record.routes.remove(h.getLevel().dimension().location(),category);
                bot.brain.accept(take);
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order==home && take.progress==3 && count.applyAsInt(type)==4
                && inv.countItem(type)==3,item+" partial storage="+count.applyAsInt(type)+" bot="+inv.countItem(type)));
        if (!id.equals("modernfoundry:tinkers_chest")) sequence.thenExecute(() -> bot.brain.accept(rejected))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && rejected.progress==0
                && inv.countItem(Items.DIAMOND)==2 && count.applyAsInt(Items.DIAMOND)==0,"filter failed "+id));
        sequence.thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at,item,4,home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && count.applyAsInt(type)==0
                    && (!crowded || ItemStack.isSameItemSameComponents(rod,storage.getStackInSlot(0))
                        && count.applyAsInt(Items.STRING)==15)
                    && inv.countItem(type)==7,item+" final storage="+count.applyAsInt(type)+" bot="+inv.countItem(type)))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    private static void container(GameTestHelper h, String id, boolean behind) {
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
        if (block == net.minecraft.world.level.block.Blocks.AIR) {
            h.assertTrue(!net.neoforged.fml.ModList.get().isLoaded(ResourceLocation.parse(id).getNamespace()), "Missing storage " + id);
            h.succeed();
            return;
        }
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var state = block.defaultBlockState();
        var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING;
        if (state.hasProperty(facing)) state = state.setValue(facing, net.minecraft.core.Direction.WEST);
        if (state.getBlock().getStateDefinition().getProperty("subfacing") instanceof net.minecraft.world.level.block.state.properties.DirectionProperty sub)
            state = state.setValue(sub, net.minecraft.core.Direction.WEST);
        h.setBlock(pos, state);
        if (behind) for (int x=2; x<=10; x++) for (int z=1; z<=7; z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,behind ? 9 : 4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var at = h.absolutePos(pos);
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 17));
        var deposit = dev.autisnautics.npc.ai.Order.deposit(at, "minecraft:diamond", 12, home);
        bot.brain.accept(deposit);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order == home && deposit.progress == 12
                && bot.getInventory().countItem(Items.DIAMOND) == 5, id + " insert"))
            .thenExecute(() -> bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at, "minecraft:diamond", 5, home)))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 10, id + " extraction"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_delight_storage", timeoutTicks = 1600)
    public static void storageDelightRoutes(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("storagedelight")) { h.succeed(); return; }
        var names = java.util.List.of("oak_drawer", "oak_drawer_with_books", "oak_drawer_with_door",
                "small_oak_drawers", "oak_bookshelf_with_door", "glass_oak_cabinet",
                "oak_cabinet_with_glass_doors", "oak_cabinet_with_polished_andesite_countertop");
        routeSaplings(h,"storagedelight",names);
    }

    @GameTest(template="arena", batch="npc_route_archwood_chest", timeoutTicks=300)
    public static void routearchwoodchest(GameTestHelper h) {
        routeSaplings(h,"ars_nouveau",java.util.List.of("archwood_chest"));
    }

    @GameTest(template="arena", batch="npc_route_wildwood_chest", timeoutTicks=300)
    public static void routewildwoodchest(GameTestHelper h) {
        routeSaplings(h,"roots",java.util.List.of("wildwood_chest"));
    }

    @GameTest(template="arena", batch="npc_route_metal_barrel", timeoutTicks=300)
    public static void routemetalbarrel(GameTestHelper h) {
        routeSaplings(h,"alexscaves",java.util.List.of("metal_barrel"));
    }

    @GameTest(template="arena", batch="npc_route_rusty_barrel", timeoutTicks=300)
    public static void routerustybarrel(GameTestHelper h) {
        routeSaplings(h,"alexscaves",java.util.List.of("rusty_barrel"));
    }

    @GameTest(template="arena", batch="npc_route_hungry_chest", timeoutTicks=300)
    public static void routehungrychest(GameTestHelper h) {
        routeSaplings(h,"thaumaturge",java.util.List.of("hungry_chest"));
    }

    @GameTest(template="arena", batch="npc_route_cabinet", timeoutTicks=300)
    public static void routecabinet(GameTestHelper h) {
        routeSaplings(h,"spore",java.util.List.of("cabinet"));
    }

    @GameTest(template="arena", batch="npc_route_lime_cabinet", timeoutTicks=300)
    public static void routelimecabinet(GameTestHelper h) {
        routeSaplings(h,"cookingforblockheads",java.util.List.of("lime_cabinet"));
    }

    @GameTest(template="arena", batch="npc_route_gingerbarrel", timeoutTicks=300)
    public static void routeGingerbarrel(GameTestHelper h) {
        routeSaplings(h,"alexscaves",java.util.List.of("gingerbarrel"));
    }

    @GameTest(template="arena", batch="npc_route_copper", timeoutTicks=600)
    public static void routeCopperChests(GameTestHelper h) {
        routeSaplings(h,"minecraft",java.util.List.of("copper_chest","waxed_oxidized_copper_chest"));
    }

    @GameTest(template="arena", batch="npc_route_item_shelf", timeoutTicks=300)
    public static void routeitemshelf(GameTestHelper h) {
        if (!net.neoforged.fml.ModList.get().isLoaded("supplementaries")) { h.succeed(); return; }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse("supplementaries:item_shelf")));
        net.minecraft.world.Container shelf = h.getBlockEntity(pos);
        shelf.setItem(0,new ItemStack(Items.EMERALD));
        var bot = NpcGameTests.spawn(h,4,1,4);
        bot.getInventory().add(new ItemStack(Items.DIAMOND,3));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        var put = dev.autisnautics.npc.ai.Order.deposit(h.absolutePos(pos),"minecraft:diamond",3,home);
        bot.brain.accept(put);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && put.progress==0
                && shelf.countItem(Items.EMERALD)==1 && shelf.countItem(Items.DIAMOND)==0
                && bot.getInventory().countItem(Items.DIAMOND)==3,"display changed"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template="arena", batch="npc_route_oak_shelf", timeoutTicks=1600)
    public static void routeOakShelf(GameTestHelper h) {
        routeSaplings(h,"minecraft",java.util.List.of("oak_shelf","spruce_shelf","birch_shelf",
                "jungle_shelf","acacia_shelf","dark_oak_shelf","mangrove_shelf"));
    }

    @GameTest(template="arena", batch="npc_route_more_shelves", timeoutTicks=1600)
    public static void routeMoreShelves(GameTestHelper h) {
        routeSaplings(h,"minecraft",java.util.List.of("cherry_shelf","bamboo_shelf","pale_oak_shelf",
                "poplar_shelf","crimson_shelf","warped_shelf"));
    }

    private static void routeSaplings(GameTestHelper h, String mod, java.util.List<String> names) {
        if (!net.neoforged.fml.ModList.get().isLoaded(mod.equals("minecraft") ? "vanillabackport" : mod)) { h.succeed(); return; }
        for (int x=2;x<=8;x++) for (int z=2;z<=8;z++)
            h.setBlock(x,0,z,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,5,1,5);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.DIAMOND,3));
        inv.add(new ItemStack(Items.OAK_SAPLING,7));
        var sequence = h.startSequence();
        for (int i=0; i<names.size(); i++) {
            var id = mod + ":" + names.get(i);
            var pos = new net.minecraft.core.BlockPos(4+i%3,1,3+4*(i/3));
            if (i >= 6) pos = new net.minecraft.core.BlockPos(i==6 ? 3 : 7,1,5);
            h.setBlock(pos,BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
            var entity = h.getBlockEntity(pos);
            net.minecraft.world.Container storage;
            try {
                storage = entity instanceof net.minecraft.world.Container direct ? direct
                        : (net.minecraft.world.Container)entity.getClass().getMethod("getContainer").invoke(entity);
            } catch (ReflectiveOperationException e) { throw new AssertionError(id,e); }
            var at = h.absolutePos(pos);
            sequence.thenExecute(() -> {
                command(h,"npc route "+bot.record.name+" set "+at.toShortString().replace(",","")+" #minecraft:saplings");
            }).thenWaitUntil(() -> h.assertTrue(bot.record.order == home && storage.countItem(Items.OAK_SAPLING)==7
                    && inv.countItem(Items.OAK_SAPLING)==0 && inv.countItem(Items.DIAMOND)==3,id+" route"))
                .thenExecute(() -> {
                    bot.record.routes.remove(h.getLevel().dimension().location(),"#minecraft:saplings");
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:oak_sapling",3,home));
                }).thenWaitUntil(() -> h.assertTrue(bot.record.order == home && storage.countItem(Items.OAK_SAPLING)==4
                    && inv.countItem(Items.OAK_SAPLING)==3,id+" partial"))
                .thenExecute(() -> {
                    bot.brain.accept(dev.autisnautics.npc.ai.Order.withdraw(at,"minecraft:oak_sapling",4,home));
                }).thenWaitUntil(() -> h.assertTrue(bot.record.order == home && storage.isEmpty()
                    && inv.countItem(Items.OAK_SAPLING)==7,id+" return"));
        }
        sequence.thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_category_commands", timeoutTicks = 400)
    public static void categoryTransfersAcrossStorage(GameTestHelper h) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("ae2") || !mods.isLoaded("sophisticatedstorage") || !mods.isLoaded("sophisticatedbackpacks")) {
            h.succeed();
            return;
        }
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(5,1,4);
        h.setBlock(pos, BuiltInRegistries.BLOCK.get(ResourceLocation.parse("sophisticatedstorage:barrel")));
        var bot = NpcGameTests.spawn(h,4,1,4);
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var inv = bot.getInventory();
        var cell = stack("ae2:portable_item_cell_1k");
        Class<?> action = Class.forName("appeng.api.config.Actionable");
        cell.getItem().getClass().getMethod("injectAEPower", ItemStack.class, double.class, action)
            .invoke(cell.getItem(), cell, 10000d, action.getField("MODULATE").get(null));
        inv.add(cell);
        inv.add(stack("sophisticatedbackpacks:backpack"));
        inv.add(new ItemStack(Items.IRON_ORE, 5));
        inv.add(new ItemStack(Items.COPPER_ORE, 6));
        inv.add(new ItemStack(Items.DIAMOND, 3));
        String name = bot.record.name + " ";
        String barrel = name + h.absolutePos(pos).toShortString().replace(",", "") + " #c:ores ";
        java.util.function.IntSupplier ores = () -> inv.countItem(Items.IRON_ORE) + inv.countItem(Items.COPPER_ORE);
        command(h, "npc stow " + name + "#c:ores");
        h.assertTrue(ores.getAsInt() == 0 && inv.countItem(Items.DIAMOND) == 3, "selective stow");
        command(h, "npc unstow " + name + "#c:ores");
        h.assertTrue(ores.getAsInt() == 11, "selective unstow");
        command(h, "npc deposit " + barrel + "8");
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && ores.getAsInt() == 3, "barrel category limit"))
            .thenExecute(() -> command(h, "npc withdraw " + barrel + "8"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && ores.getAsInt() == 11, "barrel return"))
            .thenExecute(() -> command(h, "npc meput " + name + "#c:ores 9"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && ores.getAsInt() == 2, "cell category limit"))
            .thenExecute(() -> command(h, "npc metake " + name + "#c:ores 9"))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && inv.countItem(Items.IRON_ORE) == 5
                && inv.countItem(Items.COPPER_ORE) == 6 && inv.countItem(Items.DIAMOND) == 3, "cell return"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_offline_terminal", timeoutTicks = 180)
    public static void disconnectedTerminalKeepsCargo(GameTestHelper h) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("ae2") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        h.setBlock(3,0,3,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,3,1,3);
        var cell = stack("ae2:portable_item_cell_1k");
        var action = Class.forName("appeng.api.config.Actionable");
        cell.getItem().getClass().getMethod("injectAEPower", ItemStack.class, double.class, action)
            .invoke(cell.getItem(), cell, 10000d, action.getField("MODULATE").get(null));
        var terminal = linked("wireless_terminal", net.minecraft.core.GlobalPos.of(h.getLevel().dimension(),
            h.absolutePos(new net.minecraft.core.BlockPos(7,1,3))));
        NpcGameTests.packGear(h, bot, cell.copy(), terminal.copy());
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.DIAMOND, 17));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        command(h, "npc meput " + bot.record.name + " minecraft:diamond 12");
        h.succeedWhen(() -> {
            var packed = Packs.contents(bot);
            h.assertTrue(bot.record.order == home && bot.containerMenu == bot.inventoryMenu, "terminal did not close");
            h.assertTrue(inv.countItem(Items.DIAMOND) == 17 && packed.size() == 2
                && packed.stream().anyMatch(s -> ItemStack.matches(s, cell))
                && packed.stream().anyMatch(s -> s.is(terminal.getItem())), "switched devices or lost cargo " + packed);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_packed_cell", timeoutTicks = 240)
    public static void packedCellRoundTrip(GameTestHelper h) throws Exception {
        borrowedCell(h, false);
    }

    @GameTest(template = "arena", batch = "npc_worn_cell", timeoutTicks = 240)
    public static void wornCellRoundTrip(GameTestHelper h) throws Exception {
        borrowedCell(h, true);
    }

    @GameTest(template="arena",batch="npc_fluid_cell",timeoutTicks=400)
    public static void packedFluidCell(GameTestHelper h) throws Exception { fluidCell(h,false); }

    @GameTest(template="arena",batch="npc_worn_fluid_cell",timeoutTicks=400)
    public static void wornFluidCell(GameTestHelper h) throws Exception { fluidCell(h,true); }

    private static void fluidCell(GameTestHelper h,boolean worn) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("ae2") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        h.setBlock(3,0,3,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,3,1,3);
        var inv = bot.getInventory();
        inv.clearContent();
        var cell = stack("ae2:portable_fluid_cell_1k");
        var type = cell.getItem();
        var action = Class.forName("appeng.api.config.Actionable");
        type.getClass().getMethod("injectAEPower",ItemStack.class,double.class,action)
            .invoke(type,cell,10000d,action.getField("MODULATE").get(null));
        NpcGameTests.packGear(h,bot,cell);
        if (worn) command(h,"npc equip "+bot.record.name+" ae2:portable_fluid_cell_1k");
        inv.add(new ItemStack(Items.WATER_BUCKET));
        h.assertTrue(Packs.stow(bot,s -> s.is(Items.WATER_BUCKET))==1,"pack water");
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        java.util.function.BooleanSupplier returned = () -> inv.countItem(type)==0
            && Wearables.slots(bot).stream().filter(s -> s.get().is(type)).count()==(worn ? 1 : 0)
            && Packs.contents(bot).stream().filter(s -> s.is(type)).count()==(worn ? 0 : 1);
        h.assertTrue(returned.getAsBoolean(),"fluid cell fixture");
        String args = bot.record.name+" minecraft:water_bucket 1";
        command(h,"npc meempty "+args);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.record.order==home && inv.countItem(Items.BUCKET)==1
                && returned.getAsBoolean(),"fluid cell deposit"))
            .thenExecute(() -> command(h,"npc mefill "+args))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order==home && inv.countItem(Items.WATER_BUCKET)==1
                && inv.countItem(Items.BUCKET)==0 && returned.getAsBoolean(),"fluid cell withdrawal"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    private static void borrowedCell(GameTestHelper h, boolean worn) throws Exception {
        var mods = net.neoforged.fml.ModList.get();
        if (!mods.isLoaded("ae2") || !mods.isLoaded("sophisticatedbackpacks")) { h.succeed(); return; }
        h.setBlock(3,0,3,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,3,1,3);
        var cell = stack("ae2:portable_item_cell_1k");
        var type = cell.getItem();
        var action = Class.forName("appeng.api.config.Actionable");
        type.getClass().getMethod("injectAEPower", ItemStack.class, double.class, action)
            .invoke(type, cell, 10000d, action.getField("MODULATE").get(null));
        NpcGameTests.packGear(h, bot, cell);
        if (worn) command(h, "npc equip " + bot.record.name + " ae2:portable_item_cell_1k");
        var inv = bot.getInventory();
        inv.add(new ItemStack(Items.DIAMOND, 17));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        java.util.function.BooleanSupplier returned = () -> inv.countItem(type) == 0
            && Wearables.slots(bot).stream().filter(s -> s.get().is(type)).count() == (worn ? 1 : 0)
            && Packs.contents(bot).stream().filter(s -> s.is(type)).count() == (worn ? 0 : 1);
        h.assertTrue(returned.getAsBoolean(), "cell fixture");
        String args = bot.record.name + " minecraft:diamond 12";
        command(h, "npc meput " + args);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && inv.countItem(Items.DIAMOND) == 5
                && returned.getAsBoolean(), "deposit/return, diamonds=" + inv.countItem(Items.DIAMOND) + " cells=" + inv.countItem(type)))
            .thenExecute(() -> command(h, "npc metake " + args))
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && inv.countItem(Items.DIAMOND) == 17
                && returned.getAsBoolean(), "cell contents or device lost"))
            .thenExecute(() -> command(h, "npc meput " + args))
            .thenWaitUntil(() -> h.assertTrue(MeTerminals.supports(bot.containerMenu), "no handheld menu"))
            .thenExecute(() -> {
                bot.brain.accept(home);
                h.assertTrue(returned.getAsBoolean() && bot.containerMenu == bot.inventoryMenu
                    && inv.countItem(Items.DIAMOND) == 17, "interrupted transfer lost device or cargo");
                NpcGameTests.done(bot);
            }).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_ae2")
    public static void poweredCellRoundTrip(GameTestHelper h) throws Exception {
        var cell = stack("ae2:portable_item_cell_1k");
        if (cell.isEmpty()) { h.succeed(); return; }
        var bot = NpcGameTests.spawn(h, 3,1,3);
        Class<?> action = Class.forName("appeng.api.config.Actionable");
        cell.getItem().getClass().getMethod("injectAEPower", ItemStack.class, double.class, action)
            .invoke(cell.getItem(), cell, 10000d, action.getField("MODULATE").get(null));
        bot.setItemInHand(InteractionHand.MAIN_HAND, cell);
        bot.getInventory().add(new ItemStack(Items.DIAMOND, 17));
        var home = dev.autisnautics.npc.ai.Order.stay(bot.blockPosition());
        bot.brain.accept(home);
        var server = h.getLevel().getServer();
        var source = server.createCommandSourceStack().withPermission(2);
        var dispatcher = server.getCommands().getDispatcher();
        dispatcher.execute("npc meput " + bot.record.name + " minecraft:diamond 12", source);
        h.startSequence()
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 5, "AE2 insert"))
            .thenExecute(() -> {
                try { dispatcher.execute("npc metake " + bot.record.name + " minecraft:diamond 4", source); }
                catch (Exception ex) { throw new IllegalStateException(ex); }
            })
            .thenWaitUntil(() -> h.assertTrue(bot.record.order == home && bot.getInventory().countItem(Items.DIAMOND) == 9, "AE2 extract"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }

    @GameTest(template = "arena", batch = "npc_manual_equip", timeoutTicks = 240)
    public static void skipsLockingGear(GameTestHelper h) throws Exception {
        h.setBlock(4,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var bot = NpcGameTests.spawn(h,4,1,4);
        var inv = bot.getInventory();
        inv.clearContent();
        var helmet = new ItemStack(Items.DIAMOND_HELMET);
        helmet.enchant(h.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
            .getOrThrow(net.minecraft.world.item.enchantment.Enchantments.BINDING_CURSE), 1);
        inv.add(helmet);
        inv.add(new ItemStack(Items.IRON_BOOTS));
        var locked = java.util.List.of("hell_blade_charm", "cursed_ring", "redemption_ring", "cursed_xp_scroll", "revival_leaf");
        boolean enigmatic = net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus");
        if (enigmatic) for (String id : locked) {
            var charm = stack("enigmaticlegacyplus:" + id);
            h.assertTrue(!charm.isEmpty() && !Wearables.automatic(charm), "missing opt-in for " + id);
            inv.add(charm);
        }
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        bot.record.autoEquip = true;
        h.succeedWhen(() -> {
            h.assertTrue(bot.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET).is(Items.IRON_BOOTS)
                || Wearables.slots(bot).stream().anyMatch(slot -> slot.get().is(Items.IRON_BOOTS)),
                "boots not worn, bot ticks=" + bot.tickCount + " inventory=" + inv.items);
            h.assertTrue(inv.countItem(Items.DIAMOND_HELMET) == 1, "automatically bound helmet");
            if (enigmatic) for (String id : locked)
                h.assertTrue(inv.countItem(stack("enigmaticlegacyplus:" + id).getItem()) == 1, "automatically bound " + id);
            NpcGameTests.done(bot);
        });
    }

    @GameTest(template = "arena", batch = "npc_pack_delivery", timeoutTicks = 450)
    public static void autoEquipAndRouteFromBackpack(GameTestHelper h) {
        ItemStack pack = stack("sophisticatedbackpacks:backpack");
        if (pack.isEmpty()) { h.succeed(); return; }
        for (int x=2; x<12; x++) h.setBlock(x,0,4,net.minecraft.world.level.block.Blocks.STONE);
        var pos = new net.minecraft.core.BlockPos(8,1,4);
        h.setBlock(pos, net.minecraft.world.level.block.Blocks.BARREL);
        net.minecraft.world.Container barrel = h.getBlockEntity(pos);
        var bot = NpcGameTests.spawn(h, 4,1,4);
        bot.brain.accept(dev.autisnautics.npc.ai.Order.stay(bot.blockPosition()));
        bot.record.autoEquip = true;
        bot.getInventory().add(pack);
        h.startSequence().thenWaitUntil(() -> h.assertTrue(bot.getInventory().items.stream().noneMatch(Packs::isPack)
                && Packs.has(bot), "did not wear pack"))
            .thenExecute(() -> {
                bot.getInventory().add(new ItemStack(Items.IRON_ORE, 19));
                h.assertTrue(Packs.stow(bot, s -> s.is(Items.IRON_ORE)) == 19, "stow ore");
                bot.record.routes.set(h.getLevel().dimension().location(), h.absolutePos(pos), "#c:ores");
            })
            .thenWaitUntil(() -> h.assertTrue(barrel.countItem(Items.IRON_ORE) == 19, "ore delivery"))
            .thenExecute(() -> NpcGameTests.done(bot)).thenSucceed();
    }
}
