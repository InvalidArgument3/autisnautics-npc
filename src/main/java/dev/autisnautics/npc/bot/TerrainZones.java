package dev.autisnautics.npc.bot;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import java.util.ArrayList;
import java.util.UUID;

/** Owner-scoped no-edit boxes, in native coordinates so ship boundaries move with the deck. */
public final class TerrainZones {
    private record Box(UUID owner,ResourceLocation dimension,BlockPos lo,BlockPos hi) {
        boolean contains(BlockPos p) {
            return p.getX()>=lo.getX() && p.getX()<=hi.getX() && p.getY()>=lo.getY() && p.getY()<=hi.getY()
                && p.getZ()>=lo.getZ() && p.getZ()<=hi.getZ();
        }
        boolean applies(BotPlayer bot) {
            return bot.record!=null && owner.equals(bot.record.owner) && dimension.equals(bot.level().dimension().location());
        }
    }
    private final ArrayList<Box> boxes=new ArrayList<>();
    public boolean empty() { return boxes.isEmpty(); }
    public boolean blocked(BotPlayer bot,BlockPos pos) {
        for(var box:boxes) if(box.contains(pos) && box.applies(bot)) return true;
        return false;
    }
    public java.util.List<dev.autisnautics.npc.think.Job.Boundary> snapshot(BotPlayer bot) {
        return boxes.stream().filter(b->b.applies(bot)).map(b->new dev.autisnautics.npc.think.Job.Boundary(
            b.lo.getX(),b.lo.getY(),b.lo.getZ(),b.hi.getX(),b.hi.getY(),b.hi.getZ())).toList();
    }
    public boolean intersects(BotPlayer bot,int x,int z) {
        for(var box:boxes) if(x>=box.lo.getX()>>4 && x<=box.hi.getX()>>4 && z>=box.lo.getZ()>>4
                && z<=box.hi.getZ()>>4 && box.applies(bot)) return true;
        return false;
    }
    public String edit(ServerPlayer player,BlockPos a,BlockPos b) {
        var owner=player.getUUID();
        var dim=player.level().dimension().location();
        if(b==null) {
            for(int i=boxes.size()-1;i>=0;i--) {
                var box=boxes.get(i);
                if(box.owner.equals(owner) && box.dimension.equals(dim) && box.contains(a)) {
                    boxes.remove(i);
                    return "Removed boundary "+box.lo.toShortString()+" to "+box.hi.toShortString();
                }
            }
            return "No boundary here.";
        }
        var lo=new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()));
        var hi=new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ()));
        var box=new Box(owner,dim,lo,hi);
        if(boxes.contains(box)) return "Already protected.";
        if(boxes.stream().filter(v->v.owner.equals(owner)).count()>=64) return "Remove a boundary first (64 maximum).";
        boxes.add(box);
        return "Your bots will leave terrain unchanged from "+lo.toShortString()+" to "+hi.toShortString();
    }
    /** Each boundary of one owner in one dimension, as its two native corners. */
    public void each(UUID owner,ResourceLocation dimension,java.util.function.BiConsumer<BlockPos,BlockPos> visit) {
        for(var box:boxes) if(box.owner.equals(owner) && box.dimension.equals(dimension)) visit.accept(box.lo,box.hi);
    }
    public String describe(ServerPlayer player) {
        return boxes.stream().filter(v->v.owner.equals(player.getUUID()))
            .map(v->v.dimension+" "+v.lo.toShortString()+" to "+v.hi.toShortString()).toList().toString();
    }
    ListTag save() {
        var list=new ListTag();
        for(var b:boxes) {
            var t=new CompoundTag();
            t.putUUID("owner",b.owner);
            t.putString("dim",b.dimension.toString());
            t.putLong("lo",b.lo.asLong());
            t.putLong("hi",b.hi.asLong());
            list.add(t);
        }
        return list;
    }
    void load(ListTag list) {
        for(var tag:list) if(tag instanceof CompoundTag t && t.hasUUID("owner")) {
            var dim=ResourceLocation.tryParse(t.getString("dim"));
            if(dim!=null) boxes.add(new Box(t.getUUID("owner"),dim,BlockPos.of(t.getLong("lo")),BlockPos.of(t.getLong("hi"))));
        }
    }
}
