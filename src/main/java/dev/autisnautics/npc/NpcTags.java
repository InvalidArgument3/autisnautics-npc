package dev.autisnautics.npc;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

public final class NpcTags {
    /** Blocks a bot may place to tower up or bridge. */
    public static final TagKey<Item> SCAFFOLD = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "scaffold_blocks"));
    /** Blocks a bot never breaks to get through, on top of anything with a block entity. */
    public static final TagKey<Block> NEVER_BREAK = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "never_break"));

    /** Blocks a bot may take as material for crafting although they can also be crafted or smelted. */
    public static final TagKey<Block> GATHERED = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "gathered"));
    /** Blocks a bot never takes as material for crafting: what people build with. */
    public static final TagKey<Block> NOT_GATHERED = TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "not_gathered"));

    /** Items that are worn or carried to hold other items. They must offer NeoForge's item-handler capability. */
    public static final TagKey<Item> BACKPACKS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(NpcMod.MODID, "backpacks"));

    private NpcTags() {}
}
