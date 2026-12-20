package dev.autisnautics.npc.ai;

import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import dev.autisnautics.npc.craft.RecipeBook.Station;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import dev.autisnautics.npc.compat.Packs;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.crafting.SizedFluidIngredient;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import java.util.ArrayList;
import java.util.List;

/** One batch on an initially empty, dedicated machine. Create rolls all outputs. */
record CreateProcessing(BlockPos pos, Station station, BlockEntity machine, ItemStack output,
                        List<ItemStack> possible, long deadline, BlockEntity receiver) {
    static final int NO_DROP=-2;

    CreateProcessing(BlockPos pos, Station station, BlockEntity machine, ItemStack output, List<ItemStack> possible, long deadline) {
        this(pos,station,machine,output,possible,deadline,null);
    }

    private static BlockEntity sawReceiver(BotPlayer bot,BlockPos pos,ItemStack output) {
        var level=bot.serverLevel();
        var saw=level.getBlockEntity(pos);
        if(saw==null || level.getBlockState(pos).getOptionalValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING)
                .orElse(Direction.DOWN)!=Direction.UP || !level.isEmptyBlock(pos.above())) return null;
        try {
            var filterType=Class.forName("com.simibubi.create.foundation.blockEntity.behaviour.filtering.FilteringBehaviour").getField("TYPE");
            var filter=saw.getClass().getMethod("getBehaviour",filterType.getType()).invoke(saw,filterType.get(null));
            if(filter==null || !ItemStack.isSameItemSameComponents(output,(ItemStack)filter.getClass().getMethod("getFilter").invoke(filter))) return null;
            var vec=(net.minecraft.world.phys.Vec3)saw.getClass().getMethod("getItemMovementVec").invoke(saw);
            var dest=pos.relative(Direction.getNearest(vec));
            if(!level.isLoaded(dest) || !bot.canInteractWithBlock(dest,0) || !level.mayInteract(bot,dest)
                || !Protection.canUse(bot,dest) || !level.isEmptyBlock(dest.above())
                || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(dest).getBlock()).toString().equals("create:depot")) return null;
            return level.getBlockEntity(dest);
        } catch(ReflectiveOperationException e) { return null; }
    }

    private static IItemHandler depot(BotPlayer bot,BlockEntity receiver) {
        return bot.serverLevel().getCapability(Capabilities.ItemHandler.BLOCK,receiver.getBlockPos(),Direction.UP);
    }

    // The drain transports items straight across to a depot opposite the insertion face.
    private static BlockEntity drainOutput(BotPlayer bot,BlockPos pos) {
        var level=bot.serverLevel();
        for(var side:Direction.Plane.HORIZONTAL) {
            var dest=pos.relative(side);
            if(level.isLoaded(dest) && BuiltInRegistries.BLOCK.getKey(level.getBlockState(dest).getBlock()).toString().equals("create:depot")
                    && level.isEmptyBlock(dest.above()) && level.mayInteract(bot,dest) && Protection.canUse(bot,dest))
                return level.getBlockEntity(dest);
        }
        return null;
    }

    // Only a designated recipe supply may turn carried bottles into a measured fluid draw.
    @SuppressWarnings("unchecked")
    static CreateProcessing supplyDrain(BotPlayer bot,Order order,java.util.function.Predicate<ItemStack> filter,List<Order> fetch) {
        var pos=order.pos;
        if(!order.supply || order.resume==null || order.resume.type!=Order.Type.CRAFT || order.batchFluid<=0
                || order.batchFluid>1000 || !empty(bot,pos,Station.DRAIN)) return null;
        var tank=BucketPort.accessibleTank(bot,pos);
        if(tank==null || tank.getTanks()!=1) return null;
        var stock=tank.getFluidInTank(0);
        var type=(net.minecraft.world.item.crafting.RecipeType<Recipe<net.minecraft.world.item.crafting.SingleRecipeInput>>)
            BuiltInRegistries.RECIPE_TYPE.get(net.minecraft.resources.ResourceLocation.parse("create:emptying"));
        if(type==null) return null;
        var inv=bot.getInventory();
        var candidates=new ArrayList<>(inv.items);
        int carried=candidates.size();
        candidates.addAll(Packs.contents(bot));
        int local=candidates.size();
        // Resolve only inputs of actual drain recipes. A large supply tag can include thousands of unrelated items.
        var routes=bot.record.supplies.supplyItems(bot,order);
        if(!routes.isEmpty()) {
            var seen=new java.util.HashSet<String>();
            for(var holder:bot.serverLevel().getRecipeManager().getAllRecipesFor(type)) {
                var ingredients=holder.value().getIngredients();
                if(ingredients.size()!=1) continue;
                for(var option:ingredients.getFirst().getItems()) {
                    String id=BuiltInRegistries.ITEM.getKey(option.getItem()).toString();
                    if(routes.contains(id) && RecipeSupplies.plain(option) && seen.add(id)) candidates.add(option.copyWithCount(1));
                }
            }
        }
        for(int i=0;i<candidates.size();i++) {
            var input=candidates.get(i);
            if(!RecipeSupplies.plain(input) || Packs.isPack(input)) continue;
            var match=bot.serverLevel().getRecipeManager().getRecipeFor(type,
                new net.minecraft.world.item.crafting.SingleRecipeInput(input.copyWithCount(1)),bot.serverLevel());
            if(match.isEmpty()) continue;
            var recipe=match.get().value();
            if(!ItemStack.matches(recipe.getResultItem(bot.level().registryAccess()),new ItemStack(Items.GLASS_BOTTLE))) continue;
            try {
                var outputs=(List<?>)recipe.getClass().getMethod("getRollableResults").invoke(recipe);
                if(outputs.size()!=1 || (float)outputs.getFirst().getClass().getMethod("getChance").invoke(outputs.getFirst())!=1f) continue;
                var fluid=(FluidStack)recipe.getClass().getMethod("getResultingFluid").invoke(recipe);
                if(fluid.isEmpty() || !stock.isEmpty() && !FluidStack.isSameFluidSameComponents(stock,fluid)) continue;
                var full=fluid.copyWithAmount(1000);
                var bucket=FluidUtil.getFilledBucket(full);
                if(bucket.isEmpty() || !filter.test(bucket)
                        || !FluidStack.matches(full,FluidUtil.getFluidContained(bucket.copy()).orElse(FluidStack.EMPTY))) continue;
                for(var stack:inv.items) {
                    if(!jerrycan(stack)) continue;
                    var can=FluidUtil.getFluidHandler(stack.copy()).orElse(null);
                    if(can==null) continue;
                    int missing=order.batchFluid-can.drain(full,IFluidHandler.FluidAction.SIMULATE).getAmount();
                    if(missing<=stock.getAmount() || can.fill(fluid.copyWithAmount(missing),IFluidHandler.FluidAction.SIMULATE)!=missing) continue;
                    int required=Math.ceilDiv(missing-stock.getAmount(),fluid.getAmount());
                    int held=candidates.subList(0,local).stream().filter(s->ItemStack.isSameItemSameComponents(input,s))
                        .mapToInt(ItemStack::getCount).sum();
                    if(i>=local) {
                        if(held>=required || !drainFits(bot,pos,input,new ItemStack(Items.GLASS_BOTTLE))) continue;
                        String id=BuiltInRegistries.ITEM.getKey(input.getItem()).toString();
                        // Record attempts on this withdrawal so an empty route cannot loop.
                        var request=bot.record.supplies.supply(bot,order,input,id,required-held);
                        if(request==null || pos.equals(request.pos) && !request.handheld && !request.ender) continue;
                        fetch.add(request);
                        return null;
                    }
                    if(held<required) continue;
                    if(i<carried) return start(bot,pos,i,Station.DRAIN,recipe,Items.GLASS_BOTTLE);
                    var sample=input.copyWithCount(1);
                    if(Packs.fetch(bot,s->ItemStack.isSameItemSameComponents(sample,s),1)!=1) return null;
                    for(int slot=0;slot<carried;slot++)
                        if(ItemStack.isSameItemSameComponents(sample,inv.getItem(slot)))
                            return start(bot,pos,slot,Station.DRAIN,recipe,Items.GLASS_BOTTLE);
                    return null;
                }
            } catch(ReflectiveOperationException e) { return null; }
        }
        return null;
    }

    private static boolean drainFits(BotPlayer bot,BlockPos pos,ItemStack input,ItemStack output) {
        var tank=BucketPort.accessibleTank(bot,pos);
        if(tank==null || tank.getTanks()!=1) return false;
        try {
            var util=Class.forName("com.simibubi.create.content.fluids.transfer.GenericItemEmptying");
            var pair=util.getMethod("emptyItem",net.minecraft.world.level.Level.class,ItemStack.class,boolean.class)
                .invoke(null,bot.level(),input.copyWithCount(1),true);
            var fluid=(FluidStack)pair.getClass().getMethod("getFirst").invoke(pair);
            var result=(ItemStack)pair.getClass().getMethod("getSecond").invoke(pair);
            var stock=tank.getFluidInTank(0);
            return ItemStack.matches(result,output) && !fluid.isEmpty()
                && (stock.isEmpty() || FluidStack.isSameFluidSameComponents(fluid,stock))
                && fluid.getAmount()<=tank.getTankCapacity(0)-stock.getAmount();
        } catch(ReflectiveOperationException e) { return false; }
    }

    private static IItemHandler port(BotPlayer bot, BlockPos pos, Station station) {
        var level = bot.serverLevel();
        if (!level.isLoaded(pos) || !Protection.canUse(bot, pos) || !level.mayInteract(bot, pos)
                || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString().equals(station.item)) return null;
        if(station==Station.DRAIN) {
            var receiver=drainOutput(bot,pos);
            if(receiver==null) return null;
            var offset=pos.subtract(receiver.getBlockPos());
            return level.getCapability(Capabilities.ItemHandler.BLOCK,pos,Direction.fromDelta(offset.getX(),0,offset.getZ()));
        }
        if (station == Station.PRESS || station == Station.SPOUT || station.basin()) {
            var top = pos.above(2);
            if (!level.isEmptyBlock(pos.above()) || !Protection.canUse(bot, top) || !level.mayInteract(bot, top)
                    || !BuiltInRegistries.BLOCK.getKey(level.getBlockState(top).getBlock()).toString().equals(station==Station.SPOUT?"create:spout":station==Station.MIXER?"create:mechanical_mixer":"create:mechanical_press")) return null;
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    // Require a dedicated downward chute and barrel so drops never need to be
    // chased into the wheels. Read the controller state again before collecting.
    private static BlockEntity crusherBarrel(BotPlayer bot,BlockPos pos,boolean idle) {
        var level=bot.serverLevel();
        var chute=level.getBlockEntity(pos.below());
        var controller=level.getBlockEntity(pos);
        var barrel=level.getBlockEntity(pos.below(2));
        if (controller==null || chute==null || !(barrel instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity box)
                || !box.canOpen(bot) || !Protection.canUse(bot,pos.below()) || !Protection.canUse(bot,pos.below(2))
                || !level.mayInteract(bot,pos.below()) || !level.mayInteract(bot,pos.below(2))
                || !BuiltInRegistries.BLOCK.getKey(chute.getBlockState().getBlock()).toString().equals("create:chute")
                || controller.getBlockState().getOptionalValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.FACING)
                    .orElse(Direction.UP)!=Direction.DOWN) return null;
        try {
            if (chute.getBlockState().getBlock().getClass().getMethod("getFacing",net.minecraft.world.level.block.state.BlockState.class)
                    .invoke(chute.getBlockState().getBlock(),chute.getBlockState()) != Direction.DOWN
                    || (float)chute.getClass().getMethod("getItemMotion").invoke(chute) >= 0) return null;
            var type=controller.getClass();
            var valid=(net.minecraft.world.level.block.state.properties.BooleanProperty)controller.getBlockState().getBlock()
                .getClass().getField("VALID").get(null);
            if (!controller.getBlockState().getValue(valid) || type.getField("crushingspeed").getFloat(controller)<=0
                    || (boolean)type.getMethod("hasEntity").invoke(controller)) return null;
            if (idle && (!box.isEmpty() || (boolean)type.getMethod("isOccupied").invoke(controller)
                    || !chuteEmpty(chute))) return null;
            return barrel;
        } catch (ReflectiveOperationException e) { return null; }
    }

    private static boolean chuteEmpty(BlockEntity chute) throws ReflectiveOperationException {
        return ((ItemStack)chute.getClass().getMethod("getItem").invoke(chute)).isEmpty();
    }

    static boolean empty(BotPlayer bot, BlockPos pos, Station station) {
        var handler = port(bot, pos, station);
        if (handler == null || handler.getSlots() == 0) return false;
        for (int i = 0; i < handler.getSlots(); i++)
            if (!handler.getStackInSlot(i).isEmpty()) return false;
        if (station==Station.DRAIN) {
            var receiver=drainOutput(bot,pos);
            if(receiver==null) return false;
            var dest=depot(bot,receiver);
            if(dest==null || dest.getSlots()==0) return false;
            for(int i=0;i<dest.getSlots();i++) if(!dest.getStackInSlot(i).isEmpty()) return false;
            return true;
        }
        if (station==Station.CRUSHER) return crusherBarrel(bot,pos,true)!=null;
        var motor = bot.level().getBlockEntity(station != Station.MILL && station != Station.SAW ? pos.above(2) : pos);
        if (motor == null) return false;
        if (station==Station.SPOUT) return BucketPort.accessibleTank(bot,pos.above(2))!=null;
        try {
            if (station.basin()) {
                var basin=bot.level().getBlockEntity(pos);
                if (basin==null) return false;
                for(String method:List.of("getInputInventory","getOutputInventory")) {
                    var items=(IItemHandler)basin.getClass().getMethod(method).invoke(basin);
                    for(int i=0;i<items.getSlots();i++) if(!items.getStackInSlot(i).isEmpty()) return false;
                }
                var state=bot.level().getBlockState(pos);
                var facing=(net.minecraft.world.level.block.state.properties.DirectionProperty)state.getBlock().getClass().getField("FACING").get(null);
                return state.getValue(facing)==Direction.DOWN && Math.abs((float)motor.getClass().getMethod("getSpeed").invoke(motor))>=(station==Station.MIXER ? 32 : 1);
            }
            return (float)motor.getClass().getMethod("getSpeed").invoke(motor) != 0;
        } catch (ReflectiveOperationException e) { return false; }
    }

    record Supply(ItemStack item, int batchFluid) {
        Supply(ItemStack item) { this(item,0); }
    }

    private static boolean ensureHeat(BotPlayer bot,BlockPos pos,BlockEntity basin,Recipe<?> recipe,int[] reserved,List<Supply> missingSupplies)
            throws ReflectiveOperationException {
        var level=bot.serverLevel();
        var state=level.getBlockState(pos);
        var read=basin.getClass().getMethod("getHeatLevelOf",net.minecraft.world.level.block.state.BlockState.class);
        var heat=read.invoke(null,state);
        var need=(Enum<?>)recipe.getClass().getMethod("getRequiredHeat").invoke(recipe);
        var sufficient=need.getClass().getMethod("testBlazeBurner",heat.getClass());
        if ((boolean)sufficient.invoke(need,heat)) return true;
        boolean superheat=need.name().equals("SUPERHEATED");
        String current=((Enum<?>)heat).name();
        boolean canFuel=superheat ? java.util.Set.of("SMOULDERING","FADING","KINDLED").contains(current)
            : need.name().equals("HEATED") && current.equals("SMOULDERING");
        if (!canFuel
                || !BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString().equals("create:blaze_burner")
                || !bot.canInteractWithBlock(pos,0) || !level.mayInteract(bot,pos) || !Protection.canUse(bot,pos)) return false;
        var burner=level.getBlockEntity(pos);
        if (burner==null || (boolean)burner.getClass().getMethod("isCreative").invoke(burner)) return false;
        var hit=level.clip(new net.minecraft.world.level.ClipContext(bot.getEyePosition(),pos.getCenter(),
            net.minecraft.world.level.ClipContext.Block.OUTLINE,net.minecraft.world.level.ClipContext.Fluid.NONE,bot));
        if (hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK || !hit.getBlockPos().equals(pos)) return false;

        var inv=bot.getInventory();
        java.util.function.Predicate<ItemStack> fuel=s->RecipeSupplies.plain(s) && (superheat
            ? BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals("create:blaze_cake")
            : s.is(Items.COAL) || s.is(Items.CHARCOAL));
        for (int pass=0;pass<2;pass++) {
            if (pass==1 && Packs.fetch(bot,fuel,1)==0) break;
            for (int i=0;i<reserved.length;i++) {
                var stack=inv.getItem(i);
                if (!fuel.test(stack) || stack.getCount()<=reserved[i]) continue;
                // Restore the slot layout used to reserve ingredients, even if the click fails.
                int hand=inv.selected;
                java.util.Collections.swap(inv.items,hand,i);
                try {
                    if (!Clicks.use(bot,pos,hit.getDirection())) return false;
                } finally {
                    java.util.Collections.swap(inv.items,hand,i);
                    inv.setChanged();
                }
                return (boolean)sufficient.invoke(need,read.invoke(null,level.getBlockState(pos)));
            }
        }
        // Only request fuel when the burner is usable and actually needs it.
        if(superheat) {
            var cake=BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("create:blaze_cake"));
            if(cake!=Items.AIR) missingSupplies.add(new Supply(new ItemStack(cake)));
        } else {
            missingSupplies.add(new Supply(new ItemStack(Items.COAL)));
            missingSupplies.add(new Supply(new ItemStack(Items.CHARCOAL)));
        }
        return false;
    }

    static boolean canCarryHoney(BotPlayer bot,int amount) {
        var bucket=BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse("create:honey_bucket")).getDefaultInstance();
        var honey=FluidUtil.getFluidContained(bucket).orElse(FluidStack.EMPTY);
        if(honey.isEmpty()) return false;
        for(var stack:bot.getInventory().items) {
            if(!jerrycan(stack)) continue;
            var can=FluidUtil.getFluidHandler(stack.copy()).orElse(null);
            if(can==null) continue;
            int missing=amount-can.drain(honey,IFluidHandler.FluidAction.SIMULATE).getAmount();
            if(missing>0 && can.fill(honey.copyWithAmount(missing),IFluidHandler.FluidAction.SIMULATE)==missing) return true;
        }
        return false;
    }

    static boolean jerrycan(ItemStack stack) {
        return stack.getCount()==1 && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("immersiveengineering:jerrycan");
    }

    // Meter partial batches through a can, even when a full bucket would overflow the machine.
    private static void refillCan(BotPlayer bot, SizedFluidIngredient need, int missing, List<Supply> missingBuckets,
                                  java.util.function.Predicate<ItemStack> canSupply) {
        var inv=bot.getInventory();
        for (var option:need.getFluids()) {
            if (option.isEmpty() || !option.getFluid().defaultFluidState().isSource()) continue;
            var full=option.copyWithAmount(net.neoforged.neoforge.fluids.FluidType.BUCKET_VOLUME);
            var bucket=FluidUtil.getFilledBucket(full);
            if (!RecipeSupplies.plain(bucket) || !FluidStack.matches(full,FluidUtil.getFluidContained(bucket.copy()).orElse(FluidStack.EMPTY))) continue;
            java.util.function.Predicate<ItemStack> refillable=s->{
                if (!jerrycan(s)) return false;
                var trial=FluidUtil.getFluidHandler(s.copy()).orElse(null);
                return trial!=null && trial.fill(full.copy(),IFluidHandler.FluidAction.EXECUTE)==full.getAmount()
                    && canSupply.test(trial.getContainer());
            };
            if (inv.items.stream().noneMatch(refillable)) Packs.fetch(bot,refillable,1);
            for (int i=0;i<inv.items.size();i++) {
                if (!refillable.test(inv.getItem(i))) continue;
                var can=FluidUtil.getFluidHandler(inv.getItem(i)).orElseThrow();
                if (BucketPort.transfer(bot,can,s->ItemStack.isSameItemSameComponents(s,bucket),true)==1) {
                    inv.setItem(i,can.getContainer());
                    inv.setChanged();
                    missingBuckets.clear();
                    return;
                }
                missingBuckets.add(new Supply(bucket,missing));
                break;
            }
        }
    }

    // The input tank must hold just the required fluid. Never drain or replace existing stock.
    private static boolean supplyFluid(BotPlayer bot,BlockPos pos,BlockEntity basin,Recipe<?> recipe,List<Supply> missingBuckets)
            throws ReflectiveOperationException {
        var needs=(List<?>)recipe.getClass().getMethod("getFluidIngredients").invoke(recipe);
        if(needs.isEmpty()) return (boolean)basin.getClass().getMethod("isEmpty").invoke(basin);
        if(needs.size()!=1 || !(needs.getFirst() instanceof SizedFluidIngredient need)) return false;
        var port=BucketPort.accessibleTank(bot,pos);
        IFluidHandler tanks=port;
        if (!BuiltInRegistries.BLOCK.getKey(basin.getBlockState().getBlock()).toString().equals("create:spout")) {
            var input=basin.getClass().getField("inputTank").get(basin);
            tanks=(IFluidHandler)input.getClass().getMethod("getCapability").invoke(input);
        }
        if(port==null || tanks==null) return false;
        FluidStack stock=FluidStack.EMPTY;
        for(int i=0;i<tanks.getTanks();i++) {
            var fluid=tanks.getFluidInTank(i);
            if(fluid.isEmpty()) continue;
            if(!stock.isEmpty()) return false;
            stock=fluid;
        }
        int total=0;
        for(int i=0;i<port.getTanks();i++) total+=port.getFluidInTank(i).getAmount();
        if(total!=stock.getAmount()) return false;
        // A fluid-only recipe starts immediately. Never claim prefilled stock or feed extra batches.
        boolean fluidOnly=recipe.getIngredients().isEmpty();
        if(fluidOnly && missingBuckets!=null && total!=0) return false;
        if(!stock.isEmpty() && need.test(stock)) return true;
        if(missingBuckets==null) return false;
        var existing=stock;
        int missing=need.amount()-existing.getAmount();
        if(missing<=0) return false;
        java.util.function.Predicate<ItemStack> canSupply=s->{
            if(!jerrycan(s)) return false;
            var source=FluidUtil.getFluidHandler(s.copy()).orElse(null);
            if(source==null) return false;
            var sample=source.drain(missing,IFluidHandler.FluidAction.SIMULATE);
            if(sample.getAmount()!=missing || !need.test(sample.copyWithAmount(need.amount()))
                || (!existing.isEmpty() && !FluidStack.isSameFluidSameComponents(existing,sample))) return false;
            return port.fill(sample,IFluidHandler.FluidAction.SIMULATE)==missing;
        };
        var inv=bot.getInventory();
        if(inv.items.stream().noneMatch(canSupply)) Packs.fetch(bot,canSupply,1);
        if(missing<net.neoforged.neoforge.fluids.FluidType.BUCKET_VOLUME && inv.items.stream().noneMatch(canSupply))
            refillCan(bot,need,missing,missingBuckets,canSupply);
        for(int i=0;i<inv.items.size();i++) {
            var stack=inv.getItem(i);
            if(!canSupply.test(stack)) continue;
            var source=FluidUtil.getFluidHandler(stack).orElseThrow();
            var moved=FluidUtil.tryFluidTransfer(port,source,missing,true);
            inv.setItem(i,source.getContainer());
            inv.setChanged();
            return moved.getAmount()==missing && supplyFluid(bot,pos,basin,recipe,null);
        }
        if(fluidOnly && missing!=net.neoforged.neoforge.fluids.FluidType.BUCKET_VOLUME) return false;
        if(BucketPort.transfer(bot,port,s->{
            if(!RecipeSupplies.plain(s)) return false;
            var fluid=FluidUtil.getFluidContained(s.copy()).orElse(FluidStack.EMPTY);
            return !fluid.isEmpty() && need.test(fluid)
                && (existing.isEmpty() || FluidStack.isSameFluidSameComponents(existing,fluid));
        },true)==1) return supplyFluid(bot,pos,basin,recipe,null);

        // Ask designated storage only for buckets that can actually empty into this basin.
        for(var option:need.getFluids()) {
            if(option.isEmpty() || !option.getFluid().defaultFluidState().isSource()) continue;
            var full=option.copyWithAmount(net.neoforged.neoforge.fluids.FluidType.BUCKET_VOLUME);
            if(!need.test(full) || !existing.isEmpty() && !FluidStack.isSameFluidSameComponents(existing,full)
                || port.fill(full,IFluidHandler.FluidAction.SIMULATE)!=full.getAmount()) continue;
            var bucket=FluidUtil.getFilledBucket(full);
            if(RecipeSupplies.plain(bucket) && FluidStack.matches(full,FluidUtil.getFluidContained(bucket.copy()).orElse(FluidStack.EMPTY)))
                missingBuckets.add(new Supply(bucket));
        }
        return false;
    }

    static CreateProcessing fill(BotPlayer bot,BlockPos pos,Recipe<?> recipe,net.minecraft.world.item.Item item,List<Supply> missing) {
        var top=pos.above(2);
        if (!empty(bot,pos,Station.SPOUT) || !bot.canInteractWithBlock(pos,0) || !bot.canInteractWithBlock(top,0)) return null;
        var spout=bot.level().getBlockEntity(top);
        var depot=port(bot,pos,Station.SPOUT);
        if (spout==null || depot==null || !depot.insertItem(0,new ItemStack(item),true).isEmpty()) return null;
        try {
            if (!supplyFluid(bot,top,spout,recipe,missing)) return null;
        } catch (ReflectiveOperationException e) { return null; }
        var inv=bot.getInventory();
        for (int i=0;i<inv.items.size();i++) {
            var stack=inv.getItem(i);
            if (stack.is(item) && RecipeSupplies.plain(stack)) return start(bot,pos,i,Station.SPOUT,recipe,recipe.getResultItem(bot.level().registryAccess()).getItem());
        }
        return null;
    }

    static CreateProcessing processBasin(BotPlayer bot,BlockPos pos,Station station,Recipe<?> recipe,List<net.minecraft.world.item.Item> inputs,List<Supply> missingSupplies) {
        if (!empty(bot,pos,station) || !bot.canInteractWithBlock(pos,0)) return null;
        var basin=bot.level().getBlockEntity(pos);
        var output=recipe.getResultItem(bot.level().registryAccess()).copy();
        var port=port(bot,pos,station);
        if (port==null || basin==null) return null;
        try {
            var filter=basin.getClass().getMethod("getFilter").invoke(basin);
            if (!(boolean)filter.getClass().getMethod("test",ItemStack.class).invoke(filter,output)) return null;
        } catch (ReflectiveOperationException e) { return null; }

        // Reserve real carried stacks, then simulate each distinct insert before spending any.
        var inv=bot.getInventory();
        var reserved=new int[inv.items.size()];
        var groups=new java.util.LinkedHashMap<net.minecraft.world.item.Item,Integer>();
        for (var item:inputs) {
            int i=0;
            while (i<reserved.length && (!inv.getItem(i).is(item) || !RecipeSupplies.plain(inv.getItem(i))
                    || reserved[i]>=inv.getItem(i).getCount())) i++;
            if (i==reserved.length || inv.getItem(i).hasCraftingRemainingItem() || output.is(item)) return null;
            reserved[i]++;
            groups.merge(item,1,Integer::sum);
        }
        // BasinInventory accepts only the first empty slot. Simulation leaves it empty.
        for (var group:groups.entrySet()) {
            if (!port.insertItem(0,new ItemStack(group.getKey(),group.getValue()),true).isEmpty()) return null;
        }
        try {
            if (inputs.isEmpty()) {
                if (station!=Station.COMPACTOR || !recipe.getIngredients().isEmpty()
                        || ((List<?>)recipe.getClass().getMethod("getFluidIngredients").invoke(recipe)).size()!=1
                        || !ensureHeat(bot,pos.below(),basin,recipe,reserved,missingSupplies)
                        || !supplyFluid(bot,pos,basin,recipe,missingSupplies)) return null;
                return new CreateProcessing(pos,station,basin,output,List.of(output),bot.level().getGameTime()+1200);
            }
            if (!supplyFluid(bot,pos,basin,recipe,missingSupplies) || !ensureHeat(bot,pos.below(),basin,recipe,reserved,missingSupplies)
                    || !empty(bot,pos,station) || !supplyFluid(bot,pos,basin,recipe,null)) return null;
        } catch (ReflectiveOperationException e) { return null; }
        int slot=0;
        for (var group:groups.entrySet()) {
            var stack=new ItemStack(group.getKey(),group.getValue());
            int left=port.insertItem(slot++,stack,false).getCount();
            int used=group.getValue()-left;
            for (int i=0;i<reserved.length && used>0;i++) if (reserved[i]>0 && inv.getItem(i).is(group.getKey())) {
                int n=Math.min(used,reserved[i]);
                inv.removeItem(i,n);
                used-=n;
            }
            if (left>0) return new CreateProcessing(pos,station,basin,output,List.of(output),0);
        }
        return new CreateProcessing(pos,station,basin,output,List.of(output),bot.level().getGameTime()+1200);
    }

    static CreateProcessing start(BotPlayer bot, BlockPos pos, int slot, Station station, Recipe<?> recipe, net.minecraft.world.item.Item target) {
        if (!empty(bot, pos, station) || !bot.canInteractWithBlock(pos, 0)) return null;
        var handler = port(bot, pos, station);
        var inv = bot.getInventory();
        var input = inv.getItem(slot);
        var output = recipe.getResultItem(bot.level().registryAccess()).copy();
        var possible = new ArrayList<ItemStack>();
        try {
            var rolls = (List<?>)recipe.getClass().getMethod("getRollableResults").invoke(recipe);
            for (var roll : rolls) possible.add(((ItemStack)roll.getClass().getMethod("getStack").invoke(roll)).copy());
        } catch (ReflectiveOperationException e) { return null; }
        BlockEntity receiver=null;
        if (station==Station.DRAIN) {
            receiver=drainOutput(bot,pos);
            if(receiver==null || !bot.canInteractWithBlock(receiver.getBlockPos(),0)
                    || !drainFits(bot,pos,input,output)) return null;
        }
        if (station==Station.CRUSHER) {
            receiver=crusherBarrel(bot,pos,true);
            if (receiver==null || MechanicalGrid.output(bot,receiver)==null || bot.getBoundingBox().intersects(new net.minecraft.world.phys.AABB(pos))) return null;
        }
        if(station==Station.SAW) {
            receiver=sawReceiver(bot,pos,output);
            if(receiver==null || possible.size()!=1) return null;
            var dest=depot(bot,receiver);
            if(dest==null || dest.getSlots()==0) return null;
            for(int i=0;i<dest.getSlots();i++) if(!dest.getStackInSlot(i).isEmpty()) return null;
        }
        if (handler == null || input.isEmpty() || possible.isEmpty()
                || !ItemStack.matches(possible.getFirst(), output)) return null;
        if (!output.is(target) || input.is(target)
                || !handler.insertItem(0, input.copyWithCount(1), false).isEmpty()) return null;
        inv.removeItem(slot, 1);
        return new CreateProcessing(pos, station, bot.level().getBlockEntity(pos), output, possible, bot.level().getGameTime() + 1200,receiver);
    }

    static CreateProcessing finishAssembly(BotPlayer bot, BlockPos pos, int slot, ItemStack output) {
        if (!empty(bot, pos, Station.PRESS) || !bot.canInteractWithBlock(pos, 0)) return null;
        var handler = port(bot, pos, Station.PRESS);
        var inv = bot.getInventory();
        var work = inv.getItem(slot);
        if (handler == null || work.isEmpty() || !handler.insertItem(0, work.copyWithCount(1), false).isEmpty())
            return null;
        inv.removeItem(slot, 1);
        return new CreateProcessing(pos, Station.PRESS, bot.level().getBlockEntity(pos), output,
            List.of(output), bot.level().getGameTime() + 1200);
    }

    /** Return actual primary yield, NO_DROP for a completed miss, zero while processing, or -1 on interruption. */
    int collect(BotPlayer bot) {
        if (bot.level().getGameTime() >= deadline || !bot.canInteractWithBlock(pos, 0)) return -1;
        var handler = station==Station.GRID ? MechanicalGrid.output(bot,receiver) : port(bot, pos, station);
        if (handler == null || bot.level().getBlockEntity(pos) != machine) return -1;
        if (station==Station.CRUSHER) {
            if (receiver==null || receiver!=crusherBarrel(bot,pos,false)) return -1;
            for(int i=0;i<handler.getSlots();i++) if(!handler.getStackInSlot(i).isEmpty()) return 0;
            try {
                if (!chuteEmpty(bot.level().getBlockEntity(pos.below()))) return 0;
            } catch (ReflectiveOperationException e) { return -1; }
            handler=MechanicalGrid.output(bot,receiver);
            if (handler==null) return -1;
        }
        if(station==Station.SAW || station==Station.DRAIN) {
            if(receiver==null || receiver!=(station==Station.SAW?sawReceiver(bot,pos,output):drainOutput(bot,pos))
                || !bot.canInteractWithBlock(receiver.getBlockPos(),0)) return -1;
            for(int i=0;i<handler.getSlots();i++) if(!handler.getStackInSlot(i).isEmpty()) return 0;
            handler=depot(bot,receiver);
            if(handler==null) return -1;
        }
        if ((station == Station.PRESS || station == Station.SPOUT) && !handler.getStackInSlot(0).isEmpty()
                && !ItemStack.isSameItemSameComponents(output, handler.getStackInSlot(0))) return 0;
        if (station.basin()) {
            try {
                var input=(IItemHandler)machine.getClass().getMethod("getInputInventory").invoke(machine);
                for (int i=0;i<input.getSlots();i++) if (!input.getStackInSlot(i).isEmpty()) return 0;
            } catch (ReflectiveOperationException e) { return -1; }
        }
        return collectOutputs(bot,handler,output,possible,false);
    }

    static int collectOutputs(BotPlayer bot,IItemHandler handler,ItemStack output,List<ItemStack> possible,boolean chance) {
        int primary = 0;
        var pending = new ArrayList<ItemStack>(possible);
        for (int i = 0; i < handler.getSlots(); i++) {
            var available = handler.extractItem(i, Integer.MAX_VALUE, true);
            if (available.isEmpty()) continue;
            if (ItemStack.isSameItemSameComponents(output, available)) primary += available.getCount();
            // Refuse foreign stock, including more of an output than one roll can generate.
            int remaining = available.getCount();
            for (int j = 0; j < pending.size() && remaining > 0; j++) {
                var stack = pending.get(j);
                if (!ItemStack.isSameItemSameComponents(stack, available)) continue;
                int take = Math.min(remaining, stack.getCount());
                pending.set(j, stack.copyWithCount(stack.getCount() - take));
                remaining -= take;
            }
            if (remaining > 0) return -1;
        }
        if (!chance && primary < output.getCount()) return 0;
        int received = 0;
        for (int i = 0; i < handler.getSlots(); i++) {
            var actual = handler.extractItem(i, Integer.MAX_VALUE, false);
            if (actual.isEmpty()) continue;
            if (ItemStack.isSameItemSameComponents(output, actual)) received += actual.getCount();
            bot.getInventory().placeItemBackInInventory(actual);
        }
        if(received!=primary) return -1;
        return received==0 ? NO_DROP : received;
    }
}
