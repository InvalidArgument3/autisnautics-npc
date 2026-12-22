package dev.autisnautics.npc.camera;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.channels.Channels;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.opengl.GL11;

@Mod(value="autisnautics_npc", dist=Dist.CLIENT)
public final class Dolly {
    private final Path cue = Path.of("shot");
    private String shot = "wide";
    private ArmorStand eye;
    private Vec3 focus, arm;
    private long last, sample, start;
    private int frames, rate;
    private Capture take;
    private final Minecraft mc = Minecraft.getInstance();

    public Dolly() {
        NeoForge.EVENT_BUS.addListener(this::before);
        NeoForge.EVENT_BUS.addListener(this::after);
    }

    private void before(RenderFrameEvent.Pre event) {
        if (mc.player == null || !mc.player.isSpectator()) {
            if (eye != null && mc.getCameraEntity() == eye) mc.setCameraEntity(mc.player);
            eye = null;
            return;
        }
        if (eye == null || eye.level() != mc.level) {
            eye = new ArmorStand(mc.level, 0, 30, 0); // client only, never added to the level
            mc.setCameraEntity(eye);
            mc.options.hideGui = true;
            focus = new Vec3(0,24,4);
            arm = new Vec3(-12,12,-18);
        }
        long now = System.nanoTime();
        double dt = Math.min(.08,(now-last)*1e-9);
        last = now;
        if (now-sample >= 1_000_000_000L) {
            System.out.printf("DOLLY %d %s %.2f fps HUD=%d frames=%d%n",System.currentTimeMillis(),
                shot,frames*1e9/(now-sample),mc.getFps(),take==null?0:take.count);
            frames = 0;
            sample = now;
        }
        if (++frames % 5 == 1 && Files.exists(cue)) {
            try {
                String[] cmd = Files.readString(cue).trim().split(" +");
                shot = cmd[0];
                if (cmd.length == 3 && take == null) {
                    rate = Integer.parseInt(cmd[1]);
                    take = new Capture(mc.getMainRenderTarget().width,mc.getMainRenderTarget().height,rate,cmd[2]);
                    start = now;
                } else if (cmd.length == 1 && take != null) {
                    take.finish();
                    take = null;
                }
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
        Vec3 target = new Vec3(0,24,4), offset = new Vec3(-12,12,-18);
        var parts = shot.split("/");
        if (!parts[0].equals("wide")) {
            Vec3 sum = Vec3.ZERO;
            int n = 0;
            for (var p : mc.level.players()) {
                if (p == mc.player || p.isSpectator()) continue;
                int weight = parts.length == 1 || parts[1].equals("*") ? 1 : p.getGameProfile().getName().equals(parts[1]) ? 1 : 0;
                if (weight > 0) {
                    sum = sum.add(p.getPosition(event.getPartialTick().getGameTimeDeltaPartialTick(false)));
                    n++;
                }
            }
            if (n > 0) target = sum.scale(1d/n).add(0,.85,0);
            offset = switch(parts[0]) {
                case "group" -> new Vec3(-2,6,-11);
                case "tree" -> new Vec3(-6,3,-5);
                case "gravel" -> new Vec3(-5,3,-5);
                case "water" -> new Vec3(-3,-3,-6);
                case "down" -> new Vec3(-2,7,-4);
                default -> parts.length == 5 ? new Vec3(Double.parseDouble(parts[2]),
                    Double.parseDouble(parts[3]),Double.parseDouble(parts[4])) : new Vec3(2,3,-6);
            };
        }
        // Keep fast vertical bubble rides in frame without changing the default shot.
        double tracking = shot.startsWith("ride/") ? 12 : 2.6;
        focus = focus.lerp(target,1-Math.exp(-dt*tracking));
        arm = arm.lerp(offset,1-Math.exp(-dt*1.4));
        Vec3 pos = focus.add(arm);
        eye.setPos(pos.x,pos.y-eye.getEyeHeight(),pos.z);
        eye.xo = eye.getX();
        eye.yo = eye.getY();
        eye.zo = eye.getZ();
        eye.setYRot(eye.yRotO = (float)Math.toDegrees(Math.atan2(arm.x,-arm.z)));
        eye.yHeadRot = eye.yHeadRotO = eye.getYRot();
        eye.setXRot(eye.xRotO = (float)Math.toDegrees(Math.atan2(arm.y,arm.horizontalDistance())));
    }

    private void after(RenderFrameEvent.Post event) {
        if (take == null || eye == null) return;
        long elapsed = last-start;
        if (elapsed*rate >= take.count*1_000_000_000L) take.frame(elapsed);
    }

    // Bounded direct buffers keep the encoder off the render thread. No repeated frames.
    private static final class Capture {
        final ArrayBlockingQueue<ByteBuffer> pool = new ArrayBlockingQueue<>(8);
        final BlockingQueue<ByteBuffer> pending = new LinkedBlockingQueue<>();
        final ByteBuffer end = ByteBuffer.allocate(0);
        final int width,height;
        final PrintWriter times;
        int count;
        Capture(int w,int h,int rate,String name) throws IOException {
            width=w;
            height=h;
            times=new PrintWriter(name+".ns");
            for (int i=0;i<8;i++) pool.add(ByteBuffer.allocateDirect(w*h*4));
            var encoder = new ProcessBuilder("../ffmpeg","-nostdin","-loglevel","error","-f","rawvideo",
                "-pix_fmt","rgba","-s",w+"x"+h,"-r",""+rate,"-i","-","-vf","vflip,format=yuv420p",
                "-c:v","libx264","-threads","4","-preset","ultrafast","-crf","14",name+".mkv")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            new Thread(() -> {
                try (var out=Channels.newChannel(encoder.getOutputStream())) {
                    for (;;) {
                        var b=pending.take();
                        if (b==end) break;
                        while (b.hasRemaining()) out.write(b);
                        pool.add(b.clear());
                    }
                } catch (Exception e) { e.printStackTrace(); }
            },"Camera encoder").start();
        }
        void frame(long elapsed) {
            var b=pool.poll();
            if (b==null) return;
            GL11.glReadPixels(0,0,width,height,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,b);
            pending.add(b);
            times.println(elapsed);
            count++;
        }
        void finish() {
            times.close();
            pending.add(end);
        }
    }
}
