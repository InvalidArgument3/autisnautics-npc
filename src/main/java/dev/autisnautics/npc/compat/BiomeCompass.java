package dev.autisnautics.npc.compat;

import dev.autisnautics.npc.bot.BotPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.Set;

/** Use saved Nature's Compass results without replacing the owner's search. */
public final class BiomeCompass {
    private BiomeCompass() {}

    public static BlockPos lead(BotPlayer bot, Item item, BlockPos home, int radius) {
        if (!net.neoforged.fml.ModList.get().isLoaded("naturescompass")) return null;
        var id=BuiltInRegistries.ITEM.getKey(item);
        ResourceLocation tag = switch(id.toString()) {
            case "minecraft:sand" -> ResourceLocation.parse("c:is_sandy");
            case "minecraft:cactus" -> ResourceLocation.parse("c:is_desert");
            default -> id.getPath().endsWith("_log")
                ? ResourceLocation.parse("autisnautics_npc:scout/"+id.getNamespace()+"/"+id.getPath()) : null;
        };
        Set<String> biomes = switch (id.toString()) {
            case "minecraft:sand" -> Set.of("desert","beach","snowy_beach","warm_ocean");
            case "minecraft:cactus" -> Set.of("desert","badlands","wooded_badlands","eroded_badlands");
            case "minecraft:red_sand","minecraft:terracotta" -> Set.of("badlands","wooded_badlands","eroded_badlands");
            case "minecraft:clay_ball","minecraft:clay" -> Set.of("swamp","river","lush_caves");
            case "minecraft:mud","minecraft:mangrove_log" -> Set.of("mangrove_swamp");
            case "minecraft:bamboo","minecraft:jungle_log","minecraft:cocoa_beans" -> Set.of("jungle","bamboo_jungle","sparse_jungle");
            case "minecraft:cherry_log","minecraft:pink_petals" -> Set.of("cherry_grove");
            case "minecraft:spruce_log","minecraft:sweet_berries" -> Set.of("taiga","snowy_taiga","old_growth_spruce_taiga","old_growth_pine_taiga");
            case "minecraft:dark_oak_log" -> Set.of("dark_forest");
            case "minecraft:acacia_log" -> Set.of("savanna","savanna_plateau","windswept_savanna");
            default -> Set.of();
        };
        if ((biomes.isEmpty() && tag==null) || bot.level().dimension()!=net.minecraft.world.level.Level.OVERWORLD) return null;
        return Compat.attempt("Nature's Compass", null, () -> {
            var stacks = new ArrayList<>(bot.getInventory().items);
            stacks.addAll(Packs.contents(bot));
            double limit = (double)radius*radius;
            BlockPos best = null;
            for (var stack : stacks) {
                var compass = stack.getItem();
                var type = compass.getClass();
                if (!type.getName().equals("com.chaosthedude.naturescompass.items.NaturesCompassItem")) continue;
                if ((boolean)type.getMethod("isBroken",ItemStack.class).invoke(compass,stack)) continue;
                var state = (Enum<?>)type.getMethod("getState",ItemStack.class).invoke(compass,stack);
                if (state==null || !state.name().equals("FOUND")) continue;
                var key = (ResourceLocation)type.getMethod("getBiomeKey",ItemStack.class).invoke(compass,stack);
                if (key==null) continue;
                if (!key.getNamespace().equals("minecraft") || !biomes.contains(key.getPath())) {
                    if (tag==null) continue;
                    var biome=bot.level().registryAccess().registryOrThrow(Registries.BIOME).getHolder(key);
                    if (biome.isEmpty() || !biome.get().is(TagKey.create(Registries.BIOME,tag))) continue;
                }
                int x = (int)type.getMethod("getFoundBiomeX",ItemStack.class).invoke(compass,stack);
                int z = (int)type.getMethod("getFoundBiomeZ",ItemStack.class).invoke(compass,stack);
                var point = new BlockPos(x,home.getY(),z);
                double distance = point.distSqr(home);
                if (distance<=limit && distance>9 && bot.level().getWorldBorder().isWithinBounds(point)) {
                    best=point;
                    limit=distance;
                }
            }
            return best;
        });
    }
}
