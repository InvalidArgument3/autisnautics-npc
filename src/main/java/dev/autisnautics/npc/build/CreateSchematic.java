package dev.autisnautics.npc.build;

import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.Protection;
import java.lang.reflect.Proxy;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;

/** Snapshot Create's transformed targets, never its inventories, entities or block entity data. */
public record CreateSchematic(String dimension, BuildPlan plan, int skipped, List<Part> parts, Set<BlockPos> targets) {
    public record Part(BlockPos pos,Item item,int count) {}

    private static CreateSchematic snapshot(String dimension,BuildPlan plan,int skipped,List<Part> parts) {
        var positions=new HashSet<BlockPos>();
        for(var c:plan) positions.add(c.pos());
        for(var part:parts) positions.add(part.pos);
        return new CreateSchematic(dimension,plan,skipped,List.copyOf(parts),Set.copyOf(positions));
    }
    private static final String PRINTER="com.simibubi.create.content.schematics.SchematicPrinter";
    private static final int LIMIT=16384;

    private static Object component(ItemStack stack,String name) throws ReflectiveOperationException {
        var field=Class.forName("com.simibubi.create.AllDataComponents").getField("SCHEMATIC_"+name);
        return stack.get((DataComponentType<?>)field.get(null));
    }

    public static boolean deployed(ItemStack stack) {
        String id=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        if(!id.equals("create:schematic") && !id.equals("create_pattern_schematics:pattern_schematic")) return false;
        try { return Boolean.TRUE.equals(component(stack,"DEPLOYED")) && component(stack,"ANCHOR") instanceof BlockPos; }
        catch(ReflectiveOperationException | LinkageError e) { return false; }
    }

    public static ItemStack fromInventory(BotPlayer bot,BlockPos p) {
        var level=bot.serverLevel();
        if(!level.isLoaded(p) || !level.mayInteract(bot,p) || !Protection.canUse(bot,p)) return ItemStack.EMPTY;
        var handler=level.getCapability(Capabilities.ItemHandler.BLOCK,p,null);
        if(handler==null) return ItemStack.EMPTY;
        for(int i=0;i<Math.min(256,handler.getSlots());i++) {
            var stack=handler.getStackInSlot(i);
            if(deployed(stack)) return stack.copy();
        }
        return ItemStack.EMPTY;
    }

    private static Vec3i cloneSetting(ItemStack stack,String key) throws ReflectiveOperationException {
        var components=Class.forName("com.cak.pattern_schematics.registry.PatternSchematicsDataComponents");
        var type=(DataComponentType<?>)components.getField("SCHEMATIC_CLONE_"+key).get(null);
        return stack.get(type) instanceof Vec3i value ? value : Vec3i.ZERO;
    }

    // The add-on expands all copies inside loadSchematic, before the printer iteration limit applies.
    private static void checkBounds(ItemStack stack) throws ReflectiveOperationException {
        boolean pattern=BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("create_pattern_schematics:pattern_schematic");
        var min=pattern?cloneSetting(stack,"SCALE_MIN"):Vec3i.ZERO;
        var max=pattern?cloneSetting(stack,"SCALE_MAX"):Vec3i.ZERO;
        var gap=pattern?cloneSetting(stack,"OFFSET"):Vec3i.ZERO;
        if(!(component(stack,"BOUNDS") instanceof Vec3i size)) {
            if(pattern) throw new IllegalArgumentException("Missing pattern dimensions.");
            return;
        }
        long volume=1, work=1;
        for(var axis:net.minecraft.core.Direction.Axis.values()) {
            long length=size.get(axis);
            long repeats=Math.abs((long)max.get(axis)-min.get(axis));
            if(length<1 || length>512 || repeats>511 || Math.abs((long)min.get(axis))>511
                    || Math.abs((long)max.get(axis))>511 || Math.abs((long)gap.get(axis))>512)
                throw new IllegalArgumentException("Split this large schematic into smaller sections.");
            long extent=length+repeats*Math.abs(length+gap.get(axis));
            volume*=extent;
            work*=length*(repeats+1);
            if(extent>512 || volume>262144 || work>262144)
                throw new IllegalArgumentException("Split this large schematic into smaller sections.");
        }
    }

