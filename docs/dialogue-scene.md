# Dialogue recording fixture

Use a **disposable flat dedicated server only**. Setup and reset replace blocks in x/z 0 through 15, y -61 through -55, clear the camera player's inventory and change gamerules. This dev-only console driver stays outside the mod jar. The [NeoForge GameTest harness](https://docs.neoforged.net/docs/1.21.1/misc/gametest/) handles automated test structures. This fixture instead keeps the scene loaded for a real viewer with an active Voice Chat connection.

## Launch

1. Prepare a new NeoForge 21.1.265 server and an existing Minecraft 1.21.1 client with the NPC mod and Simple Voice Chat. For the lightweight NPC pack omit client-only mods on the server and include the dedicated-side Massive Turbines fix. Complete [speech setup](npc-speech.md). Choose free ports and set these values before first launch.

   `server.properties`

   ```properties
   server-ip=127.0.0.1
   server-port=31216
   level-type=minecraft:flat
   level-name=dialogue-01
   gamemode=creative
   difficulty=peaceful
   spawn-protection=0
   ```

   `config/voicechat/voicechat-server.properties`

   ```properties
   bind_address=127.0.0.1
   port=31217
   ```

2. Copy `tools/dialogue-scene.py` into the server directory. Start the server there in Bash on Linux. For the same-line comparison add `-Dautisnautics_npc.masculine=Iris` before the argument file. Omit it for the original voices.

   ```bash
   mkfifo console.in
   exec 3<>console.in
   java -Xmx4G -Dautisnautics_npc.ttsPort=31218 @libraries/net/neoforged/neoforge/21.1.265/unix_args.txt nogui <&3
   ```

3. Join `127.0.0.1:31216` on that host. Finish Voice Chat onboarding and confirm a successful voice connection in the server log. Use first person, 1920x1080, default FOV and GUI scale 3. In another Bash shell in the server directory, set the actual viewer name. Keep the camera still.

   ```bash
   camera=CamTts
   python3 dialogue-scene.py setup --camera "$camera" >console.in
   sleep 1
   python3 dialogue-scene.py smoke --camera "$camera" >console.in
   ```

   Smoke exits nonzero unless the live server confirms key blocks and all three positions. Verify sound separately via the viewer. Press F3+D to clear chat.

4. Start recording and run `python3 dialogue-scene.py dialogue >console.in`. For the shifted comparison run `python3 dialogue-scene.py compare >console.in` on the preset-enabled server. Ada starts at 1.4 seconds and Iris at 6.5 seconds. The script finishes at 12.2 seconds. Wait ten seconds after the last line for identical dialogue to clear duplicate suppression.

## Reset

Run `python3 dialogue-scene.py reset --camera "$camera" >console.in` with both NPCs awake to restore the set and camera without hiring duplicates. Repeat smoke. For another fresh load send `echo stop >console.in`, wait for shutdown, choose an unused level-name and restart with the existing FIFO. Rejoin and use setup again.

This reconstructs the original flat spruce platform, stone and glass backdrop, props, carpet, lanterns, Ada and Iris, camera position (9, -60, 4.5), yaw 0 and pitch 8. Dialogue preserves the original lines and timing. Compare repeats Ada's line for Iris. Fresh NPC UUIDs can change default skins. Client overlays, idle animations and packet timing can vary.
