package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.MeTerminals;
import dev.autisnautics.npc.compat.Packs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import java.util.Arrays;
import java.util.List;

final class PatternEncoder {
    private static List<?> slots(AbstractContainerMenu menu, String name) throws ReflectiveOperationException {
        Object semantic = Class.forName("appeng.menu.SlotSemantics").getField(name).get(null);
        var slots = (List<?>)menu.getClass().getMethod("getSlots", Class.forName("appeng.menu.SlotSemantic")).invoke(menu, semantic);
        return slots;
    }

    private static Slot slot(AbstractContainerMenu menu, String name) throws ReflectiveOperationException {
        return (Slot)slots(menu, name).getFirst();
    }

    static boolean provider(AbstractContainerMenu menu, boolean remote) {
        return menu.getClass().getName().equals(remote ? "appeng.menu.implementations.PatternAccessTermMenu"
                : "appeng.menu.implementations.PatternProviderMenu");
    }

    // AE2 processing patterns carry stacks, not recipe IDs. A match must account for
    // every nonempty entry, including quantity, without accepting extra requirements.
    private record Process(List<ItemStack> inputs, List<ItemStack> outputs) {
        boolean matches(ItemStack pattern) {
            if (!BuiltInRegistries.ITEM.getKey(pattern.getItem()).toString().equals("ae2:processing_pattern")) return false;
            for (var component : pattern.getComponents()) {
                var value = component.value();
                if (!value.getClass().getName().equals("appeng.crafting.pattern.EncodedProcessingPattern")) continue;
                try {
                    return exact(value, "sparseInputs", inputs) && exact(value, "sparseOutputs", outputs);
                } catch (ReflectiveOperationException e) { return false; }
            }
            return false;
        }

        private boolean exact(Object pattern, String field, List<ItemStack> expected) throws ReflectiveOperationException {
            var generic = Class.forName("appeng.api.stacks.GenericStack");
            var convert = generic.getMethod("fromItemStack", ItemStack.class);
            var wanted = new java.util.ArrayList<>();
            for (ItemStack stack : expected) wanted.add(convert.invoke(null, stack));
            var entries = (List<?>)pattern.getClass().getMethod(field).invoke(pattern);
            // AE2 schedules the first output. The remaining outputs may be reordered.
            if (field.equals("sparseOutputs") && (entries.isEmpty() || !wanted.getFirst().equals(entries.getFirst()))) return false;
            for (Object entry : entries) if (entry != null && !wanted.remove(entry)) return false;
            return wanted.isEmpty();
        }
    }

    private static ItemStack fluidGhost(FluidStack fluid) throws ReflectiveOperationException {
        var generic = Class.forName("appeng.api.stacks.GenericStack");
        var stack = generic.getMethod("fromFluidStack", FluidStack.class).invoke(null, fluid);
        return (ItemStack)generic.getMethod("wrapInItemStack", generic).invoke(null, stack);
    }

