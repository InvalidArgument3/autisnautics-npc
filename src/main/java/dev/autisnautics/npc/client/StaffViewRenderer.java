package dev.autisnautics.npc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.autisnautics.npc.item.CommandStaffItem;
import dev.autisnautics.npc.network.StaffViewPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import java.util.List;

/** Draws {@link StaffViewPayload}: marked inventories in green, protected boundaries in orange. */
public final class StaffViewRenderer {
    private static final int MARK=0xff55ff77, BOUNDARY=0xffff8c1a;
    private static List<StaffViewPayload.Box> boxes=List.of();
    private static long until;

    public static void accept(StaffViewPayload payload) {
        var level=Minecraft.getInstance().level;
        if(level==null) return;
        boxes=payload.boxes();
        until=level.getGameTime()+40; // the server refreshes every 20 ticks
    }
    static void clear() { boxes=List.of(); }

    static void render(RenderLevelStageEvent event) {
        if(boxes.isEmpty() || event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || mc.level.getGameTime()>until) return;
        if(!(mc.player.getMainHandItem().getItem() instanceof CommandStaffItem)
                && !(mc.player.getOffhandItem().getItem() instanceof CommandStaffItem)) return;
        var camera=event.getCamera().getPosition();
        var buffers=mc.renderBuffers().bufferSource();
        PoseStack pose=event.getPoseStack();
        pose.pushPose();
        pose.translate(-camera.x,-camera.y,-camera.z);
        var lines=buffers.getBuffer(RenderType.lines());
        for(var box:boxes) {
            int color=box.mark()?MARK:BOUNDARY;
            Vec3 o=box.corner(), x=box.x().subtract(o), y=box.y().subtract(o), z=box.z().subtract(o);
            for(int i=0;i<2;i++) for(int j=0;j<2;j++) {
                Vec3 a=o.add(y.scale(i)).add(z.scale(j));
                line(lines,pose.last(),a,a.add(x),color);
                Vec3 b=o.add(x.scale(i)).add(z.scale(j));
                line(lines,pose.last(),b,b.add(y),color);
                Vec3 c=o.add(x.scale(i)).add(y.scale(j));
                line(lines,pose.last(),c,c.add(z),color);
            }
        }
        pose.popPose();
        buffers.endBatch(RenderType.lines());
    }

    private static void line(VertexConsumer out,PoseStack.Pose pose,Vec3 a,Vec3 b,int color) {
        var n=b.subtract(a).normalize().toVector3f();
        out.addVertex(pose,(float)a.x,(float)a.y,(float)a.z).setColor(color).setNormal(pose,n.x,n.y,n.z);
        out.addVertex(pose,(float)b.x,(float)b.y,(float)b.z).setColor(color).setNormal(pose,n.x,n.y,n.z);
    }
}
