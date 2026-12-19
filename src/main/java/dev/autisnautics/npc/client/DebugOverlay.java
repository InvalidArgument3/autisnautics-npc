package dev.autisnautics.npc.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.autisnautics.npc.network.DebugPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;

public final class DebugOverlay {
    private static final int MAX_LINE_WIDTH = 200;
    private static final int BG_COLOR = 0x70000000;
    private static List<DebugPayload.Row> rows = List.of();

    public static void accept(DebugPayload payload) { rows = payload.rows(); }
    static void clear() { rows = List.of(); }

    static void render(RenderLevelStageEvent event) {
        if (rows.isEmpty() || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var camera = event.getCamera();
        var buffers = mc.renderBuffers().bufferSource();
        PoseStack pose = event.getPoseStack();
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (var row : rows) {
            var bot = mc.level.getPlayerByUUID(row.id());
            if (bot == null || bot == camera.getEntity()) continue;
            Vec3 feet = bot.getPosition(partial);
            Vec3 rel = feet.subtract(camera.getPosition());
            pose.pushPose();
            pose.translate(-camera.getPosition().x, -camera.getPosition().y, -camera.getPosition().z);
            var lines = buffers.getBuffer(RenderType.lines());
            Vec3 last = feet.add(0, .12, 0);
            for (var node : row.path()) {
                line(lines, pose.last(), last, node, 0xff35f5fc);
                last = node;
            }
            line(lines, pose.last(), feet.add(0, .6, 0), row.destination(), 0xffffc540);
            line(lines, pose.last(), feet.add(0, 1.5, 0), row.target(), 0xffff4874);
            pose.popPose();

            pose.pushPose();
            pose.translate(rel.x, rel.y + bot.getBbHeight() + .7, rel.z);
            pose.mulPose(camera.rotation());
            float scale = Math.clamp((float) rel.length() * 0.0025f, 0.022f, 0.055f);
            pose.scale(scale, -scale, scale);
            List<FormattedCharSequence> linesToDraw = new ArrayList<>();
            for (String raw : row.label().split("\n")) {
                String clean = raw.replace("minecraft:", "");
                linesToDraw.addAll(mc.font.split(FormattedText.of(clean), MAX_LINE_WIDTH));
            }
            int lineHeight = mc.font.lineHeight + 2;
            int y = -linesToDraw.size() * lineHeight;
            for (FormattedCharSequence line : linesToDraw) {
                mc.font.drawInBatch(line, -mc.font.width(line) / 2f, y, 0xffffffff, true,
                    pose.last().pose(), buffers, Font.DisplayMode.NORMAL, BG_COLOR, LightTexture.FULL_BRIGHT);
                y += lineHeight;
            }
            pose.popPose();
        }
        buffers.endBatch();
    }

    private static void line(VertexConsumer out, PoseStack.Pose pose, Vec3 a, Vec3 b, int color) {
        if (b == null || a.distanceToSqr(b) < 1e-6) return;
        var n = b.subtract(a).normalize().toVector3f();
        out.addVertex(pose, (float)a.x, (float)a.y, (float)a.z).setColor(color).setNormal(pose, n.x, n.y, n.z);
        out.addVertex(pose, (float)b.x, (float)b.y, (float)b.z).setColor(color).setNormal(pose, n.x, n.y, n.z);
    }
}
