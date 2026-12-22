package dev.autisnautics.npc.bot;

import dev.autisnautics.npc.compat.Ships;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.StaffViewPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Once a second: forgets marks whose container is gone, and shows staff holders their marks and boundaries. */
public final class StaffView {
    public static final int PERIOD=20;
    private static final double RANGE=64;
    private static final int MAX_BOXES=256;

    private StaffView() {}

    public static void tick(BotManager m) {
        if(m.server.getTickCount()%PERIOD!=0) return;
        for(var record:m.registry.all()) for(var level:m.server.getAllLevels()) record.supplies.dropGoneMarks(level);
        for(var player:m.server.getPlayerList().getPlayers()) {
            if(player instanceof BotPlayer || !holdsStaff(player)
                    || !NetworkRegistry.hasChannel(player.connection,StaffViewPayload.TYPE.id())) continue;
            PacketDistributor.sendToPlayer(player,new StaffViewPayload(boxes(m,player)));
        }
    }

    private static boolean holdsStaff(ServerPlayer player) {
        return player.getMainHandItem().getItem() instanceof CommandStaffItem
            || player.getOffhandItem().getItem() instanceof CommandStaffItem;
    }

    /** The player's own marks and boundaries within view, nearest first. */
    public static List<StaffViewPayload.Box> boxes(BotManager m,ServerPlayer player) {
        var level=player.serverLevel();
        var dim=level.dimension().location();
        var out=new ArrayList<StaffViewPayload.Box>();
        m.botsOf(player.getUUID()).stream().flatMap(r->r.supplies.marks(dim).stream()).distinct()
            .forEach(p->out.add(box(player,true,p,p)));
        m.registry.zones.each(player.getUUID(),dim,(lo,hi)->out.add(box(player,false,lo,hi)));
        out.removeIf(b->distance(b,player.position())>RANGE*RANGE);
        out.sort(Comparator.comparingDouble(b->distance(b,player.position())));
        return out.size()>MAX_BOXES ? List.copyOf(out.subList(0,MAX_BOXES)) : out;
    }

    private static StaffViewPayload.Box box(ServerPlayer player,boolean mark,BlockPos lo,BlockPos hi) {
        var ship=Ships.at(player.level(),lo);
        Vec3 a=Vec3.atLowerCornerOf(lo), b=Vec3.atLowerCornerOf(hi).add(1,1,1);
        return new StaffViewPayload.Box(mark,Ships.toWorld(ship,a),Ships.toWorld(ship,new Vec3(b.x,a.y,a.z)),
            Ships.toWorld(ship,new Vec3(a.x,b.y,a.z)),Ships.toWorld(ship,new Vec3(a.x,a.y,b.z)));
    }

    private static double distance(StaffViewPayload.Box box,Vec3 from) {
        Vec3 far=box.x().add(box.y()).add(box.z()).subtract(box.corner().scale(2));
        var bounds=new AABB(box.corner(),far).minmax(new AABB(box.x(),box.y())).minmax(new AABB(box.z(),box.z()));
        return bounds.distanceToSqr(from);
    }
}