    private static Process process(BotPlayer bot, Recipe<?> recipe) throws ReflectiveOperationException {
        var fluids = new java.util.ArrayList<FluidStack>();
        var outputs = new java.util.ArrayList<ItemStack>();
        String kind = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).toString();
        boolean emptying = kind.equals("create:emptying");
        if (emptying || kind.equals("create:filling") || kind.equals("create:pressing") || kind.equals("create:milling") || kind.equals("create:crushing")
                || kind.equals("create:mixing") || kind.equals("create:compacting")) {
            var products = (List<?>)recipe.getClass().getMethod("getFluidResults").invoke(recipe);
            for (Object product : products) {
                if (!(product instanceof FluidStack result) || result.isEmpty()) return null;
                var ghost = fluidGhost(result);
                if (ghost.isEmpty()) return null;
                outputs.add(ghost);
            }
            for (Object raw : (List<?>)recipe.getClass().getMethod("getFluidIngredients").invoke(recipe)) {
                if (!(raw instanceof SizedFluidIngredient ingredient)) return null;
                // Several mods share fluid tags, often listing the flowing variant first.
                // Use a stable key for both encoding and installation, independent of grid stock.
                var fluid = Arrays.stream(ingredient.getFluids())
                    .filter(s -> !s.isEmpty() && ingredient.test(s) && s.getFluid().defaultFluidState().isSource())
                    .min(java.util.Comparator.comparing((FluidStack s) ->
                        !BuiltInRegistries.FLUID.getKey(s.getFluid()).getNamespace().equals("create"))
                        .thenComparing(s -> BuiltInRegistries.FLUID.getKey(s.getFluid())))
                    .orElse(FluidStack.EMPTY);
                if (fluid.isEmpty()) return null;
                var prior = fluids.stream().filter(s -> FluidStack.isSameFluidSameComponents(s,fluid)).findFirst();
                if (prior.isPresent()) prior.get().setAmount(Math.addExact(prior.get().getAmount(),fluid.getAmount()));
                else fluids.add(fluid.copy());
            }
            var rolls = (List<?>)recipe.getClass().getMethod("getRollableResults").invoke(recipe);
            for (var roll : rolls) {
                if ((float)roll.getClass().getMethod("getChance").invoke(roll) != 1f) continue;
                var result = (ItemStack)roll.getClass().getMethod("getStack").invoke(roll);
                if (!RecipeSupplies.plain(result)) return null;
                var prior = outputs.stream().filter(s -> ItemStack.isSameItemSameComponents(s,result)).findFirst();
                if (prior.isPresent()) prior.get().grow(result.getCount());
                else outputs.add(result.copy());
            }
        } else if (recipe.getType() != RecipeType.SMELTING && recipe.getType() != RecipeType.BLASTING
                && recipe.getType() != RecipeType.SMOKING) return null;
        else {
            var result = recipe.getResultItem(bot.level().registryAccess());
            if (!RecipeSupplies.plain(result)) return null;
            outputs.add(result.copy());
        }
        if (outputs.isEmpty()) return null;
        var inputs = new java.util.ArrayList<ItemStack>();
        for (var ingredient : recipe.getIngredients()) {
            var in = Arrays.stream(ingredient.getItems()).filter(RecipeSupplies::plain).filter(ingredient)
                .findFirst().orElse(ItemStack.EMPTY);
            if (in.isEmpty() || outputs.stream().anyMatch(s -> s.is(in.getItem()))) return null;
            if (in.hasCraftingRemainingItem() && (!emptying || outputs.stream().noneMatch(s ->
                    ItemStack.isSameItemSameComponents(s,in.getCraftingRemainingItem())))) return null;
            var prior = inputs.stream().filter(s -> ItemStack.isSameItemSameComponents(s,in)).findFirst();
            if (prior.isPresent()) prior.get().grow(1);
            else inputs.add(in.copyWithCount(1));
        }
        // AE2 represents fluid filters as wrapped generic stacks in the fake menu slots.
        // Never place these display stacks in a real player inventory.
        for (var fluid : fluids) {
            var ghost = fluidGhost(fluid);
            if (ghost.isEmpty() || outputs.stream().anyMatch(s -> ItemStack.isSameItemSameComponents(ghost, s))) return null;
            inputs.add(ghost);
        }
        return inputs.isEmpty() ? null : new Process(inputs, outputs);
    }

    private static boolean matches(ItemStack stack, String id, Process process) {
        if (process != null) return process.matches(stack);
        if (!BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("ae2:crafting_pattern")) return false;
        for (var component : stack.getComponents()) {
            var value = component.value();
            if (!value.getClass().getName().equals("appeng.crafting.pattern.EncodedCraftingPattern")) continue;
            try {
                return id.equals(value.getClass().getMethod("recipeId").invoke(value).toString());
            } catch (ReflectiveOperationException e) { return false; }
        }
        return false;
    }

    // Resolve the ID from this menu's current provider list. Never write to the
    // provider inventory directly or let AE2 choose another provider in its group.
    private static String viaTerminal(BotPlayer bot, net.minecraft.core.BlockPos pos, String id, Process process)
            throws ReflectiveOperationException {
        var menu=bot.containerMenu;
        var type=menu.getClass();
        menu.broadcastChanges();
        var status=type.getMethod("getLinkStatus").invoke(menu);
        if (!(boolean)Class.forName("appeng.api.storage.ILinkStatus").getMethod("connected").invoke(status))
            return "The Pattern Access Terminal is offline.";
        if (!bot.level().isLoaded(pos) || !dev.autisnautics.npc.compat.Protection.canUse(bot,pos))
            return "The requested provider is unavailable.";
        var host=bot.level().getBlockEntity(pos);
        var list=type.getDeclaredField("diList");
        list.setAccessible(true);
        Object tracker=((java.util.Map<?,?>)list.get(menu)).get(host);
        if (tracker==null) return "That provider isn't visible on this terminal.";
        var serial=tracker.getClass().getDeclaredField("serverId");
        serial.setAccessible(true);
        var inv=Class.forName("appeng.helpers.patternprovider.PatternContainer")
                .getMethod("getTerminalPatternInventory").invoke(host);
        var api=Class.forName("appeng.api.inventories.InternalInventory");
        var get=api.getMethod("getStackInSlot",int.class);
        int size=(int)api.getMethod("size").invoke(inv);
        int empty=-1;
        for (int i=0;i<size;i++) {
            var stack=(ItemStack)get.invoke(inv,i);
            if (stack.isEmpty()) {
                if (empty<0) empty=i;
            } else if (matches(stack,id,process)) return "That recipe is already installed.";
        }
        if (empty<0) return "That provider has no empty pattern slots.";
        var source=patternSource(bot,id,process);
        if (source==null) return "I need a matching pattern for "+id+".";
        // AE2 quick-move infers destinations from group icons. An explicit slot
        // click lets a player address a specific provider even in a mixed group.
        if (!source.mayPickup(bot) || source.getItem().getCount()!=1) return "I need one removable encoded pattern.";
        var action=Class.forName("appeng.helpers.InventoryAction");
        var click=type.getMethod("doAction",net.minecraft.server.level.ServerPlayer.class,action,int.class,long.class);
        var place=action.getField("PICKUP_OR_SET_DOWN").get(null);
        var pickup=net.minecraft.world.inventory.ClickType.PICKUP;
        menu.clicked(source.index,0,pickup,bot);
        try {
            if (matches(menu.getCarried(),id,process) && ((ItemStack)get.invoke(inv,empty)).isEmpty())
                click.invoke(menu,bot,place,empty,serial.getLong(tracker));
        } finally {
            if (!menu.getCarried().isEmpty()) menu.clicked(source.index,0,pickup,bot);
        }
        menu.broadcastChanges();
        if (!source.hasItem() && menu.getCarried().isEmpty() && matches((ItemStack)get.invoke(inv,empty),id,process)) return null;
        return "The Pattern Access Terminal did not accept the pattern.";
    }

    private static Slot patternSource(BotPlayer bot,String id,Process process) {
        var menu=bot.containerMenu;
        var source=Clicks.find(bot,menu,s -> matches(s,id,process));
        if (source==null && Packs.fetch(bot,s -> matches(s,id,process),1)==1)
            source=Clicks.find(bot,menu,s -> matches(s,id,process));
        return source;
    }

    static String install(BotPlayer bot, String id, net.minecraft.core.BlockPos remote) {
        var menu = bot.containerMenu;
        if (!provider(menu,remote!=null) || !menu.stillValid(bot) || !menu.getCarried().isEmpty()) return "I need an accessible Pattern Provider.";
        try {
            var holder = bot.serverLevel().getRecipeManager().byKey(ResourceLocation.parse(id)).orElse(null);
            if (holder == null) return "Unknown recipe " + id + ".";
            var process = holder.value() instanceof CraftingRecipe ? null : process(bot, holder.value());
            if (process == null && !(holder.value() instanceof CraftingRecipe)) return "Unsupported machine recipe.";
            if (remote!=null) return viaTerminal(bot,remote,id,process);
            Slot dest = null;
            for (Object raw : slots(menu, "ENCODED_PATTERN")) {
                Slot s = (Slot)raw;
                if (s.hasItem() && matches(s.getItem(), id, process)) return "That recipe is already installed.";
                if (!s.hasItem() && dest == null) dest = s;
            }
            if (dest == null) return "That provider has no empty pattern slots.";
            var source = patternSource(bot,id,process);
            if (source == null) return "I need a matching pattern for " + id + ".";
            if (!dest.mayPlace(source.getItem()) || Clicks.move(bot, menu, source, dest, 1) != 1
                    || !matches(dest.getItem(), id, process)) return "The provider did not accept the pattern.";
            menu.broadcastChanges();
            return null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(PatternEncoder.class).warn("Pattern installation failed for {}", id, e);
            return "Check the Pattern Provider. I couldn't finish installation.";
        }
    }

    // Only write ghost ingredients. AE2's own menu handles actual encoding and blank consumption.
    static String encode(BotPlayer bot, String id) {
        var menu = bot.containerMenu;
        var type = menu.getClass();
        try {
            if (!type.getName().equals("appeng.menu.me.items.PatternEncodingTermMenu") || !MeTerminals.connected(bot))
                return "I need a powered Pattern Encoding Terminal.";
            var manager = bot.serverLevel().getRecipeManager();
            var key = ResourceLocation.parse(id);
            var holder = manager.byKey(key).orElse(null);
            if (holder == null) return "Unknown recipe " + id + ".";
            boolean crafting = holder.value() instanceof CraftingRecipe;
            var process = crafting ? null : process(bot, holder.value());
            if (!crafting && process == null) return "Unsupported machine recipe or no guaranteed result.";
            String mode = crafting ? "CRAFTING" : "PROCESSING";
            if (!type.getMethod("getMode").invoke(menu).toString().equals(mode))
                return "Set the terminal to " + mode + " mode first.";
            Slot blank = slot(menu, "BLANK_PATTERN"), encoded = slot(menu, "ENCODED_PATTERN");
            Slot[] grid = (Slot[])type.getMethod(crafting ? "getCraftingGridSlots" : "getProcessingInputSlots").invoke(menu);
            Slot[] outputs = crafting ? new Slot[0] : (Slot[])type.getMethod("getProcessingOutputSlots").invoke(menu);
            if (encoded.hasItem() || Arrays.stream(grid).anyMatch(Slot::hasItem)
                    || Arrays.stream(outputs).anyMatch(Slot::hasItem) || !menu.getCarried().isEmpty())
                return "Please clear the existing layout and encoded pattern first.";
            var layout = new ItemStack[grid.length];
            Arrays.fill(layout, ItemStack.EMPTY);
            if (crafting) {
                var recipe = (CraftingRecipe)holder.value();
                if (recipe.isSpecial() || !recipe.canCraftInDimensions(3,3)) return "I need a regular crafting recipe ID.";
                int width = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : 3;
                int i = 0;
                for (var ingredient : recipe.getIngredients()) {
                    int index = (i / width) * 3 + i % width;
                    i++;
                    if (ingredient.isEmpty()) continue;
                    if (index >= 9) return "That recipe doesn't fit the terminal.";
                    layout[index] = Arrays.stream(ingredient.getItems()).filter(RecipeSupplies::plain)
                        .filter(ingredient).findFirst().orElse(ItemStack.EMPTY).copyWithCount(1);
                    if (layout[index].isEmpty()) return "I couldn't select a plain ingredient for that recipe.";
                }
                var input = CraftingInput.of(3,3,Arrays.asList(layout));
                var match = manager.getRecipeFor(RecipeType.CRAFTING, input, bot.serverLevel());
                if (match.isEmpty() || !match.get().id().equals(key)) return "The selected ingredients do not uniquely resolve to " + id + ".";
            } else {
                if (process.outputs().size() > outputs.length) return "Too many outputs for this terminal.";
                if (process.inputs().size() > layout.length) return "Too many different inputs for this terminal.";
                for (int j=0; j<process.inputs().size(); j++) layout[j] = process.inputs().get(j);
            }
            if (!blank.hasItem()) {
                var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse("ae2:blank_pattern"));
                var source = Clicks.find(bot, menu, s -> s.is(item) && RecipeSupplies.plain(s));
                if (source == null && Packs.fetch(bot, s -> s.is(item) && RecipeSupplies.plain(s), 1) == 1)
                    source = Clicks.find(bot, menu, s -> s.is(item) && RecipeSupplies.plain(s));
                if (source == null) return "I need a blank pattern.";
                if (bot.getInventory().getFreeSlot() < 0 && source.getItem().getCount() > 1) return "I need a free slot.";
                if (Clicks.move(bot, menu, source, blank, 1) != 1) return "I couldn't insert the blank pattern.";
            }
            var dest = menu.slots.stream().filter(s -> Clicks.own(bot,s) && !s.hasItem()).findFirst().orElse(null);
            if (dest == null) return "I need a free slot for the pattern.";
            try {
                for (int j=0;j<layout.length;j++) if (!layout[j].isEmpty()) grid[j].set(layout[j].copy());
                if (!crafting) for (int j=0; j<process.outputs().size(); j++) outputs[j].set(process.outputs().get(j).copy());
                menu.broadcastChanges();
                type.getMethod("encode").invoke(menu);
                if (!encoded.hasItem() || !matches(encoded.getItem(), id, process)) return "AE2 didn't encode the pattern.";
                if (Clicks.move(bot, menu, encoded, dest, 1) != 1) return "Collect the encoded pattern at the terminal.";
                return null;
            } finally {
                for (Slot ghost : grid) ghost.set(ItemStack.EMPTY);
                for (Slot ghost : outputs) ghost.set(ItemStack.EMPTY);
                menu.broadcastChanges();
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(PatternEncoder.class).warn("Pattern encoding failed for {}", id, e);
            return "Check the Pattern Encoding Terminal. I couldn't finish encoding.";
        }
    }
}
