package dev.autisnautics.npc.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

/** A route may bind to one AE2 part instead of whichever face the bot approaches. */
public record CableFace(Direction side, String part) {
    public static CableFace find(Level level, BlockPos pos, Direction side) {
        return find(level,pos,side,false);
    }

    public static CableFace find(Level level, BlockPos pos, Direction side, boolean patternAccess) {
        if (side == null || !level.isLoaded(pos)
                || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString().equals("ae2:cable_bus")) return null;
        var bus = level.getBlockEntity(pos);
        if (bus == null) return null;
        try {
            var piece = bus.getClass().getMethod("getPart", Direction.class).invoke(bus, side);
            if (piece == null || !(piece.getClass().getMethod("getPartItem").invoke(piece) instanceof Item item)) return null;
            String id = BuiltInRegistries.ITEM.getKey(item).toString();
            if (patternAccess) return id.equals("ae2:pattern_access_terminal") ? new CableFace(side,id) : null;
            return switch (id) {
                case "ae2:terminal", "ae2:crafting_terminal", "ae2:pattern_encoding_terminal", "ae2:cable_interface" -> new CableFace(side, id);
                default -> null;
            };
        } catch (ReflectiveOperationException | LinkageError e) { return null; }
    }

    public boolean buffer() { return part.equals("ae2:cable_interface"); }

    void save(CompoundTag tag) {
        tag.putString("cableFace", side.getName());
        tag.putString("cablePart", part);
    }

    static CableFace load(CompoundTag tag) {
        if (!tag.contains("cableFace") && !tag.contains("cablePart")) return null;
        // A damaged binding must fail validation, never turn into an unrestricted order.
        return new CableFace(Direction.byName(tag.getString("cableFace")), tag.getString("cablePart"));
    }
}
