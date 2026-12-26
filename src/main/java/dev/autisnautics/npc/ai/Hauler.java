package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.MeTerminals;
import dev.autisnautics.npc.compat.Packs;
import dev.autisnautics.npc.compat.Wearables;
import dev.autisnautics.npc.compat.Protection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/**
 * Deposit into and withdraw from a container, through its own screen: anything a player can open and shift-click
 * works, including modded chests. What is in the bot's backpack is hauled too.
 */
final class Hauler {
    private static final int CLICK_EVERY = 2;

    private final BotPlayer bot;
    private final Navigator nav;
    private final BotBrain brain;
    private boolean open;
    @Nullable private CreateProcessing draining;
    private int drainStock;
    private HoneyHarvest honey;
    private ItemStack borrowed = ItemStack.EMPTY;
    private Wearables.Slot worn;
    private AbstractContainerMenu handheldMenu;
    private ItemStack openedDevice = ItemStack.EMPTY;
    private final dev.autisnautics.npc.compat.MeCrafting crafting = new dev.autisnautics.npc.compat.MeCrafting();
    private int wait, tries, dockChecks;
    @Nullable private Object dock;
    @Nullable private net.minecraft.world.level.block.entity.BlockEntity turtle;
    @Nullable private Target drawerApproach;

    Hauler(BotPlayer bot, Navigator nav, BotBrain brain) {
        this.bot = bot;
        this.nav = nav;
        this.brain = brain;
    }

    void reset() {
        crafting.reset();
        draining=null;
        honey=null;
        if (open) Clicks.close(bot);
        returnDevice();
        open = false;
        wait = 0;
        tries = dockChecks = 0;
        dock = null;
        turtle = null;
        drawerApproach = null;
    }

    /** "minecraft:iron_ingot" or "#c:ingots"; null for a bad id. */
    @Nullable
    static Predicate<ItemStack> parse(String spec) {
        boolean tag = spec.startsWith("#");
        ResourceLocation id = ResourceLocation.tryParse(tag ? spec.substring(1) : spec);
        if (id == null) return null;
        if (tag) {
            TagKey<Item> key = TagKey.create(Registries.ITEM, id);
            return s -> s.is(key);
        }
        Item item = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
        return item == null ? null : s -> s.is(item);
    }