    public static Order order(ServerLevel level,ItemStack stack) {
        if(!deployed(stack)) throw new IllegalArgumentException("I need a deployed Create schematic.");
        try {
            checkBounds(stack);
            var c=Class.forName(PRINTER);
            var printer=c.getConstructor().newInstance();
            c.getMethod("loadSchematic",ItemStack.class,Level.class,boolean.class).invoke(printer,stack.copy(),level,true);
            if(!(boolean)c.getMethod("isLoaded").invoke(printer) || (boolean)c.getMethod("isErrored").invoke(printer)
                    || (boolean)c.getMethod("isWorldEmpty").invoke(printer))
                throw new IllegalArgumentException("Create could not load the uploaded schematic.");
            var anchor=(BlockPos)c.getMethod("getAnchor").invoke(printer);
            var block=Class.forName(PRINTER+"$BlockTargetHandler");
            var entity=Class.forName(PRINTER+"$EntityTargetHandler");
            var handle=c.getMethod("handleCurrentTarget",block,entity);
            var advance=c.getMethod("advanceCurrentPos");
            var requirement=c.getMethod("getCurrentRequirement");
            var cells=new LinkedHashMap<BlockPos,BlockState>();
            var parts=new ArrayList<Part>();
            int[] skipped={0};
            Object onBlock=Proxy.newProxyInstance(c.getClassLoader(),new Class<?>[]{block},(proxy,m,args)->{
                var p=((BlockPos)args[0]).immutable();
                var state=(BlockState)args[1];
                if(state.isAir() || BuildPlan.isUpperHalf(state) || BuildPlan.isBedHead(state)) return null;
                if(!singleBlock(p,state,requirement.invoke(printer),parts)) skipped[0]++;
                else cells.put(p,state);
                return null;
            });
            Object onEntity=Proxy.newProxyInstance(c.getClassLoader(),new Class<?>[]{entity},(proxy,m,args)->{skipped[0]++;return null;});
            int visited=0;
            while((boolean)advance.invoke(printer)) {
                if(++visited>262144 || cells.size()+parts.size()>=LIMIT) throw new IllegalArgumentException("Split this large schematic into smaller sections.");
                handle.invoke(printer,onBlock,onEntity);
            }
            if(cells.isEmpty() && parts.isEmpty()) throw new IllegalArgumentException("No supported blocks in this schematic.");
            var data=snapshot(level.dimension().location().toString(),BuildPlan.targets(cells),skipped[0],parts);
            return Order.schematic(anchor,data);
        } catch(ReflectiveOperationException | LinkageError | java.lang.reflect.UndeclaredThrowableException e) {
            throw new IllegalArgumentException("Could not read Create schematic targets.",e);
        }
    }

    // Special placements (for example a path made from dirt) still have a bill of materials.
    private static boolean singleBlock(BlockPos pos,BlockState state,Object req,List<Part> parts) throws ReflectiveOperationException {
        var list=(List<?>)req.getClass().getMethod("getRequiredItems").invoke(req);
        if(list==null) return false;
        for(var part:list) {
            var stack=(ItemStack)part.getClass().getField("stack").get(part);
            if(stack.isEmpty() || !part.getClass().getField("usage").get(part).toString().equals("CONSUME")
                    || !ItemStack.isSameItemSameComponents(stack,stack.getItem().getDefaultInstance())) continue;
            if(list.size()==1 && stack.getItem() instanceof BlockItem && stack.is(state.getBlock().asItem())
                    && (stack.getCount()==1 || stack.getCount()==2 && new BuildPlan.Cell(pos,state).doubleSlab())) return true;
            parts.add(new Part(pos,stack.getItem(),stack.getCount()));
        }
        return false;
    }

    public CompoundTag save() {
        var tag=new CompoundTag();
        tag.putString("dimension",dimension);
        tag.putInt("skipped",skipped);
        var list=new ListTag();
        for(var cell:plan) {
            var entry=NbtUtils.writeBlockState(cell.state());
            entry.putLong("at",cell.pos().asLong());
            list.add(entry);
        }
        tag.put("targets",list);
        var extra=new ListTag();
        for(var part:parts) {
            var entry=new CompoundTag();
            entry.putLong("at",part.pos.asLong());
            entry.putString("item",BuiltInRegistries.ITEM.getKey(part.item).toString());
            entry.putInt("count",part.count);
            extra.add(entry);
        }
        tag.put("parts",extra);
        return tag;
    }

    public static CreateSchematic load(CompoundTag tag) {
        var cells=new LinkedHashMap<BlockPos,BlockState>();
        for(var t:tag.getList("targets",Tag.TAG_COMPOUND)) {
            var entry=(CompoundTag)t;
            var state=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),entry);
            if(state.getBlock().asItem() instanceof BlockItem) cells.put(BlockPos.of(entry.getLong("at")),state);
        }
        var parts=new ArrayList<Part>();
        for(var t:tag.getList("parts",Tag.TAG_COMPOUND)) {
            var entry=(CompoundTag)t;
            var id=net.minecraft.resources.ResourceLocation.tryParse(entry.getString("item"));
            if(id!=null) BuiltInRegistries.ITEM.getOptional(id).ifPresent(item->
                parts.add(new Part(BlockPos.of(entry.getLong("at")),item,entry.getInt("count"))));
        }
        return snapshot(tag.getString("dimension"),BuildPlan.targets(cells),tag.getInt("skipped"),parts);
    }
}
