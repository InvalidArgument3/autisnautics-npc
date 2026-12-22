package dev.autisnautics.npc.llm;

import com.google.gson.*;
import dev.autisnautics.npc.ai.InventoryHelper;
import dev.autisnautics.npc.ai.Order;
import dev.autisnautics.npc.bot.BotPlayer;
import dev.autisnautics.npc.compat.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.capabilities.Capabilities;
import java.util.*;

/** All world reads and mutations run on the server thread, including at replay. */
final class Primitives {
    private final BotPlayer bot;
    private final BlockPos anchor;
    Primitives(BotPlayer bot) { this.bot=bot; anchor=bot.blockPosition(); }

    static Item item(String id) {
        var i=BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow();
        if(i==Items.AIR) throw new IllegalArgumentException("Air is not an item");
        return i;
    }
    private BlockPos position(JsonObject s) {
        var p=s.has("dx") ? anchor.offset(Program.integer(s,"dx",-128,128),Program.integer(s,"dy",-128,128),
            Program.integer(s,"dz",-128,128)) : new BlockPos(Program.integer(s,"x",-30000000,30000000),
            Program.integer(s,"y",-2048,2048),Program.integer(s,"z",-30000000,30000000));
        if(!bot.blockPosition().closerThan(p,129) || !bot.level().hasChunkAt(p) || !bot.level().isInWorldBounds(p))
            throw new IllegalArgumentException("Outside loaded range");
        return p;
    }
    private void access(BlockPos p) {
        if(!Protection.canUse(bot,p) || Protection.protectedTerrain(bot,p))
            throw new IllegalArgumentException("Protected target");
    }
    static int rpm(Object entity) {
        if(entity==null || !entity.getClass().getName().startsWith("com.simibubi.create.")) return 0;
        try { return Math.round(((Number)entity.getClass().getMethod("getSpeed").invoke(entity)).floatValue()); }
        catch(ReflectiveOperationException | ClassCastException ignored) { return 0; }
    }
    private JsonObject inspect(BlockPos p) {
        access(p);
        var level=bot.level();
        var state=level.getBlockState(p);
        var result=new JsonObject();
        result.addProperty("state",state.toString());
        result.addProperty("rpm",rpm(level.getBlockEntity(p)));
        var slots=level.getCapability(Capabilities.ItemHandler.BLOCK,p,Direction.UP);
        result.addProperty("slots",slots==null?0:slots.getSlots());
        var fluid=level.getCapability(Capabilities.FluidHandler.BLOCK,p,Direction.UP);
        result.addProperty("fluid",fluid==null || fluid.getTanks()==0?0:fluid.getFluidInTank(0).getAmount());
        return result;
    }
    JsonObject machine(BlockPos p){
        if(!bot.blockPosition().closerThan(p,129) || !bot.level().hasChunkAt(p) || !bot.level().isInWorldBounds(p))
            throw new IllegalArgumentException("Outside loaded range");
        var result=inspect(p);
        var level=bot.level();
        var energy=level.getCapability(Capabilities.EnergyStorage.BLOCK,p,Direction.UP);
        if(energy!=null){
            result.addProperty("energy",energy.getEnergyStored());
            result.addProperty("capacity",energy.getMaxEnergyStored());
        }
        var inv=level.getCapability(Capabilities.ItemHandler.BLOCK,p,Direction.UP);
        if(inv!=null){
            var counts=new LinkedHashMap<String,Long>();
            for(int i=0;i<Math.min(inv.getSlots(),128);i++){
                var stack=inv.getStackInSlot(i);
                if(!stack.isEmpty())counts.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),(long)stack.getCount(),Long::sum);
            }
            result.add("contents",new Gson().toJsonTree(counts));
            result.addProperty("partial",inv.getSlots()>128);
        }
        result.addProperty("at",p.toShortString());
        return result;
    }
    public String observe(JsonObject s){
        String source=s.get("source").getAsString();
        String answer=switch(source){
            case "machine" -> machine(position(s)).toString();
            case "catalog" -> {
                String term=s.get("text").getAsString().strip().toLowerCase(Locale.ROOT).replace(' ','_');
                if(!term.matches("[a-z0-9_:/.-]{2,70}"))throw new IllegalArgumentException();
                var results=new ArrayList<String>();
                for(var key:BuiltInRegistries.ITEM.keySet()){
                    if(key.toString().contains(term))results.add(key.toString());
                    if(results.size()==24)break;
                }
                yield "Registered item IDs "+results;
            }
            case "tools" -> {
                var tools=new ArrayList<String>();
                tools.add("inspect recipe(item), machine(x,y,z), surroundings, catalog(text)");
                tools.add("craft(item,count), gather(block,count,radius), goto(x,y,z), delegate(worker,item,count)");
                tools.add("reviewed skill actions: fish(dx,dy,dz,count), equip(item), place/use(item,dx,dy,dz)");
                if(net.neoforged.fml.ModList.get().isLoaded("ae2"))
                    tools.add("AE2 reviewed skill me_craft/empty_bucket/fill_bucket(item,count,dx,dy,dz) at a suitable terminal");
                if(net.neoforged.fml.ModList.get().isLoaded("create"))
                    tools.add("Create: inspect machine(x,y,z) for rpm, inspect recipe(item) for supported processing stations");
                if(s.has("x")){
                    var target=machine(position(s));
                    if(target.get("slots").getAsInt()>0)tools.add("deposit/withdraw(x,y,z,item,count) with "+target.get("slots")+" slots on top");
                    if(target.has("energy"))tools.add("watch energy X Y Z minimum");
                    if(target.get("fluid").getAsInt()>0)tools.add("watch fluid X Y Z minimum");
                }
                yield String.join(" | ",tools);
            }
            case "recipe" -> {
                var key=BuiltInRegistries.ITEM.getKey(item(s.get("item").getAsString()));
                yield dev.autisnautics.npc.bot.BotManager.get().crafting.describeOutput(bot.serverLevel().getServer(),key.toString());
            }
            case "surroundings" -> {
                var found=new ArrayList<String>();
                for(var pos:BlockPos.betweenClosed(anchor.offset(-4,-2,-4),anchor.offset(4,2,4))){
                    if(found.size()>=16)break;
                    if(!bot.level().hasChunkAt(pos))continue;
                    var state=bot.level().getBlockState(pos);
                    var id=BuiltInRegistries.BLOCK.getKey(state.getBlock());
                    if(!state.hasBlockEntity() && !id.getPath().endsWith("_ore") && state.getFluidState().isEmpty())continue;
                    try{access(pos);}catch(IllegalArgumentException denied){continue;}
                    found.add(id+" at "+pos.toShortString());
                }
                yield bot.level().dimension().location()+" "+found+" hostiles="+readThreats();
            }
            default -> source+"="+read(s);
        };
        return answer.substring(0,Math.min(1500,answer.length()));
    }
    private int readThreats(){
        return bot.level().getEntities(bot,bot.getBoundingBox().inflate(12),e->e instanceof Enemy && e.isAlive()).size();
    }
    int measure(JsonObject goal){
        int value=read(goal);
        return goal.get("source").getAsString().equals("rpm")?Math.absExact(value):value;
    }
    String fieldContext(JsonObject goal){
        FieldGoal.validate(goal);
        return "Current reading "+measure(goal)+" at "+machine(position(goal));
    }
    int read(JsonObject s) {
        String source=s.get("source").getAsString();
        return switch(source) {
            case "stock" -> bot.getInventory().countItem(item(s.get("item").getAsString()));
            case "health" -> (int)bot.getHealth();
            case "threats" -> readThreats();
            case "harness" -> HarnessClimb.equipped(bot)?1:0;
            case "fuel" -> bot.getInventory().countItem(Items.COAL)+bot.getInventory().countItem(Items.CHARCOAL);
            case "recipe" -> bot.serverLevel().getRecipeManager().byKey(ResourceLocation.parse(s.get("item").getAsString())).isPresent()?1:0;
            case "slots","rpm","fluid" -> inspect(position(s)).get(source).getAsInt();
            case "energy" -> {
                var reading=machine(position(s));
                if(!reading.has("energy"))throw new IllegalArgumentException("No energy reading");
                yield reading.get("energy").getAsInt();
            }
            case "contents" -> {
                var id=BuiltInRegistries.ITEM.getKey(item(s.get("item").getAsString())).toString();
                var reading=machine(position(s));
                if(!reading.has("contents") || reading.get("partial").getAsBoolean())
                    throw new IllegalArgumentException("Storage unavailable or partial");
                var contents=reading.getAsJsonObject("contents");
                yield contents.has(id)?Math.toIntExact(contents.get(id).getAsLong()):0;
            }
            case "block" -> {
                var p=position(s);
                access(p);
                var block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(s.get("block").getAsString())).orElseThrow();
                yield bot.level().getBlockState(p).is(block)?1:0;
            }
            default -> throw new IllegalArgumentException("Unknown sensor");
        };
    }
    String describe(String id) {
        var key=ResourceLocation.parse(id);
        var product=item(id);
        var out=new JsonObject();
        out.addProperty("item",id);
        out.addProperty("stack",product.getDefaultInstance().getMaxStackSize());
        out.addProperty("block",BuiltInRegistries.BLOCK.containsKey(key));
        var recipe=bot.serverLevel().getRecipeManager().byKey(key).orElse(null);
        if(recipe!=null) {
            out.addProperty("type",BuiltInRegistries.RECIPE_TYPE.getKey(recipe.value().getType()).toString());
            var inputs=new JsonArray();
            for(var input:recipe.value().getIngredients()) {
                if(inputs.size()>=12) break;
                var choices=new JsonArray();
                for(var stack:input.getItems()) {
                    if(choices.size()>=3) break;
                    choices.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                }
                inputs.add(choices);
            }
            out.add("ingredients",inputs);
        }
        var nearby=new JsonArray();
        for(var p:BlockPos.betweenClosed(anchor.offset(-3,-1,-3),anchor.offset(3,2,3))) {
            if(nearby.size()>=8) break;
            if(!bot.level().hasChunkAt(p) || !bot.level().getBlockState(p).hasBlockEntity()) continue;
            try {
                var info=inspect(p.immutable());
                info.addProperty("offset",p.subtract(anchor).toShortString());
                nearby.add(info);
            } catch(RuntimeException ignored) {}
        }
        out.add("nearby",nearby);
        return out.toString();
    }
    Order order(JsonObject s,ServerPlayer player,boolean run) {
        var action=s.get("action").getAsString();
        if(s.has("unless_have")) {
            var condition=s.getAsJsonObject("unless_have");
            item(condition.get("item").getAsString());
            Program.integer(condition,"count",1,2304);
        }
        switch(action) {
            case "sense" -> { read(s); return null; }
            case "fish","me_craft","empty_bucket","fill_bucket" -> {
                var p=position(s);
                access(p);
                int n=Program.integer(s,"count",1,2304);
                if(action.equals("fish")) return Order.fish(p,n,null);
                String id=s.get("item").getAsString();
                item(id);
                if(action.equals("me_craft")) return Order.meCraft(p,id,n,null,false);
                return Order.meBucket(action.equals("empty_bucket"),p,id,n,null,false);
            }
            case "equip","use","place" -> {
                var wanted=item(s.get("item").getAsString());
                boolean equip=action.equals("equip");
                var p=equip?null:position(s);
                if(!equip) {
                    access(p);
                    if(!Protection.canPlace(bot,p.above()) || !Protection.canPlace(bot,p))
                        throw new IllegalArgumentException("Protected placement");
                    if(action.equals("place")!=(wanted instanceof BlockItem))
                        throw new IllegalArgumentException("Use place for block items");
                }
                if(!run) return null;
                var inv=bot.getInventory();
                int slot=-1;
                for(int i=0;i<inv.items.size();i++) if(inv.getItem(i).is(wanted) && inv.getItem(i).getComponentsPatch().isEmpty()) { slot=i; break; }
                if(slot<0) throw new IllegalStateException("Missing plain item");
                InventoryHelper.select(bot,slot);
                if(!equip) {
                    var hit=new BlockHitResult(Vec3.atCenterOf(p).add(0,.5,0),Direction.UP,p,false);
                    if(bot.getEyePosition().distanceToSqr(hit.getLocation())>16 ||
                        !bot.gameMode.useItemOn(bot,bot.serverLevel(),bot.getMainHandItem(),InteractionHand.MAIN_HAND,hit).consumesAction())
                        throw new IllegalStateException("Interaction failed");
                    if(bot.containerMenu!=bot.inventoryMenu) bot.closeContainer();
                }
                return null;
            }
            case "attack" -> {
                var type=ResourceLocation.parse(s.get("entity_type").getAsString());
                if(!BuiltInRegistries.ENTITY_TYPE.containsKey(type) || type.toString().equals("minecraft:player"))
                    throw new IllegalArgumentException("Invalid attack");
                if(!run) return null;
            }
            case "goto","deposit","withdraw" -> {
                var p=position(s);
                if(!action.equals("goto")) {
                    access(p);
                    item(s.get("item").getAsString());
                    Program.integer(s,"count",1,2304);
                }
                s=s.deepCopy();
                s.addProperty("x",p.getX()); s.addProperty("y",p.getY()); s.addProperty("z",p.getZ());
            }
            case "craft","gather" -> {
                Program.integer(s,"count",1,2304);
                if(action.equals("craft")) item(s.get("item").getAsString());
            }
            default -> throw new IllegalArgumentException("Forbidden behavior step");
        }
        var check=OrderReader.read(s,bot,player);
        if(check.error()!=null) throw new IllegalArgumentException(check.error());
        return check.order();
    }
}
