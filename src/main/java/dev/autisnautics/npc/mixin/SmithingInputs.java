package dev.autisnautics.npc.mixin;

import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Transform recipes expose matching predicates, but not the three planner ingredient lists. */
@Mixin(SmithingTransformRecipe.class)
public interface SmithingInputs {
    @Accessor("template") Ingredient npc$template();
    @Accessor("base") Ingredient npc$base();
    @Accessor("addition") Ingredient npc$addition();
}
