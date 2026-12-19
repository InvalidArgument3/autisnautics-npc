package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import java.util.List;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@PrefixGameTestTemplate(false)
public final class CreativeTabTests {
    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_creative")
    public static void creativeContentsAndSearch(GameTestHelper h) {
        CreativeModeTabs.tryRebuildTabContents(FeatureFlags.DEFAULT_FLAGS, true, h.getLevel().registryAccess());
        var tab = NpcMod.NPC_TAB.get();
        List<Item> expected = new java.util.ArrayList<>(List.of(NpcMod.HIRE_CONTRACT.get(), NpcMod.COMMAND_STAFF.get()));
        var book = dev.autisnautics.npc.compat.PatchouliGuide.bookStack();
        if (!book.isEmpty()) {
            expected.add(book.getItem());
            h.assertTrue(tab.getDisplayItems().stream().anyMatch(s -> ItemStack.isSameItemSameComponents(s, book)),
                "Missing NPC field manual");
        }
        List<Item> contents = tab.getDisplayItems().stream().map(ItemStack::getItem).toList();
        if (!tab.getIconItem().is(NpcMod.COMMAND_STAFF.get())) throw new AssertionError("Wrong tab icon");
        if (!contents.equals(expected)) throw new AssertionError("Wrong tab contents: " + contents);
        var search = CreativeModeTabs.searchTab().getDisplayItems();
        for (Item item : expected) {
            long count = search.stream().filter(stack -> stack.is(item)
                && (book.isEmpty() || !stack.is(book.getItem()) || ItemStack.isSameItemSameComponents(stack, book))).count();
            if (count != 1) throw new AssertionError("Search has " + count + " entries for " + item);
        }
        h.succeed();
    }
}