    void tick(Order o) {
        boolean in = o.type == Order.Type.DEPOSIT;
        Predicate<ItemStack> which = o.blocks != null ? parse(o.blocks) : in ? s -> Packs.isGoods(bot, s) : s -> true;
        if (brain.delivering(o)) which = which.and(RecipeSupplies::plain);
        if (o.automatic) which = stack -> bot.record.routes.matches(bot, o, stack);
        boolean install = o.type == Order.Type.INSTALL_PATTERN;
        if (o.type == Order.Type.ENCODE || o.type == Order.Type.ME_FLUID || install) which = s -> false;
        if (which == null) {
            brain.finish(Component.translatable("autisnautics_npc.msg.unknown_block", o.blocks), true);
            return;
        }
        if (o.supply) which = which.and(s -> (RecipeSupplies.plain(s) || o.resume != null && o.resume.type == Order.Type.CRAFT
                && RecipeSupplies.wornTool(s) && InventoryHelper.usable(bot, s)) && !device(s)
            && bot.record.supplies.permitsSupply(bot, o, s));
        if (o.ender) {
            ender(o,which,in);
            return;
        }
        if (o.handheld) {
            handheld(o, which, in);
            return;
        }
        if (!Protection.canUse(bot, o.pos)) {
            brain.finish(Component.translatable("autisnautics_npc.msg.container_claimed", o.pos.toShortString()), true);
            return;
        }
        if(honey!=null) {
            if(!which.test(BuiltInRegistries.ITEM.get(ResourceLocation.parse("create:honey_bucket")).getDefaultInstance())) {
                brain.finish(Component.literal("My honey supply changed."),true);
                return;
            }
            var result=honey.tick(bot,nav);
            if(result==HoneyHarvest.Result.WAIT) return;
            honey=null;
            if(result==HoneyHarvest.Result.FAILED) brain.finish(Component.literal("I need a reachable full hive with campfire smoke."),true);
            return;
        }
        if (bot.level().isLoaded(o.pos)) {
            if (turtle!=null && (turtle.isRemoved() || bot.level().getBlockEntity(o.pos)!=turtle)) {
                brain.finish(Component.literal("The turtle moved or was replaced. I stopped the transfer."),true);
                return;
            }
            if (turtle==null && StoragePort.turtle(BuiltInRegistries.BLOCK.getKey(bot.level().getBlockState(o.pos).getBlock())))
                turtle=bot.level().getBlockEntity(o.pos);
        }
        if (o.face != null && bot.level().isLoaded(o.pos)
                && !o.face.equals(CableFace.find(bot.level(), o.pos, o.face.side(),o.remoteProvider!=null))) {
            brain.finish(Component.literal("The selected ME cable part is missing or changed."), true);
            return;
        }
        if (open && bot.containerMenu == bot.inventoryMenu) open = false; // closed by walking off, a fight, the block breaking
        if (!open) {
            if (nav.shortcut(o.pos)) return;
            if (in && o.progress == 0 && drawerApproach == null && bot.level().isLoaded(o.pos))
                drawerApproach = StoragePort.drawerFront(bot, o.pos);
            if (drawerApproach != null) {
                Navigator.State state = nav.moveTo(drawerApproach, o.pos.asLong());
                if (state == Navigator.State.FAILED) {
                    brain.finish(Component.translatable("autisnautics_npc.msg.cant_reach", o.pos.toShortString()), true);
                    return;
                }
                if (state != Navigator.State.ARRIVED) {
                    nav.tick();
                    return;
                }
                drawerApproach = null;
            }
            if (o.face == null && !bot.canInteractWithBlock(o.pos, -0.5)) {
                Navigator.State s = nav.moveTo(Target.near(Vec3.atCenterOf(o.pos), 3.5), o.pos.asLong());
                if (s == Navigator.State.FAILED || s == Navigator.State.ARRIVED && !bot.canInteractWithBlock(o.pos, 0.5)) {
                    brain.finish(Component.translatable("autisnautics_npc.msg.cant_reach", o.pos.toShortString()), true);
                    return;
                }
                if (s != Navigator.State.ARRIVED) {
                    nav.tick();
                    return;
                }
            }
            if (o.face != null && (!bot.canInteractWithBlock(o.pos, -0.5) || StoragePort.side(bot, o.pos) != o.face.side())) {
                var side = o.face.side();
                var feet = o.pos.relative(side, 2);
                if (side.getAxis().isVertical()) feet = feet.below();
                var state = nav.moveTo(Target.feet(Vec3.atBottomCenterOf(feet), 0.6), feet.asLong());
                if (state == Navigator.State.FAILED || state == Navigator.State.ARRIVED) {
                    brain.finish(Component.literal("I can't reach the selected ME cable face."), true);
                    return;
                }
                nav.tick();
                return;
            }
            nav.stop();
            if (--wait > 0) return;
            if (install && o.remoteProvider==null && (!bot.level().isLoaded(o.pos) || !BuiltInRegistries.BLOCK.getKey(
                    bot.level().getBlockState(o.pos).getBlock()).toString().equals("ae2:pattern_provider"))) {
                finishCraft("I need an ME Pattern Provider block.", true);
                return;
            }
            if (!install && !o.meBucket && o.type != Order.Type.ME_FLUID && !o.meCraft && bot.level().isLoaded(o.pos) && StoragePort.supports(bot, o.pos)) {
                int left = o.count > 0 ? o.count - o.progress : Integer.MAX_VALUE;
                if (left>0 && !readyAtDock(o)) return;
                if(draining!=null) {
                    int result=draining.collect(bot);
                    if(result==0) { wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3); return; }
                    draining=null;
                    if(result<0) {
                        brain.finish(Component.literal("I couldn't collect the bottle from the drain."),true);
                        return;
                    }
                    var tank=BucketPort.accessibleTank(bot,o.pos);
                    if(tank==null || tank.getFluidInTank(0).getAmount()<=drainStock) {
                        brain.finish(Component.literal("The drain lost fluid. Check the connected pipes."),true);
                        return;
                    }
                }
                boolean measuredDrain=!in && left==1 && o.supply && o.batchFluid>0
                    && BuiltInRegistries.BLOCK.getKey(bot.level().getBlockState(o.pos).getBlock()).toString().equals("create:item_drain");
                int moved = measuredDrain ? 0 : StoragePort.transfer(bot, o.pos, which, in, left);
                if (moved==0 && !in && left==1 && o.supply && o.batchFluid>0) {
                    int amount=BucketPort.drawBatch(bot,o,which);
                    if (amount>0) {
                        brain.finish(Component.literal("Drew "+amount+" mB into my jerrycan."),false);
                        return;
                    }
                }
                if(measuredDrain) {
                    var tank=BucketPort.accessibleTank(bot,o.pos);
                    if(tank!=null && tank.getTanks()==1) {
                        drainStock=tank.getFluidInTank(0).getAmount();
                        var fetch=new java.util.ArrayList<Order>(1);
                        draining=CreateProcessing.supplyDrain(bot,o,which,fetch);
                        if(!fetch.isEmpty()) {
                            brain.accept(fetch.getFirst());
                            return;
                        }
                    }
                    if(draining!=null) { wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3); return; }
                    if(o.batchFluid<=250 && "create:honey_bucket".equals(o.blocks)
                            && tank!=null && tank.getTanks()==1 && tank.getFluidInTank(0).isEmpty()
                            && CreateProcessing.empty(bot,o.pos,dev.autisnautics.npc.craft.RecipeBook.Station.DRAIN)
                            && bot.getInventory().countItem(net.minecraft.world.item.Items.HONEY_BOTTLE)==0
                            && (bot.getInventory().countItem(net.minecraft.world.item.Items.GLASS_BOTTLE)>0
                                || Packs.contents(bot).stream().anyMatch(s->s.is(net.minecraft.world.item.Items.GLASS_BOTTLE)))
                            && Packs.contents(bot).stream().noneMatch(s->s.is(net.minecraft.world.item.Items.HONEY_BOTTLE))
                            && CreateProcessing.canCarryHoney(bot,o.batchFluid)
                            && o.toolAttempts++==0) {
                        honey=new HoneyHarvest(o.pos,8);
                        return;
                    }
                    moved=StoragePort.transfer(bot,o.pos,which,false,left);
                }
                o.progress += moved;
                if (moved > 0) { wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3); return; }
                if (o.supply && left>0) {
                    var buckets = BucketPort.missingBuckets(bot,o,which,left);
                    if (buckets!=null) { brain.accept(buckets); return; }
                }
                String key = in ? "deposited" : "withdrew";
                if (o.progress == 0) key = in ? "container_full" : "withdrew_none";
                brain.finish(Component.translatable("autisnautics_npc.msg." + key, o.progress, o.pos.toShortString()), o.progress == 0);
                return;
            }
            if (tries++ > 3 || !bot.level().isLoaded(o.pos) || bot.level().getBlockState(o.pos).isAir()) {
                Component name = bot.level().isLoaded(o.pos) ? bot.level().getBlockState(o.pos).getBlock().getName() : Component.literal("unloaded");
                brain.finish(Component.translatable("autisnautics_npc.msg.cant_open", name), true);
                return;
            }
            open = Clicks.open(bot, o.pos) && (install ? PatternEncoder.provider(bot.containerMenu,o.remoteProvider!=null) : hasStorage(bot.containerMenu));
            if (!open) Clicks.close(bot);
            wait = open ? 4 : 10;
            return;
        }
        if (--wait > 0) return;
        wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3);
        if (o.type == Order.Type.ME_FLUID) {
            var fluid = BuiltInRegistries.FLUID.get(ResourceLocation.parse(o.blocks));
            if (fluid == net.minecraft.world.level.material.Fluids.EMPTY || !MeTerminals.supports(bot.containerMenu)) {
                finishCraft("I need a valid fluid and an active ME terminal.", true);
                return;
            }
            submission(o, crafting.requestFluid(bot, fluid, o.count));
            return;
        }
        if (install) {
            String error = PatternEncoder.install(bot, o.blocks,o.remoteProvider);
            finishCraft(error == null ? "Installed " + o.blocks + "." : error, error != null);
            return;
        }
        if (o.type == Order.Type.ENCODE) {
            String error = PatternEncoder.encode(bot, o.blocks);
            finishCraft(error == null ? "Encoded " + o.blocks + "." : error, error != null);
            return;
        }
        int left = o.count > 0 ? o.count - o.progress : Integer.MAX_VALUE;
        if (o.meCraft) {
            craft(o, left);
            return;
        }
        if (o.meBucket && !MeTerminals.supports(bot.containerMenu)) {
            finishCraft("I need an ME terminal for fluid transfers.",true);
            return;
        }
        int moved = left <= 0 ? 0 : MeTerminals.supports(bot.containerMenu)
            ? terminalTransfer(o,in,which,left) : in ? putOne(which, left) : takeOne(which, left);
        if (moved==0 && requestBuckets(o,which,left)) return;
        o.progress += moved;
        if (moved > 0) return;
        boolean done = left <= 0 || in && Clicks.find(bot, bot.containerMenu, which) == null
            && Packs.contents(bot).stream().noneMatch(which);
        Clicks.close(bot);
        open = false;
        String key = in ? done ? "deposited" : "container_full" : o.progress > 0 || done ? "withdrew" : "withdrew_none";
        brain.finish(Component.translatable("autisnautics_npc.msg." + key, o.progress, o.pos.toShortString()),
            key.equals("container_full") || key.equals("withdrew_none"));
    }

    private boolean readyAtDock(Order o) {
        String id = BuiltInRegistries.BLOCK.getKey(bot.level().getBlockState(o.pos).getBlock()).toString();
        boolean fluid = id.equals("create:portable_fluid_interface");
        if (!fluid && !id.equals("create:portable_storage_interface")) return true;
        // Create publishes a new handler per connection. Do not finish a partial transfer
        // on another vehicle, including after an interrupted order loses its handler.
        Object port = null;
        if (dev.autisnautics.npc.compat.Contraptions.docked(bot.level(),o.pos)) {
            port = fluid ? BucketPort.accessibleTank(bot,o.pos)
                    : bot.level().getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                            o.pos,StoragePort.side(bot,o.pos));
        }
        if (o.progress>0 && (dock==null || port!=dock)) {
            String unit = fluid ? "bucket" : "item";
            brain.finish(Component.literal("Dock changed after transferring "+o.progress+" "+unit+(o.progress==1 ? "." : "s.")),true);
            return false;
        }
        if (port==null) {
            if (++dockChecks <= 25) wait = 4;
            else brain.finish(Component.literal("No storage docked at "+o.pos.toShortString()+"."),true);
            return false;
        }
        dock = port;
        return true;
    }

    private boolean requestBuckets(Order o,Predicate<ItemStack> filter,int left) {
        if (!o.supply || !MeTerminals.supports(bot.containerMenu)) return false;
        if (left==1 && o.batchFluid>0 && o.resume!=null && o.resume.type==Order.Type.CRAFT) {
            var filled=BuiltInRegistries.ITEM.get(ResourceLocation.parse(o.blocks)).getDefaultInstance();
            int drawn=filter.test(filled) ? MeTerminals.drawBatch(bot,filled,o.batchFluid) : 0;
            if (drawn>0) {
                finishCraft("Drew "+drawn+" mB into my jerrycan.",false);
                return true;
            }
        }
        var buckets = BucketPort.missingBuckets(bot,o,filter,left);
        if (buckets==null) return false;
        brain.accept(buckets);
        return true;
    }

    private void ender(Order o,Predicate<ItemStack> filter,boolean deposit) {
        nav.stop();
        if (!open) {
            // Curios may publish a newly equipped ring on the next equipment tick.
            if (!dev.autisnautics.npc.compat.EnderRing.available(bot) && tries++<5) return;
            if (!dev.autisnautics.npc.compat.EnderRing.open(bot)) {
                brain.finish(Component.literal("I need Ender Ring access to my Ender Chest."),true);
                return;
            }
            handheldMenu = bot.containerMenu;
            open = true;
            wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3);
            return;
        }
        if (bot.containerMenu!=handheldMenu || !handheldMenu.stillValid(bot)
                || !dev.autisnautics.npc.compat.EnderRing.available(bot)) {
            finishCraft("Ender Chest access changed. Transfer stopped.",true);
            return;
        }
        if (--wait>0) return;
        wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3);
        int left = o.automatic ? Integer.MAX_VALUE : o.count-o.progress;
        int moved = left<=0 ? 0 : deposit ? putOne(filter,left) : takeOne(filter,left);
        o.progress += moved;
        if (moved>0 && (o.automatic || o.progress<o.count)) return;
        finishCraft((deposit ? "Stored " : "Retrieved ")+o.progress+" "+o.blocks+" via my Ender Chest.",
            o.automatic ? o.progress==0 : o.progress<o.count);
    }

    private int terminalTransfer(Order o,boolean deposit,Predicate<ItemStack> filter,int left) {
        int moved = o.meBucket ? 0 : MeTerminals.transfer(bot,deposit,filter,left);
        if (moved!=0 || !(o.meBucket || o.supply) || o.blocks==null || o.blocks.startsWith("#")) return moved;
        var filled = BuiltInRegistries.ITEM.get(ResourceLocation.parse(o.blocks)).getDefaultInstance();
        return filter.test(filled) ? MeTerminals.exchange(bot,deposit,filled) : 0;
    }

    private static boolean device(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return id.getNamespace().equals("ae2") && (id.getPath().equals("wireless_terminal")
            || id.getPath().equals("wireless_crafting_terminal") || id.getPath().startsWith("portable_item_cell_")
            || id.getPath().startsWith("portable_fluid_cell_"));
    }

    private static boolean wireless(ItemStack stack) {
        return device(stack) && BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath().startsWith("wireless");
    }

    private boolean eligible(ItemStack stack, Order order) {
        if (order.automatic || order.supply) return wireless(stack) && MeTerminals.linkedTo(bot, stack, order.pos);
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        boolean fluidCell = id.getNamespace().equals("ae2") && id.getPath().startsWith("portable_fluid_cell_");
        if (order.meBucket) return wireless(stack) || fluidCell;
        return order.meCraft ? wireless(stack) : device(stack) && !fluidCell;
    }

    private int carried(Order order) {
        var inv = bot.getInventory();
        int cell = -1;
        for (int i = 0; i < inv.items.size(); i++) {
            var stack = inv.getItem(i);
            if (!eligible(stack, order)) continue;
            if (wireless(stack)) return i;
            cell = i;
        }
        return cell;
    }

    /** Do not switch networks after a failed open. Only borrow when no carried device fits. */
    private int locateDevice(Order order) {
        int slot = carried(order);
        if (slot >= 0) return slot;
        var inv = bot.getInventory();
        if (!net.neoforged.fml.ModList.get().isLoaded("ae2")) return -1;
        var accessories = Wearables.slots(bot);
        var packed = Packs.contents(bot);
        for (boolean network : new boolean[]{true, false}) {
            if (!network && (order.meCraft || order.automatic || order.supply)) break;
            for (var source : accessories) {
                var s = source.get();
                if (!eligible(s, order) || wireless(s) != network || !source.removable()) continue;
                if (!Packs.freeOneSlot(bot)) return -1;
                var copy = s.copy();
                source.set(ItemStack.EMPTY);
                if (!source.get().isEmpty()) return -1;
                worn = source;
                borrowed = copy;
                int free = inv.getFreeSlot();
                inv.setItem(free, copy);
                inv.setChanged();
                return free;
            }
            for (var s : packed) {
                if (!eligible(s, order) || wireless(s) != network) continue;
                if (Packs.retrieve(bot, s, 1) != 1) return -1;
                slot = carried(order);
                if (slot >= 0) borrowed = inv.getItem(slot);
                return slot;
            }
        }
        return -1;
    }

    /** Only return the very stack borrowed. A replaced or moved device stays with the player. */
    private void returnDevice() {
        handheldMenu = null;
        openedDevice = ItemStack.EMPTY;
        var device = borrowed;
        var source = worn;
        borrowed = ItemStack.EMPTY;
        worn = null;
        if (device.isEmpty()) return;
        var inv = bot.getInventory();
        for (int i = 0; i < inv.items.size(); i++) {
            if (inv.getItem(i) != device) continue;
            if (source == null) Packs.stow(bot, s -> s == device);
            else if (source.get().isEmpty() && source.fits(device)) {
                source.set(device.copy());
                if (!source.get().isEmpty()) inv.setItem(i, ItemStack.EMPTY);
            }
            inv.setChanged();
            return;
        }
    }

    private void handheld(Order o, Predicate<ItemStack> filter, boolean deposit) {
        if (--wait > 0) return;
        if (!open) {
            nav.stop();
            Clicks.close(bot);
            int slot = locateDevice(o);
            if (slot >= 0) {
                InventoryHelper.select(bot, slot);
                bot.gameMode.useItem(bot, bot.serverLevel(), bot.getMainHandItem(), net.minecraft.world.InteractionHand.MAIN_HAND);
                if (MeTerminals.supports(bot.containerMenu)) {
                    handheldMenu = bot.containerMenu;
                    openedDevice = bot.getMainHandItem();
                    open = true;
                    wait = 5;
                    return;
                }
                Clicks.close(bot);
            }
            returnDevice();
            if (o.automatic) {
                brain.finish(Component.literal("No usable wireless terminal linked to " + o.pos.toShortString() + "."), true);
                return;
            }
            brain.finish(Component.literal(o.meBucket ? "I need a charged wireless terminal or portable fluid cell."
                : o.meCraft ? "I need a charged, connected wireless terminal."
                : "I need a charged, connected wireless terminal or portable item cell."), true);
            return;
        }
        if (bot.containerMenu != handheldMenu || bot.getMainHandItem() != openedDevice || !eligible(openedDevice, o)) {
            finishCraft("The handheld terminal changed. Transfer stopped.", true);
            return;
        }
        int left = o.automatic ? Integer.MAX_VALUE : o.count - o.progress;
        if (o.meCraft) {
            craft(o, left);
            return;
        }
        int moved = left > 0 && device(bot.getMainHandItem())
            ? terminalTransfer(o,deposit,filter.and(s -> !device(s)),left) : 0;
        if (moved==0 && requestBuckets(o,filter,left)) return;
        o.progress += moved;
        if (moved > 0 && (o.automatic || o.progress < o.count)) { wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3); return; }
        Clicks.close(bot);
        open = false;
        returnDevice();
        if (o.automatic) {
            brain.finish(Component.literal("Deposited " + o.progress + " " + o.blocks + " via wireless terminal."), o.progress == 0);
            return;
        }
        brain.finish(Component.literal("Transferred " + o.progress + " of " + o.count + " " + o.blocks + "."), o.progress < o.count);
    }

    private void craft(Order o, int left) {
        wait=bot.brain.practice.work().choose(CLICK_EVERY,1,3);
        ItemStack product = BuiltInRegistries.ITEM.get(ResourceLocation.parse(o.blocks)).getDefaultInstance();
        if (o.supply && (!bot.record.supplies.permitsSupply(bot, o, product) || device(product) || !RecipeSupplies.plain(product))) {
            finishCraft("The crafting supply rule changed or the item is not a plain ingredient.", true);
            return;
        }
        if (!MeTerminals.supports(bot.containerMenu) || !bot.containerMenu.stillValid(bot)
                || product.isEmpty() || o.handheld && !device(bot.getMainHandItem())) {
            finishCraft("I need an active ME terminal.", true);
            return;
        }
        if (left <= 0) {
            finishCraft("Collected " + o.progress + " " + o.blocks + ".", false);
            return;
        }
        var inv = bot.getInventory();
        if (inv.getFreeSlot() < 0 && inv.getSlotWithRemainingSpace(product) < 0 && !Packs.freeOneSlot(bot)) {
            finishCraft("I need inventory space for " + o.blocks + ".", true);
            return;
        }
        int moved = MeTerminals.transfer(bot, false, s -> ItemStack.isSameItemSameComponents(s, product), left);
        if (moved > 0) {
            crafting.reset();
            o.progress += moved;
            return;
        }
        if (o.meSubmitted) {
            if (bot.level().getGameTime() >= o.meTimeout)
                finishCraft("Still waiting on AE2. Check the crafting monitor. I won't resubmit.", true);
            else wait = 10;
            return;
        }
        submission(o, crafting.request(bot, product, left));
    }

    private void submission(Order o, dev.autisnautics.npc.compat.MeCrafting.State state) {
        switch (state) {
            case PLANNING -> { }
            case SUBMITTED -> {
                if (o.type == Order.Type.ME_FLUID) {
                    finishCraft("AE2 accepted the job for " + o.count + " mB of " + o.blocks + ". Check the crafting monitor.", false);
                    return;
                }
                crafting.reset();
                o.meSubmitted = true;
                o.meTimeout = bot.level().getGameTime() + 6000;
            }
            case DISCONNECTED -> finishCraft("The terminal has no active crafting network.", true);
            case NO_PATTERN -> finishCraft("No AE2 pattern for " + o.blocks + ".", true);
            case MISSING -> finishCraft("AE2 is missing ingredients for " + o.blocks + ".", true);
            case BUSY -> finishCraft("AE2 rejected the job. Check the crafting CPUs and ingredients.", true);
            case FAILED -> finishCraft("The AE2 crafting calculation failed or timed out.", true);
        }
    }

    private void finishCraft(String message, boolean failed) {
        reset();
        brain.finish(Component.literal(message), failed);
    }

    private boolean hasStorage(AbstractContainerMenu menu) {
        if (Tackle.angling(menu)) return false;
        if (MeTerminals.supports(menu)) return true;
        if (menu.getClass().getName().startsWith("appeng.")) return false; // configuration/ghost slots
        for (Slot s : menu.slots) if (!Clicks.own(bot, s)) return true;
        return false;
    }

    // Aquaculture puts the rod and its four editing slots before the 4x4 grid.
    // Its quick-move boundary is 16, so the last five grid slots are misclassified.
    private boolean cargoSlot(AbstractContainerMenu menu, Slot slot) {
        if (Clicks.own(bot,slot)) return false;
        return !Tackle.menu(menu) || slot.index==0 || slot.index>=5 && slot.index<21;
    }

    private static boolean printer(AbstractContainerMenu menu) {
        return menu.getClass().getName().equals("dan200.computercraft.shared.peripheral.printer.PrinterMenu");
    }

    // DiskDriveMenu exposes an unrestricted slot. Ask the same media providers as the drive.
    private static boolean media(ItemStack stack) {
        try {
            var api=Class.forName("dan200.computercraft.shared.platform.PlatformHelper");
            var platform=api.getMethod("get").invoke(null);
            return api.getMethod("getMedia",ItemStack.class).invoke(platform,stack.copy())!=null;
        } catch(ReflectiveOperationException | LinkageError e) {
            return false;
        }
    }

    private int putOne(Predicate<ItemStack> which, int left) {
        if(bot.containerMenu.getClass().getName().equals("dan200.computercraft.shared.peripheral.diskdrive.DiskDriveMenu")) {
            if(bot.containerMenu.getSlot(0).hasItem()) return 0;
            which=which.and(Hauler::media);
            left=Math.min(left,1);
        }
        int moved = putCarried(which, left);
        if (moved > 0) return moved;
        // Check the destination before unpacking. Never recursively unpack rejected cargo.
        for (var packed : Packs.contents(bot)) {
            if (!which.test(packed) || Packs.isPack(packed)) continue;
            var sample = packed.copyWithCount(1);
            for (Slot to : bot.containerMenu.slots) {
                if (!cargoSlot(bot.containerMenu,to) || !to.mayPlace(sample)) continue;
                if (to.hasItem() && !ItemStack.isSameItemSameComponents(to.getItem(), sample)) continue;
                int space = to.getMaxStackSize(sample) - to.getItem().getCount();
                if (space <= 0) continue;
                int fetched = Packs.retrieve(bot, sample, Math.min(space, left));
                if (fetched > 0) return putCarried(s -> ItemStack.isSameItemSameComponents(s, sample), fetched);
                break;
            }
        }
        return 0;
    }

    private int putCarried(Predicate<ItemStack> which, int left) {
        AbstractContainerMenu menu = bot.containerMenu;
        for (Slot s : menu.slots) {
            if (!Clicks.own(bot, s) || !s.hasItem() || !which.test(s.getItem())) continue;
            int moved;
            if (!printer(menu) && !Tackle.menu(menu) && s.getItem().getCount() <= left) {
                moved = Clicks.shift(bot, menu, s);
            } else {
                moved = 0;
                for (Slot to : menu.slots) {
                    if (!cargoSlot(menu,to) || !to.mayPlace(s.getItem())) continue;
                    if (to.hasItem() && !ItemStack.isSameItemSameComponents(to.getItem(), s.getItem())) continue;
                    int space = to.getMaxStackSize(s.getItem()) - to.getItem().getCount();
                    if (space <= 0) continue;
                    moved = Clicks.move(bot, menu, s, to, Math.min(space, left));
                    if (moved > 0) break;
                }
            }
            if (moved > 0) return moved;
        }
        return 0;
    }

    private int takeOne(Predicate<ItemStack> which, int left) {
        AbstractContainerMenu menu = bot.containerMenu;
        // Create refills a compartment's visible slot during quick-move. Bound each pickup
        // to one stack so a second stack cannot follow it past the order limit.
        // CC printers keep ink in slot 0 and source paper in 1..6. Only empty the output tray by default.
        int firstOutput=0;
        if(bot.record.order.blocks==null) {
            if(printer(menu)) firstOutput=7;
            if(menu.getClass().getName().equals("umpaz.brewinandchewin.common.block.entity.container.KegMenu"))
                firstOutput=5; // reserve the four fermentation inputs and the serving container
        }
        boolean toolbox = menu.getClass().getName().equals("com.simibubi.create.content.equipment.toolbox.ToolboxMenu");
        for (Slot s : menu.slots) {
            if (s.index<firstOutput) continue;
            if (!cargoSlot(menu,s) || !s.hasItem() || !which.test(s.getItem()) || !s.mayPickup(bot)) continue;
            if (Packs.room(bot.getInventory(), s.getItem()) == 0 && !Packs.freeOneSlot(bot)) continue;
            int moved;
            if (!toolbox && !Tackle.menu(menu) && s.getItem().getCount() <= left) {
                moved = Clicks.shift(bot, menu, s);
            } else {
                moved = 0;
                for (Slot to : menu.slots) {
                    if (!Clicks.own(bot, to) || !to.mayPlace(s.getItem())) continue;
                    if (to.hasItem() && !ItemStack.isSameItemSameComponents(to.getItem(), s.getItem())) continue;
                    int space = to.getMaxStackSize(s.getItem()) - to.getItem().getCount();
                    if (space <= 0) continue;
                    moved = Clicks.move(bot, menu, s, to, Math.min(space, left));
                    if (moved > 0) break;
                }
            }
            if (moved > 0) return moved;
        }
        return 0;
    }
}
