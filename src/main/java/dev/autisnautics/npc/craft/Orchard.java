package dev.autisnautics.npc.craft;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Established orchard plants. Only natural fruit leaves yield a harvest. */
public record Orchard(String plant, boolean tree) {
    public static final Map<String, Orchard> PRODUCTS = products();

    private static Map<String, Orchard> products() {
        var crops = new HashMap<String, Orchard>();
        for (String fruit : List.of("apple", "bayberry", "fig", "hawberry", "kiwi", "lychee",
                "mango", "mangosteen", "orange", "peach", "pear", "persimmon")) {
            String id = fruit.equals("apple") ? "minecraft:apple" : "fruitsdelight:" + fruit;
            crops.put(id, new Orchard("fruitsdelight:" + fruit + "_leaves", true));
        }
        for (String berry : List.of("blueberry", "cranberry"))
            crops.put("fruitsdelight:" + berry, new Orchard("fruitsdelight:" + berry + "_bush", false));
        return Map.copyOf(crops);
    }

    public static Orchard of(Item item) {
        return PRODUCTS.get(BuiltInRegistries.ITEM.getKey(item).toString());
    }

    public Block block() { return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(plant)); }

    public boolean matches(BlockState state) {
        return !state.isAir() && state.is(block()) && (!tree || CraftPlanning.matches(state, "[persistent=false]")
            && (ripe(state) || growing(state)));
    }

    public boolean ripe(BlockState state) {
        return CraftPlanning.matches(state, tree ? "[type=fruits]" : "[age=4]");
    }

    public boolean growing(BlockState state) {
        // Bare leaves do not progress on their own. A flowering neighbor starts the cycle.
        return !tree || CraftPlanning.matches(state, "[type=flowers]");
    }
}
