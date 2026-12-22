package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotManager;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Wearables;
import io.wispforest.accessories.api.AccessoriesCapability;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

/**
 * Passes without doing anything unless Accessories is loaded. It adds an armor-shaped slot per body part that its own screen never
 * shows (the screen puts the real armor slot there), so nothing may be put into those on an NPC.
 */
@GameTestHolder(NpcMod.MODID)
@PrefixGameTestTemplate(false)
public class ArmorSlotTests {
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final List<Item> ARMOR = List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);

    @GameTest(template = "arena", timeoutTicks = 200)
    public static void shiftClickedSpareArmorStaysInInventory(GameTestHelper h) {
        if (absent(h)) return;
        var owner = owner(h);
        var bot = hire(h, owner, "SpareArmor", false);
        for (int i = 0; i < SLOTS.length; i++) {
            Item item = ARMOR.get(i);
            bot.getInventory().clearContent();
            owner.getInventory().clearContent();
            bot.setItemSlot(SLOTS[i], new ItemStack(item));
            owner.getInventory().setItem(9, new ItemStack(item));
            bot.openInventoryFor(owner);
            shiftClick(owner, owner.getInventory().getItem(9));
            owner.closeContainer();
            int bag = 0;
            for (ItemStack s : bot.getInventory().items) if (s.is(item)) bag += s.getCount();
            h.assertTrue(bag == 1, "spare " + item + " is not in the NPC inventory, worn in " + wornIn(bot, item));
            h.assertTrue(wornIn(bot, item).isEmpty(), item + " went into " + wornIn(bot, item));
            h.assertTrue(bot.getItemBySlot(SLOTS[i]).is(item), "worn " + item + " is gone");
            h.assertTrue(owner.getInventory().countItem(item) == 0, item + " was duplicated back to the owner");
            bot.setItemSlot(SLOTS[i], ItemStack.EMPTY);
        }
        finish(h, owner, bot);
    }

    @GameTest(template = "arena", timeoutTicks = 200)
    public static void autoEquippedArmorGoesOnTheBody(GameTestHelper h) {
        if (absent(h)) return;
        var owner = owner(h);
        var bot = hire(h, owner, "ArmorUp", true);
        for (int i = 0; i < SLOTS.length; i++) bot.getInventory().setItem(9 + i, new ItemStack(ARMOR.get(i)));
        Wearables.autoEquip(bot);
        for (int i = 0; i < SLOTS.length; i++)
            h.assertTrue(bot.getItemBySlot(SLOTS[i]).is(ARMOR.get(i)),
                ARMOR.get(i) + " not on the body, worn in " + wornIn(bot, ARMOR.get(i)));
        finish(h, owner, bot);
    }

    /** Worlds saved before the fix can hold armor in those slots. It must stay reachable. */
    @GameTest(template = "arena", timeoutTicks = 200)
    public static void armorAlreadyInAHiddenSlotCanBeTakenBack(GameTestHelper h) {
        if (absent(h)) return;
        var owner = owner(h);
        var bot = hire(h, owner, "Stranded", false);
        var hidden = AccessoriesCapability.get(bot).getContainers().get("accessories:head").getAccessories();
        hidden.setItem(0, new ItemStack(Items.DIAMOND_HELMET));
        bot.openInventoryFor(owner);
        var menu = owner.containerMenu;
        ItemStack shown = null;
        for (var slot : menu.slots) if (slot.getItem().is(Items.DIAMOND_HELMET)) shown = slot.getItem();
        h.assertTrue(shown != null, "the stranded helmet has no slot in the NPC inventory");
        shiftClick(owner, shown);
        h.assertTrue(owner.getInventory().countItem(Items.DIAMOND_HELMET) == 1, "helmet did not come back");
        h.assertTrue(hidden.getItem(0).isEmpty(), "helmet left a copy behind");
        bot.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        shiftClick(owner, owner.getInventory().items.stream().filter(s -> s.is(Items.DIAMOND_HELMET)).findFirst().orElseThrow());
        h.assertTrue(hidden.getItem(0).isEmpty(), "helmet went back into the hidden slot");
        h.assertTrue(bot.getInventory().countItem(Items.DIAMOND_HELMET) == 1, "helmet is not in the NPC inventory");
        owner.closeContainer();
        finish(h, owner, bot);
    }

    private static boolean absent(GameTestHelper h) {
        if (net.neoforged.fml.ModList.get().isLoaded("accessories")) return false;
        h.succeed();
        return true;
    }

    private static ServerPlayer owner(GameTestHelper h) {
        var owner = ChunkAndPlanningGameTests.mockOwner(h, 4, 2, 4);
        owner.setGameMode(GameType.SURVIVAL);
        for (int x = 1; x <= 6; x++) h.setBlock(new BlockPos(x, 1, 4), Blocks.STONE);
        return owner;
    }

    private static BotPlayer hire(GameTestHelper h, ServerPlayer owner, String name, boolean autoEquip) {
        var bot = BotManager.get().hire(owner.getUUID(), owner.getGameProfile().getName(), name, h.getLevel(),
            Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2, 2, 4))), null, true).entity;
        bot.record.autoEquip = autoEquip;
        return bot;
    }

    private static void shiftClick(ServerPlayer owner, ItemStack stack) {
        var menu = owner.containerMenu;
        for (var slot : menu.slots) if (slot.getItem() == stack) {
            owner.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, menu.getStateId(),
                slot.index, 0, ClickType.QUICK_MOVE, ItemStack.EMPTY, new Int2ObjectOpenHashMap<>()));
            return;
        }
        throw new IllegalStateException("no menu slot holds " + stack);
    }

    private static List<String> wornIn(BotPlayer bot, Item item) {
        return Wearables.slots(bot).stream().filter(s -> s.get().is(item)).map(Wearables.Slot::name).toList();
    }

    private static void finish(GameTestHelper h, ServerPlayer owner, BotPlayer bot) {
        BotManager.get().dismiss(BotManager.get().byId(bot.getUUID()));
        ChunkAndPlanningGameTests.releaseOwners(owner);
        h.succeed();
    }
}
