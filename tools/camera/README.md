# Spectator camera for NeoForge 21.1.265

Build from the repository root with Java 21. The init script includes Dolly only for this invocation.

    ./gradlew -I tools/camera/film.gradle cameraJar

Use build/camera/observer.jar as the single NPC mod on a disposable **client**. This minimal camera build uses the NPC classes and resources without the production jar-in-jar dependencies. Keep the ordinary built jar on the dedicated server. Run the normal compileJava task again before using the development classes for other work. The rig has no network protocol, bot commands or server hooks.

## Setup

On a leased host place a Linux FFmpeg executable with libx264 one level above the client's game directory. Use a fresh game directory and loopback dedicated server. Example from the parent directory with portablemc 5.0.6 and Java 21:

    portablemc start --main-dir "$PWD/client" --jvm /usr/bin/java --jvm-arg=-Xmx4G -u CameraE --resolution 1280x720 --join-server 127.0.0.1 --join-server-port 25683 neoforge::21.1.265

Set the server owner to spectator, keep the action within loaded chunks and use idleSleepDistance = 0 for this spectator-only lab. Start bots in survival. The camera uses an unspawned client-side stand for the view, with the player's actual position unchanged. It hides the HUD automatically. For a clean underwater view use night vision on the spectator only. Keep the window size fixed during a take. Under sway set the client floating at 1280x720 before recording. Use Fast graphics, biome blend 0, render distance 7, clouds off, entity shadows off, vsync off, max FPS 120.

## Direct a take

From the game directory write one line atomically to shot. Use a fresh take name. The recording begins when the first three-field cue is read. Keep rate and take name constant until the single-field stop cue. Wait for FFmpeg to exit before closing the client.

    cue() { echo "$*" > shot.next && mv shot.next shot; }
    cue wide 60 take01
    cue group 60 take01
    cue cam/Iris/-4/1/-2 60 take01
    cue cam/Finn/-2/2/-6 60 take01
    cue water/Finn 60 take01
    cue wide

Each command is live. Leave time between cues. Use group for the centroid of non-spectator players, or tree, gravel, down and water with an optional /Name. Custom cam/Name/X/Y/Z means an offset in blocks relative to the subject's torso. Quote 'cam/*/1/1/6' for the entire group. The wide anchor is specific to Experiment E. Change the focus and arm constants for another map. The rig eases both target and arm with frame-time exponential smoothing. It does not avoid walls automatically. Keep the arm on the visible side of the subject, preview transitions and cut around obstructions. An unknown subject falls back to the island center.

The direct framebuffer capture uses eight buffers and an ultrafast x264 encoder. Budget about 30 MiB for buffers at 720p and substantial scratch space. Check client stdout for DOLLY samples, compare count and elapsed nanoseconds in take01.ns with the video, and inspect frame gaps. The encoder labels each new frame with the requested cadence even if the machine falls behind. Reduce the next take to 30 if needed.

## Experiment E rerun

The adjacent dungeness-evidence/v2 directory holds raw e2.mkv, client/e2.ns, fps.log, timeline, server.log, the arena and order scripts, edit.py, titles.ass, check.py and verify.jpg. The first trial without the initial stay orders ended immediately in water and was excluded. The rerun recreated the documented fixtures from the original report and footage, with approximate positions and crowns. Initial stay orders matched the original log. The order sequence and elapsed times differ. Ada needed a second oak order. Iris completed gravel before the cobblestone orders. All three made wooden picks, fell through the deck and survived. The diamond remained intact.

The 536-second take averaged 115.97 client FPS over 534 recording samples. 32,162 raw frames measured 60.00 FPS. The real-time edit omits waiting, obstructed views and four long frame intervals. Its longest retained within-shot interval was 28.56 ms. The final 1280x720 H.264 file has 5,460 evenly spaced frames in 91 seconds, zero identical adjacent decoded frames and no audio.

For quick vertical rides, use `ride/Ada/3/0/-4 60 bubble`. This takes the same offsets as `cam` and tracks the subject faster to keep up with bubble columns. Switch to a close overhead view such as `cam/Ada/0.45/2.4/1.2 60 bubble` at the seabed. See [Experiment F](../../docs/experiment-f-bubble-dive.md) for the pre-spawn fixtures.
