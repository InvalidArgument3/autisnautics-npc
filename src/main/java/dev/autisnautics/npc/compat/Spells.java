package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.ai.weapon.Caster;
import dev.autisnautics.npc.ai.weapon.SpellApi;
import dev.autisnautics.npc.bot.BotPlayer;
import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.magic.SpellSelectionManager;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.ISpellContainer;
import io.redspace.ironsspellbooks.api.spells.SpellData;
import io.redspace.ironsspellbooks.api.util.Utils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class Spells implements SpellApi {
    private static final String MOD = "Iron's Spellbooks";
    private static final Set<String> DIRECT = Set.of("firebolt", "icicle", "magic_missile", "magic_arrow",
            "guiding_bolt", "poison_arrow");
    private static final Set<String> DESTRUCTIVE = Set.of("fireball", "fire_breath", "fire_arrow");
    private Set<ResourceLocation> near, far, self, party, protect;

    static void init() {
        Caster.api = new Spells();
    }

    @Override
    public void reload() {
        near = far = self = party = protect = null;
    }

    private Set<ResourceLocation> tag(BotPlayer bot, String name) {
        var key = SpellRegistry.SPELL_REGISTRY_KEY;
        var tag = TagKey.create(key, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, name));
        Set<ResourceLocation> ids = new HashSet<>();
        bot.level().registryAccess().registryOrThrow(key).getTag(tag).ifPresent(
                holders -> holders.forEach(h -> ids.add(h.value().getSpellResource())));
        return ids;
    }

    @Override
    public List<Choice> available(BotPlayer bot) {
        return Compat.attempt(MOD, List.of(), () -> {
            if (near == null) near = tag(bot, "attack_near");
            if (far == null) far = tag(bot, "attack_far");
            if (self == null) self = tag(bot, "heal_self");
            if (party == null) party = tag(bot, "heal_others");
            if (protect == null) protect = tag(bot, "protect");
            List<Choice> options = new ArrayList<>();
            var magic = MagicData.getPlayerMagicData(bot);
            for (var option : new SpellSelectionManager(bot).getAllSpells()) {
                if ("spellbook".equals(option.slot)) add(options, magic, option.spellData, ItemStack.EMPTY);
            }
            // The selection manager cannot see imbued items until equipped.
            for (int i = 0; i < 36; i++) {
                var stack = bot.getInventory().getItem(i);
                if (stack.isEmpty() || !ISpellContainer.isSpellContainer(stack)) continue;
                var container = ISpellContainer.get(stack);
                if (container.mustEquip() || !container.isSpellWheel()) continue;
                for (var slot : container.getActiveSpells()) add(options, magic, slot.spellData(), stack);
            }
            return options;
        });
    }

    @Override
    public boolean isBook(ItemStack stack) {
        return stack.getItem() instanceof io.redspace.ironsspellbooks.api.item.ISpellbook;
    }

    /** Called after available has resolved the current spell tags. */
    @Override
    public boolean equipBook(BotPlayer bot, java.util.function.Predicate<Choice> wanted) {
        if (!bot.record.autoEquip || bot.isUsingItem() || bot.containerMenu != bot.inventoryMenu || near == null) return false;
        return Compat.attempt(MOD,false,() -> {
            if (Wearables.slots(bot).stream().noneMatch(s -> s.name().equals("spellbook") && s.get().isEmpty())) return false;
            var magic = MagicData.getPlayerMagicData(bot);
            return Wearables.equipOne(bot,stack -> {
                if (!isBook(stack)
                        || !Wearables.automatic(stack) || !ISpellContainer.isSpellContainer(stack)) return false;
                List<Choice> candidates = new ArrayList<>();
                for (var slot : ISpellContainer.get(stack).getActiveSpells())
                    add(candidates,magic,slot.spellData(),ItemStack.EMPTY);
                return candidates.stream().anyMatch(wanted);
            });
        });
    }

    private void add(List<Choice> options, MagicData magic, SpellData data, ItemStack hand) {
        var spell = data.getSpell();
        var id = spell.getSpellResource();
        boolean builtin = id.getNamespace().equals("irons_spellbooks");
        String path = id.getPath();
        if (path.startsWith("summon") || path.equals("raise_dead") || path.equals("sacrifice")
                || builtin && (DESTRUCTIVE.contains(path) || path.equals("raise_hell"))) return;
        // Support bypasses offensive targeting, so only known beneficial spells qualify.
        SupportType support = !builtin ? null : switch (path) {
            case "heal", "greater_heal" -> self.contains(id) ? SupportType.SELF : null;
            case "blessing_of_life", "healing_circle", "cloud_of_regeneration" ->
                    party.contains(id) ? SupportType.PARTY : null;
            case "shield", "oakskin", "fortify", "evasion" -> protect.contains(id) ? SupportType.PROTECT : null;
            default -> null;
        };
        if (support == null && !near.contains(id) && !far.contains(id)) return;
        boolean area = !builtin || !DIRECT.contains(id.getPath());
        int cost = spell.getManaCost(data.getLevel());
        if (cost <= magic.getMana() && !magic.getPlayerCooldowns().isOnCooldown(spell))
            options.add(new Choice(id, cost, near.contains(id), far.contains(id), area, support, hand));
    }

    @Override
    public boolean cast(BotPlayer bot, Choice choice) {
        return Compat.attempt(MOD, false, () -> {
            // Global indices can change when switching hands. Resolve against live equipment.
            String source = choice.hand().isEmpty() ? "spellbook" : SpellSelectionManager.MAINHAND;
            for (var option : new SpellSelectionManager(bot).getSpellsForSlot(source)) {
                var data = option.spellData;
                var spell = data.getSpell();
                if (!spell.getSpellResource().equals(choice.id())) continue;
                var magic = MagicData.getPlayerMagicData(bot);
                if (magic.getMana() < spell.getManaCost(data.getLevel())
                        || magic.getPlayerCooldowns().isOnCooldown(spell)) return false;
                return Utils.serverSideInitiateQuickCast(bot, option.globalIndex);
            }
            return false;
        });
    }

    @Override
    public boolean casting(BotPlayer bot) {
        return Compat.attempt(MOD, false, () -> MagicData.getPlayerMagicData(bot).isCasting());
    }

    @Override
    public void cancel(BotPlayer bot) {
        Compat.attempt(MOD, null, () -> {
            Utils.serverSideCancelCast(bot);
            return null;
        });
    }
}
