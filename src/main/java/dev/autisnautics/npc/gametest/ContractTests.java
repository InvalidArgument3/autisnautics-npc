package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.bot.BotRegistry;
import dev.autisnautics.npc.item.HireContractItem;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.UUID;

/**
 * GameTests for Hiring Contract packing, placing, creative mode, and dismiss confirmation.
 */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public class ContractTests {

    @GameTest(template = "arena", timeoutTicks = 60)
    public static void packAndPlace(GameTestHelper h) {
        h.setBlock(new BlockPos(1, 1, 1), Blocks.STONE);
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotManager m = BotManager.get();
        Vec3 pos = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 2, 1)));
        BotRecord r = m.hire(owner.getUUID(), owner.getGameProfile().getName(), "PackBot", h.getLevel(), pos, null, false);
        UUID botId = r.id;
        BotPlayer bot = r.entity;
        h.assertTrue(bot != null, "bot should be awake");
        h.assertTrue(bot.getTags().contains(BotRecord.BOT_PROPERTY), "bot should carry the autisnautics_npc:bot tag");
        bot.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
        bot.getEnderChestInventory().setItem(7,new ItemStack(Items.EMERALD,11));
        boolean antique = net.neoforged.fml.ModList.get().isLoaded("enigmaticlegacyplus");
        if (antique) {
            var bag = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("enigmaticlegacyplus:antique_bag"));
            bot.getInventory().setItem(3,new ItemStack(bag));
            bot.getInventory().setItem(4,new ItemStack(Items.BOOK,7));
            h.assertTrue(dev.autisnautics.npc.compat.Packs.stow(bot,s -> s.is(Items.BOOK))==7,"pack books");
        }
        boolean toolbox = net.neoforged.fml.ModList.get().isLoaded("immersiveengineering");
        if (toolbox) {
            var box = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.parse("immersiveengineering:toolbox"));
            bot.getInventory().setItem(1,new ItemStack(box));
            bot.getInventory().setItem(2,new ItemStack(Items.IRON_PICKAXE));
            h.assertTrue(dev.autisnautics.npc.compat.Packs.stow(bot,s -> s.is(Items.IRON_PICKAXE))==1,"pack pick");
        }

        ItemStack contract = new ItemStack(NpcMod.HIRE_CONTRACT.get());
        owner.setItemInHand(InteractionHand.MAIN_HAND, contract);
        bot.interact(owner, InteractionHand.MAIN_HAND);

        ItemStack held = owner.getMainHandItem();
        h.assertTrue(HireContractItem.isFilled(held), "contract should be filled after packing");
        h.assertTrue(m.byId(botId) == null, "bot should be removed from manager");
        h.assertTrue(bot.isRemoved(), "bot entity should be removed");

        BlockPos placeBlock = h.absolutePos(new BlockPos(1, 1, 1));
        owner.moveTo(placeBlock.getX() + 0.5, placeBlock.getY() + 2.0, placeBlock.getZ() + 0.5, 0f, 90f);
        InteractionResultHolder<ItemStack> res = held.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(res.getResult().consumesAction(), "placing filled contract should succeed");
        h.assertTrue(owner.getMainHandItem().isEmpty(), "contract should be consumed after placing");

        BotRecord restored = m.byId(botId);
        h.assertTrue(restored != null, "bot should be restored with same UUID");
        h.assertTrue("PackBot".equals(restored.name), "bot name should be restored");
        h.assertTrue(owner.getUUID().equals(restored.owner), "bot owner should be restored");
        h.assertTrue(restored.entity != null, "restored bot should be awake");
        ItemStack restoredItem = restored.entity.getInventory().getItem(0);
        h.assertTrue(restoredItem.is(Items.DIAMOND) && restoredItem.getCount() == 3, "bot inventory should be restored");
        var ender = restored.entity.getEnderChestInventory().getItem(7);
        h.assertTrue(ender.is(Items.EMERALD) && ender.getCount()==11,"personal Ender Chest lost");
        if (antique) h.assertTrue(dev.autisnautics.npc.compat.Packs.fetch(restored.entity,s -> s.is(Items.BOOK),8)==7
            && restored.entity.getInventory().countItem(Items.BOOK)==7,"antique book inventory lost");
        if (toolbox) h.assertTrue(dev.autisnautics.npc.compat.Packs.fetch(restored.entity,s -> s.is(Items.IRON_PICKAXE),1)==1
            && restored.entity.getInventory().countItem(Items.IRON_PICKAXE)==1,"toolbox contents lost");

        m.dismiss(restored);
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void nonOwnerPackRefused(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        ServerPlayer other = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotManager m = BotManager.get();
        Vec3 pos = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 2, 1)));
        BotRecord r = m.hire(owner.getUUID(), owner.getGameProfile().getName(), "OwnedBot", h.getLevel(), pos, null, false);

        other.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NpcMod.HIRE_CONTRACT.get()));
        r.entity.interact(other, InteractionHand.MAIN_HAND);

        h.assertTrue(!HireContractItem.isFilled(other.getMainHandItem()), "non-owner should not pack bot");
        h.assertTrue(m.byId(r.id) != null, "bot should still exist");

        m.dismiss(r);
        ChunkAndPlanningGameTests.releaseOwners(owner,other);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void nonOwnerPlaceRefused(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        ServerPlayer other = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotManager m = BotManager.get();
        Vec3 pos = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 2, 1)));
        BotRecord r = m.hire(owner.getUUID(), owner.getGameProfile().getName(), "LockedBot", h.getLevel(), pos, null, false);
        UUID botId = r.id;
        ItemStack filled = HireContractItem.createFilled(m.packageBot(r));

        other.setItemInHand(InteractionHand.MAIN_HAND, filled);
        InteractionResultHolder<ItemStack> res = filled.use(h.getLevel(), other, InteractionHand.MAIN_HAND);
        h.assertTrue(!res.getResult().consumesAction(), "non-owner should not place bot");
        h.assertTrue(m.byId(botId) == null, "bot should not be unpacked");

        ChunkAndPlanningGameTests.releaseOwners(owner,other);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void creativeHireDoesNotConsume(GameTestHelper h) {
        ServerPlayer creative = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        creative.setGameMode(GameType.CREATIVE);
        BotManager m = BotManager.get();
        int before = m.botsOf(creative.getUUID()).size();

        ItemStack contract = new ItemStack(NpcMod.HIRE_CONTRACT.get(), 1);
        creative.setItemInHand(InteractionHand.MAIN_HAND, contract);
        contract.use(h.getLevel(), creative, InteractionHand.MAIN_HAND);

        h.assertTrue(creative.getMainHandItem().getCount() == 1, "creative hire should not consume contract");
        h.assertTrue(m.botsOf(creative.getUUID()).size() == before + 1, "bot should be hired");

        for (BotRecord r : m.botsOf(creative.getUUID())) m.dismiss(r);
        ChunkAndPlanningGameTests.releaseOwners(creative);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void dismissRequiresConfirm(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 1, 4);
        BotManager m = BotManager.get();
        Vec3 pos = Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(1, 2, 1)));
        BotRecord r = m.hire(owner.getUUID(), owner.getGameProfile().getName(), "ConfirmBot", h.getLevel(), pos, null, false);
        UUID botId = r.id;

        var server = h.getLevel().getServer();
        server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "npc dismiss ConfirmBot");
        h.assertTrue(m.byId(botId) != null, "dismiss without confirm should not dismiss");

        server.getCommands().performPrefixedCommand(owner.createCommandSourceStack(), "npc dismiss ConfirmBot confirm");
        h.assertTrue(m.byId(botId) == null, "dismiss with confirm should remove bot");
        boolean hasFilled = false;
        for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
            if (HireContractItem.isFilled(owner.getInventory().getItem(i))) {
                hasFilled = true;
                break;
            }
        }
        h.assertTrue(hasFilled, "owner should receive filled contract on dismiss confirm");
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    /**
     * One right-click on an NPC, as a real client sends it. The client sees only a remote player, gets PASS
     * from it and goes on to use the item in hand, so the server receives the use packet as well.
     */
    private static void rightClick(ServerPlayer player, BotPlayer bot) {
        var hand = InteractionHand.MAIN_HAND;
        player.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(
            bot, false, hand, new Vec3(0, 1, 0)));
        player.connection.handleInteract(ServerboundInteractPacket.createInteractionPacket(bot, false, hand));
        useItem(player);
    }

    private static void useItem(ServerPlayer player) {
        player.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0,
            player.getYRot(), player.getXRot()));
    }

    /** An owner looking at the floor two blocks from a fresh NPC. */
    private static BotRecord hireBeside(GameTestHelper h, ServerPlayer owner, String name) {
        owner.setGameMode(GameType.SURVIVAL); // creative keeps the stack size and hides the loss
        for (int x = 1; x <= 6; x++) h.setBlock(new BlockPos(x, 1, 4), Blocks.STONE);
        Vec3 stand = h.absoluteVec(new Vec3(4.5, 2, 4.5));
        owner.moveTo(stand.x, stand.y, stand.z, 90f, 40f);
        return BotManager.get().hire(owner.getUUID(), owner.getGameProfile().getName(), name, h.getLevel(),
            Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 2, 4))), null, false);
    }

    private static int filledContracts(ServerPlayer player) {
        int found = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (HireContractItem.isFilled(s)) found += s.getCount();
        }
        return found;
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void oneClickPacksWithoutPlacingAgain(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 2, 4);
        BotManager m = BotManager.get();
        BotRecord r = hireBeside(h, owner, "OneClick");
        owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NpcMod.HIRE_CONTRACT.get()));

        rightClick(owner, r.entity);

        h.assertTrue(HireContractItem.isFilled(owner.getMainHandItem()), "the same click placed the NPC again");
        h.assertTrue(m.byId(r.id) == null, "packed NPC came back from the same click");
        h.assertTrue(m.botsOf(owner.getUUID()).isEmpty(), "one click must not leave an NPC behind");

        // once the short block has run out, the next click places it
        for (int i = 0; i < 20; i++) owner.getCooldowns().tick();
        useItem(owner);
        h.assertTrue(m.byId(r.id) != null, "a later click should place the NPC");
        h.assertTrue(owner.getMainHandItem().isEmpty(), "placed contract should be consumed");
        h.assertTrue(filledContracts(owner) == 0, "no filled contract should remain after placing");

        // clicking again after the cooldown must not hire a brand new NPC
        for (int i = 0; i < 20; i++) owner.getCooldowns().tick();
        useItem(owner);
        h.assertTrue(m.botsOf(owner.getUUID()).size() == 1 && m.byId(r.id) != null,
            "clicking again after placing must not spawn a second NPC");

        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void packingFromAStackHiresNobody(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 2, 4);
        BotManager m = BotManager.get();
        BotRecord r = hireBeside(h, owner, "Stacked");
        owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NpcMod.HIRE_CONTRACT.get(), 3));

        rightClick(owner, r.entity);

        h.assertTrue(m.botsOf(owner.getUUID()).isEmpty(), "the same click hired a second NPC from the stack");
        h.assertTrue(owner.getMainHandItem().getCount() == 2 && !HireContractItem.isFilled(owner.getMainHandItem()),
            "two empty contracts should be left in hand");
        h.assertTrue(filledContracts(owner) == 1, "exactly one filled contract expected");

        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 40)
    public static void copiedContractUnpacksOnce(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 2, 4);
        BotManager m = BotManager.get();
        BotRecord r = hireBeside(h, owner, "Copied");
        r.entity.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
        ItemStack contract = HireContractItem.createFilled(m.packageBot(r));
        ItemStack copy = contract.copy();

        owner.setItemInHand(InteractionHand.MAIN_HAND, contract);
        contract.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        BotPlayer placed = m.byId(r.id).entity;

        // while the NPC is in the world
        owner.setItemInHand(InteractionHand.MAIN_HAND, copy);
        var again = copy.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(!again.getResult().consumesAction(), "second unpack of one contract should be refused");
        h.assertTrue(HireContractItem.isFilled(owner.getMainHandItem()), "a refused contract must be kept");
        h.assertTrue(m.botsOf(owner.getUUID()).size() == 1, "there must be exactly one NPC");
        h.assertTrue(!placed.isRemoved() && m.byId(r.id).entity == placed, "the placed NPC must be left alone");
        h.assertTrue(placed.getInventory().countItem(Items.DIAMOND) == 3, "the placed NPC lost or gained items");

        // after it has been packed again the old copy holds an outdated snapshot
        ItemStack current = HireContractItem.createFilled(m.packageBot(m.byId(r.id)));
        owner.setItemInHand(InteractionHand.MAIN_HAND, copy);
        var stale = copy.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(!stale.getResult().consumesAction(), "a used contract must stay used after repacking");
        h.assertTrue(HireContractItem.isFilled(owner.getMainHandItem()), "a refused contract must be kept");
        h.assertTrue(m.byId(r.id) == null, "a used contract must not restore the NPC");

        // or dismissed for good, which drops its items
        owner.setItemInHand(InteractionHand.MAIN_HAND, current);
        current.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(m.byId(r.id) != null, "the newest contract must still work");
        h.assertTrue(m.byId(r.id).entity.getInventory().countItem(Items.DIAMOND) == 3, "items lost over repacking");
        m.dismiss(m.byId(r.id));
        owner.setItemInHand(InteractionHand.MAIN_HAND, copy);
        copy.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(m.byId(r.id) == null, "a used contract must not revive a dismissed NPC");

        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    /** What a restart does: the contract and the registry both go through NBT. */
    @GameTest(template = "arena", timeoutTicks = 40)
    public static void contractSurvivesRestart(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 2, 4);
        BotManager m = BotManager.get();
        var lookup = h.getLevel().registryAccess();
        BotRecord r = hireBeside(h, owner, "Rebooted");
        r.entity.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
        ItemStack saved = ItemStack.parse(lookup,
            HireContractItem.createFilled(m.packageBot(r)).save(lookup)).orElseThrow();

        owner.setItemInHand(InteractionHand.MAIN_HAND, saved.copy());
        owner.getMainHandItem().use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(m.byId(r.id) != null, "a reloaded contract must still place its NPC");
        h.assertTrue(m.byId(r.id).entity.getInventory().countItem(Items.DIAMOND) == 3, "items lost over a reload");

        CompoundTag written = m.registry.save(new CompoundTag(), lookup);
        CompoundTag reread = BotRegistry.load(written, lookup).save(new CompoundTag(), lookup);
        h.assertTrue(!written.getList("spentContracts", Tag.TAG_INT_ARRAY).isEmpty(), "used contracts are not saved");
        h.assertTrue(written.getList("spentContracts", Tag.TAG_INT_ARRAY).size()
            == reread.getList("spentContracts", Tag.TAG_INT_ARRAY).size(), "used contracts are not loaded");

        // a contract made before this change carries no ticket and must keep working
        ItemStack fresh = HireContractItem.createFilled(m.packageBot(m.byId(r.id)));
        CompoundTag old = fresh.get(NpcMod.BOT_DATA.get()).copyTag();
        old.remove("Ticket");
        fresh.set(NpcMod.BOT_DATA.get(), CustomData.of(old));
        owner.setItemInHand(InteractionHand.MAIN_HAND, fresh);
        fresh.use(h.getLevel(), owner, InteractionHand.MAIN_HAND);
        h.assertTrue(m.byId(r.id) != null, "a contract without a ticket must still place its NPC");

        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }

    @GameTest(template = "arena", timeoutTicks = 60)
    public static void placeConsumesContractAndCannotSpawnAgain(GameTestHelper h) {
        ServerPlayer owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 2, 4);
        BotManager m = BotManager.get();

        // creative mode: packing and placing must consume the filled contract, not leave an empty one to hire again
        BotRecord creativeBot = hireBeside(h, owner, "CreativePack");
        UUID creativeId = creativeBot.id;
        owner.setGameMode(GameType.CREATIVE);
        owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(NpcMod.HIRE_CONTRACT.get()));
        rightClick(owner, creativeBot.entity);
        h.assertTrue(HireContractItem.isFilled(owner.getMainHandItem()), "creative pack should fill contract");
        h.assertTrue(m.byId(creativeId) == null, "creative pack should remove bot");

        for (int i = 0; i < 20; i++) owner.getCooldowns().tick();
        owner.gameMode.useItem(owner, h.getLevel(), owner.getMainHandItem(), InteractionHand.MAIN_HAND);
        h.assertTrue(m.byId(creativeId) != null, "creative place should restore bot");
        h.assertTrue(owner.getMainHandItem().isEmpty(), "creative place must consume filled contract");
        for (int i = 0; i < 20; i++) owner.getCooldowns().tick();
        owner.gameMode.useItem(owner, h.getLevel(), owner.getMainHandItem(), InteractionHand.MAIN_HAND);
        h.assertTrue(m.botsOf(owner.getUUID()).size() == 1, "creative second click must not hire a brand new NPC");

        // GUI Pack (DISMISS) with an empty hand must not mint an empty contract after placing
        BotPlayer live = m.byId(creativeId).entity;
        owner.setGameMode(GameType.SURVIVAL);
        owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        dev.autisnautics.npc.network.BotActionPayload.handle(
            new dev.autisnautics.npc.network.BotActionPayload(creativeId, dev.autisnautics.npc.network.BotActionPayload.Action.DISMISS), owner);
        dev.autisnautics.npc.network.BotActionPayload.handle(
            new dev.autisnautics.npc.network.BotActionPayload(creativeId, dev.autisnautics.npc.network.BotActionPayload.Action.DISMISS), owner);
        h.assertTrue(filledContracts(owner) == 1, "duplicate DISMISS must yield only one filled contract");
        int filledSlot = -1;
        for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
            if (HireContractItem.isFilled(owner.getInventory().getItem(i))) {
                filledSlot = i;
                break;
            }
        }
        h.assertTrue(filledSlot >= 0, "GUI Pack should place a filled contract in inventory");
        ItemStack guiFilled = owner.getInventory().removeItemNoUpdate(filledSlot);
        // also cover offhand placement consumption
        owner.setItemInHand(InteractionHand.OFF_HAND, guiFilled);
        owner.gameMode.useItem(owner, h.getLevel(), owner.getOffhandItem(), InteractionHand.OFF_HAND);
        h.assertTrue(m.byId(creativeId) != null, "offhand place should restore bot");
        h.assertTrue(owner.getOffhandItem().isEmpty(), "offhand place must consume filled contract");
        for (int i = 0; i < 20; i++) owner.getCooldowns().tick();
        owner.gameMode.useItem(owner, h.getLevel(), owner.getOffhandItem(), InteractionHand.OFF_HAND);
        h.assertTrue(m.botsOf(owner.getUUID()).size() == 1, "second offhand click must not spawn another NPC");
        h.assertTrue(live != m.byId(creativeId).entity, "re-placed bot should be a fresh entity for the same record id");

        m.dismiss(m.byId(creativeId));
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }
}
