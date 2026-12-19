package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.bot.BotRecord;
import dev.autisnautics.npc.item.HireContractItem;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
        h.assertTrue(!HireContractItem.isFilled(owner.getMainHandItem()), "contract should be empty after placing");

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
}
