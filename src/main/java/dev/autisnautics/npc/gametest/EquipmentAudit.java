package dev.autisnautics.npc.gametest;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Wearables;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Exercise actual bot inventory round trips for every wearable default stack in the loaded pack. */
@PrefixGameTestTemplate(false)
public final class EquipmentAudit {
    private static final List<EquipmentSlot> ARMOR = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
        EquipmentSlot.LEGS, EquipmentSlot.FEET);

    @GameTest(templateNamespace = NpcMod.MODID, template = "arena", batch = "npc_equipment_audit", timeoutTicks = 800)
    public static void packEquipment(GameTestHelper h) throws Exception {
        h.setBlock(4, 0, 4, Blocks.STONE);
        BotPlayer bot = NpcGameTests.spawn(h, 4, 1, 4);
        bot.getInventory().clearContent(); // Isolate each sample from login grants.
        var results = new ArrayList<String>();
        results.add("item\tslot\tresult");
        int tested = 0, failed = 0;
        try {
            var slots = Wearables.slots(bot);
            for (var item : BuiltInRegistries.ITEM) {
                var id = BuiltInRegistries.ITEM.getKey(item);
                String slot = "";
                try {
                    ItemStack sample = item.getDefaultInstance().copyWithCount(1);
                    if (sample.isEmpty()) continue;
                    for (var a : ARMOR) if (sample.canEquip(a, bot)) { slot = a.getName(); break; }
                    if (slot.isEmpty()) for (var extra : slots) if (extra.fits(sample)) { slot = extra.name(); break; }
                    if (slot.isEmpty()) continue;
                    tested++;
                    var inv = bot.getInventory();
                    inv.setItem(0, sample);
                    var on = Wearables.equip(bot, s -> s.is(item));
                    var worn = Wearables.slots(bot).stream().filter(s -> s.get().is(item)).findFirst();
                    boolean armor = ARMOR.stream().anyMatch(a -> bot.getItemBySlot(a).is(item));
                    if (on.size() != 1 || !inv.getItem(0).isEmpty() || !(armor || worn.isPresent()))
                        throw new IllegalStateException("wear failed");
                    var off = Wearables.unequip(bot, s -> s.is(item));
                    if (off.isEmpty() && worn.isPresent() && !worn.get().removable()) {
                        if (Wearables.automatic(item.getDefaultInstance()))
                            throw new IllegalStateException("auto-equip allowed a locking accessory");
                        results.add(id + "\t" + slot + "\tlocked");
                        worn.get().set(ItemStack.EMPTY); // fixture teardown only
                    } else {
                        if (off.size() != 1 || inv.countItem(item) != 1 || worn.isPresent() && !worn.get().get().isEmpty()
                                || ARMOR.stream().anyMatch(a -> bot.getItemBySlot(a).is(item)))
                            throw new IllegalStateException("remove failed");
                        results.add(id + "\t" + slot + "\tpass");
                    }
                    inv.clearContent();
                } catch (RuntimeException | LinkageError e) {
                    results.add(id + "\t" + slot + "\tfail " + e.toString().replace('\n', ' '));
                    failed++;
                    bot.getInventory().clearContent();
                    for (var extra : Wearables.slots(bot)) if (extra.get().is(item)) extra.set(ItemStack.EMPTY);
                }
            }
        } finally {
            Files.write(Path.of("equipment-audit.tsv"), results);
            NpcGameTests.done(bot);
        }
        h.assertTrue(tested > 0 && failed == 0, failed + " failures in " + tested + " wearable candidates, see equipment-audit.tsv");
        h.succeed();
    }
}
