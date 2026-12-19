package dev.autisnautics.npc.craft;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import java.util.List;

/** Farm products with distinct planting stock or multiple growth forms. */
public record FieldCrop(String product, String stock, boolean pick, List<String> forms, net.minecraft.tags.TagKey<Block> soilTag) {
    private FieldCrop(String product,String stock,boolean pick,List<String> forms) {
        this(product,stock,pick,forms,null);
    }

    private static FieldCrop roots(String product,String seed,String element) {
        return new FieldCrop("roots:"+product,"roots:"+seed,false,List.of("roots:"+product+"_crop"),
                element==null ? null : net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BLOCK,
                        ResourceLocation.parse("roots:soils/"+element)));
    }

    public static final FieldCrop RICE = new FieldCrop("farmersdelight:rice_panicle", "farmersdelight:rice", false,
        List.of("farmersdelight:rice", "farmersdelight:rice_panicles"));
    public static final FieldCrop PINEAPPLE = new FieldCrop("fruitsdelight:pineapple", "fruitsdelight:pineapple_sapling",
        false, List.of("fruitsdelight:pineapple"));
    public static final FieldCrop HEMP = new FieldCrop("immersiveengineering:hemp_fiber", "immersiveengineering:seed",
        false, List.of("immersiveengineering:hemp"));
    public static final FieldCrop FLAX = new FieldCrop("supplementaries:flax", "supplementaries:flax_seeds",
        false, List.of("supplementaries:flax"));
    public static final List<FieldCrop> MODDED = List.of(
        PINEAPPLE, HEMP, FLAX,
        roots("aubergine","aubergine_seeds",null),
        roots("moonglow","moonglow_seeds",null),
        roots("spiritleaf","spiritleaf_seeds",null),
        roots("wildewheet","wildewheet_seeds",null),
        roots("pereskia","pereskia_bulb",null),
        roots("wildroot","wildroot",null),
        roots("cloud_berry","cloud_berry","air"),
        roots("dewgonia","dewgonia","water"),
        roots("inferno_bulb","inferno_bulb","fire"),
        roots("stalicripe","stalicripe","earth"),

        RICE,
        new FieldCrop("farmersdelight:cabbage", "farmersdelight:cabbage_seeds", false, List.of("farmersdelight:cabbages")),
        new FieldCrop("farmersdelight:onion", "farmersdelight:onion", false, List.of("farmersdelight:onions")),
        new FieldCrop("farmersdelight:tomato", "farmersdelight:tomato_seeds", true,
            List.of("farmersdelight:tomatoes", "farmersdelight:budding_tomatoes", "farmersdelight:tomatoes_on_rope"))
    );

    public static FieldCrop of(Item item) {
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        for (var crop : MODDED) if (crop.product.equals(id)) return crop;
        return null;
    }

    public boolean matches(BlockState state) {
        return forms.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
    }

    public Block block() { return BuiltInRegistries.BLOCK.get(ResourceLocation.parse(forms.getFirst())); }
    public Item seed() { return BuiltInRegistries.ITEM.get(ResourceLocation.parse(stock)); }
}
