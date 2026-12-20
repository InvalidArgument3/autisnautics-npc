package dev.autisnautics.npc;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

public final class NpcTags {
    public static final TagKey<Item> BANK_CARDS = TagKey.create(Registries.ITEM, ResourceLocation.parse("numismatics:cards"));
    public static final TagKey<Item> AUTHORIZED_CARDS = TagKey.create(Registries.ITEM, ResourceLocation.parse("numismatics:authorized_cards"));
    public static final TagKey<Item> ID_CARDS = TagKey.create(Registries.ITEM, ResourceLocation.parse("numismatics:id_cards"));
    /** Blocks a bot may place to tower up or bridge. */
    public static final TagKey<Item> SCAFFOLD = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "scaffold_blocks"));
    /** Blocks a bot never breaks to get through, on top of anything with a block entity. */
    public static final TagKey<Block> NEVER_BREAK = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "never_break"));
    public static final TagKey<Block> TELEPORT_AVOID = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "teleport_avoid"));

    /** Blocks a bot may take as material for crafting although they can also be crafted or smelted. */
    public static final TagKey<Block> GATHERED = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "gathered"));
    /** Blocks a bot never takes as material for crafting: what people build with. */
    public static final TagKey<Block> NOT_GATHERED = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "not_gathered"));

    /** Items that are worn or carried to hold other items. They must offer NeoForge's item-handler capability. */
    public static final TagKey<Item> BACKPACKS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "backpacks"));

    public static final TagKey<Block> CONTACT_HAZARDS = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "contact_hazards"));
    public static final TagKey<Block> HOT_WHEN_LIT = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "hot_when_lit"));
    public static final TagKey<Block> MACHINES = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "dangerous_machines"));

    public static final TagKey<Block> PORTS = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "storage_ports"));

    /** Equipment requiring an explicit item selection, such as locking curios. */
    public static final TagKey<Item> MANUAL_EQUIP = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "manual_equip"));

    /** Food with side effects not described by its nutrition data. */
    public static final TagKey<Item> MANUAL_FOOD = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "manual_food"));

    private NpcTags() {}
}
