package dev.autisnautics.npc.craft;

import java.util.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;


/** Match installed pouring recipes to both ends of a fermentation. */
public record KegDrink(Item drink, Item cup, int portions, Object fluid, Item source, Item returned, int fills) {
    public int extraCups() {
        return fluid==null?0:Math.max(0,portions-(cup==returned?fills:0));
    }
    private static Object read(Object o,String field) throws ReflectiveOperationException {
        return o.getClass().getMethod(field).invoke(o);
    }

    public static KegDrink find(Recipe<?> recipe,Collection<RecipeHolder<?>> recipes) {
        if(!recipe.getClass().getName().endsWith(".KegFermentingRecipe")) return null;
        try {
            var base=((Optional<?>)read(recipe,"getFluidIngredient")).orElse(null);
            if(base==null) return null;
            long required=(long)read(base,"loaderAmount");
            if(required<=0 || required>1000) return null;
            var ingredient=read(base,"ingredient");
            var choices=(List<?>)base.getClass().getMethod("ingredient").getReturnType()
                .getMethod("displayStacks").invoke(ingredient);
            var allowed=new HashSet<Object>();
            for(var choice:choices) allowed.add(read(choice,"fluid"));
            var result=(com.mojang.datafixers.util.Either<?,?>)read(recipe,"getResult");
            var liquid=result.left().orElse(null);
            var fluid=liquid==null?null:read(liquid,"fluid");
            long volume=liquid==null?0:(long)read(liquid,"amount");
            ItemStack product=(ItemStack)result.right().orElse(null);
            Item serving=Items.AIR, source=null, returned=null;
            int fills=0;
            for(var holder:recipes) {
                var pour=holder.value();
                if(!pour.getClass().getName().endsWith(".KegPouringRecipe")) continue;
                var kind=read(read(pour,"getRawFluid"),"fluid");
                if(kind!=fluid && !allowed.contains(kind)) continue;
                long amount=(long)read(pour,"getLoaderAmount");
                var output=(ItemStack)read(pour,"getOutput");
                var cup=(ItemStack)read(pour,"getContainer");
                if(amount<=0 || output.getCount()!=1 || cup.isEmpty() || !cup.getComponentsPatch().isEmpty()
                        || !output.getComponentsPatch().isEmpty()) continue;
                if(allowed.contains(kind) && (boolean)read(pour,"canFill") && required%amount==0
                        && (fills==0 || required/amount<fills)) {
                    source=output.getItem();
                    returned=cup.getItem();
                    fills=(int)(required/amount);
                }
                if(kind==fluid && volume>0 && volume%amount==0 && volume/amount<=cup.getMaxStackSize()) {
                    product=output.copyWithCount((int)(volume/amount));
                    serving=cup.getItem();
                }
            }
            if(source!=null && product!=null && !product.isEmpty())
                return new KegDrink(product.getItem(),serving,product.getCount(),fluid,source,returned,fills);
        } catch(ReflectiveOperationException | LinkageError e) { return null; }
        return null;
    }

    public boolean ready(Object keg) {
        try { return read(read(keg,"getOutput"),"fluid")==fluid; }
        catch(ReflectiveOperationException | LinkageError e) { return false; }
    }
}
