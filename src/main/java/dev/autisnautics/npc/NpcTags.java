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

    private NpcTags() {}
}
