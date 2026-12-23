# Spoken NPC dialogue

NPC text whispers remain private to the owner and arrive at any range. Spoken voice audio is sent to all nearby connected Simple Voice Chat players in the same dimension within the server's broadcast range (default 48 blocks) through an entity channel that follows the NPC. Operators can test an awake NPC with `/npc speak Ada The airship is ready.` This calls the usual brain dialogue path, including its 200-tick duplicate suppression. The command also sends text when speech is off.

## Setup

1. Install the NPC jar and [Simple Voice Chat](https://modrepo.de/minecraft/voicechat/overview) on the server and listening client. Tested on NeoForge 21.1.265 for Minecraft 1.21.1 with Voice Chat 2.6.27. Finish client onboarding and confirm the voice connection. The server mod compiles against the [Voice Chat API](https://modrepo.de/minecraft/voicechat/api/examples) only.
2. In a separate Python environment on the server host run `python -m pip install "sanotts[piper]==0.7.1"` then `python tools/npc-speech.py`. Tested with Python 3.13 and piper-tts 1.9.2. Allow first-run model downloads. Leave the process running. It listens on 127.0.0.1 port 31218. Keep this unauthenticated service private to a trusted host.
3. Add `-Dautisnautics_npc.ttsPort=31218` before the server JVM's main class or launch arguments. Omit the property to disable synthesis. Use the matching port if running a custom companion. The service accepts UTF-8 POSTs to /amy-nano and /kristin-nano and returns length-delimited audio/x-pcm, signed 16-bit little-endian mono at 48 kHz. Only the line is sent. With speech enabled, even whispers to owners outside voice range can reach the local service.

The name's Java hash selects Amy for even values (Ada) and Kristin for odd ones (Iris). The companion linearly resamples 24 kHz output. The mod zero-pads the last 20 ms frame and hands the samples to the API's Opus audio player. One synthesis thread has eight queue slots. The server skips lines over 200 UTF-16 units, responses longer than 15 seconds, starts older than five seconds, and overlapping playback for the same listener. At most eight listeners run concurrently. Connection and read timeouts are 500 ms and four seconds. A synthesis error backs off for 30 seconds. Busy or unavailable audio can drop lines. Text is sent first.

## Optional masculine preset

Install `python -m pip install praat-parselmouth==0.4.7` in the companion environment. Restart the companion and add `-Dautisnautics_npc.masculine=Iris,Theo` to the server JVM. Names are matched exactly ignoring case, across all owners. Omit the property to restore normal assignment. Selected names use /amy-masculine. Without the extra package the service warns and uses Amy. The extra package declares GPLv3 and stays separate from the mod.

This is a processed Amy voice. Praat estimates the voiced median fundamental frequency over 85-420 Hz. Its Change gender operation resynthesizes with a target median of 72% and a separate formant ratio of 86%. Pitch range and duration factors stay at 1.0. The companion preserves the original sample count, limits peaks to 95% and leaves fully unvoiced input unchanged. No extra synthesis thread or model is needed.

Run `python tools/test-npc-speech.py` to check pitch and formants separately and together on a synthetic vowel, verify duration and peak bounds on speech, and time ten conversions.

## Voices and distribution

The [upstream model card and samples](https://huggingface.co/ampixa/sanoTTS/tree/7c78916f93f05b7c2252dd540a5354d0d96fcfa5) cover four English speaker families. Checked the english-{amy,kristin,hfc,heart}-1.mp3 clips and synthesized all four nano variants. The [HFC manifest](https://huggingface.co/ampixa/sanoTTS/blob/main/hfc-en-1p8m/manifest.json) explicitly identifies en_US-hfc_female-medium. No confirmed male English voice was found. Sample pitch alone cannot establish gender. This integration uses the Amy and Kristin female voices.

The model card declares GPL-3.0. [Upstream](https://github.com/Ampixa/sanoTTS#license) distinguishes MIT runtime components from GPL tooling. The installed sanotts wheel declares MIT and piper-tts declares GPL-3.0-or-later. The NPC project declares GPL-3.0-or-later. The Voice Chat 2.6.27 mod metadata says all rights reserved. Install dependencies separately. The NPC jar embeds no voice models, Python packages, Voice Chat API or Voice Chat implementation.

## Validation

- 136 JUnit tests passed on each of Zulu 21 and 25, including PCM bounds, signed samples, padding, preset selection, voice routing and redirect rejection. The build uses a Java 21 toolchain. The second run selected Java 25 for Gradle's Test executable.
- The [dev-only recording fixture](dialogue-scene.md) passed smoke checks in two fresh flat levels and after reset. With the same line the client received 192,000 samples per voice. Median pitch changed from 199.9 to 143.1 Hz. Peak magnitudes were 24,934 and 24,885. Local shift and conversion averaged about 17 ms per four-second line on the test host. The synthetic vowel test measured combined pitch and median formant ratios of 0.72 and 0.87.
- The lightweight NPC Prism pack plus Voice Chat and the server-side Massive Turbines fix ran on a scratch Java 21 dedicated server. A Java 25 client connected over loopback. Both registered the plugin. A separate Java 25 dedicated server reached Done with Voice Chat absent and the speech property enabled.
- For this test a reverse SSH loopback tunnel connected the test machine to the Python companion on a separate host. TCP 31216 and Voice Chat UDP 31217 were bound to 127.0.0.1.
- The private 12-second MP4 pairs the screen with decoded ClientReceiveSoundEvent.EntitySound PCM captured by a temporary client-only plugin, synchronized by first receive times. It captures the two received voices before OpenAL spatial mixing. No microphone or ambient game sound is included. The client used a null sound device. A second listener, distance attenuation and audible speaker output were not tested. No full-pack GameTest suite was run.

## Spoken commands (speech-to-text)

Voice input is **off by default**. When enabled, Simple Voice Chat delivers a player's push-to-talk or voice-activated microphone stream (`MicrophonePacketEvent`) to the server, which decodes Opus to 48 kHz PCM, boxcar-downsamples to 16 kHz mono, frames utterances with an adaptive RMS energy endpointer, and posts raw PCM to a loopback-only local Python companion (`tools/npc-listen.py`). Transcribed text routes directly into `BotManager.ask(...)` on the server thread. No API key or cloud STT service is used.

### Setup

1. Keep Simple Voice Chat installed on the server and speaking client.
2. In a separate Python environment on the server host, install the primary CPU-friendly Parakeet ONNX backend (no PyTorch or NeMo required):
   `python -m pip install "onnx-asr[cpu,hub]"`
   (`onnx-asr` is MIT; it downloads the CC-BY-4.0 ONNX export of [`nvidia/parakeet-tdt-0.6b-v2`](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2) from [`istupakov/parakeet-tdt-0.6b-v2-onnx`](https://huggingface.co/istupakov/parakeet-tdt-0.6b-v2-onnx) on first run, ~646 MB for `int8`.)
   For CUDA instead of CPU, install `"onnx-asr[gpu,hub]"` and pass `--device cuda --compute-type fp16`.
   Optional fallback: install `python -m pip install faster-whisper` (MIT; downloads the selected Whisper model from Hugging Face on first run).
   Start `python tools/npc-listen.py`. It listens on `127.0.0.1:31219` (`POST /transcribe`, `Content-Type: audio/x-pcm`, signed 16-bit little-endian mono 16 kHz up to 10 s, returning UTF-8 `text/plain`). Optional flags: `--port`, `--backend` (`auto` tries Parakeet then falls back to `faster-whisper` if unavailable; `parakeet` requires `onnx-asr`; `whisper` forces `faster-whisper`), `--model` (defaults: `nemo-parakeet-tdt-0.6b-v2` for Parakeet, `base.en` for Whisper), `--device` (`cpu`), `--compute-type` (`int8`; maps `float16` to `fp16` and `float32`/`fp32` to the default FP32 export for Parakeet), `--language` (`en`; applies to Whisper, since `parakeet-tdt-0.6b-v2` is English-only), and `--offline` (refuse downloads and use local cache only, setting `HF_HUB_OFFLINE=1` for `onnx-asr`).
3. Add `-Dautisnautics_npc.sttPort=31219` before the server JVM's main class or launch arguments. Omit the property to disable voice command capture entirely.

With `sttPort` enabled, spoken microphone audio above the noise gate reaches the local companion service; keep the service private to a trusted host. Run `python tools/test-npc-listen.py` to test PCM bounds, artifact cleanup, and the HTTP handler without downloading a model.

### Target selection

Owned bots are resolved on the server thread in order:

1. **Named in the sentence** — explicit relay phrases via `Address.parse` (e.g. `tell Ada to mine iron`), leading vocatives with optional greeting (`Hey Ada, come here`, `Iris: stop`), or whole-word mentions (`come over here Ada`). Speaking only the bot's name (`Hey Ada!`) is ignored.
2. **Looked-at bot** — raycast up to 24 blocks along the player's view vector, stopped by solid blocks.
3. **Nearest owned bot** — closest alive owned bot in the same dimension.

If the target bot is in script mode, sleeping, or the LLM is down, the player receives the usual `/npc ask` feedback message.

### Design notes

The utterance endpointer borrows from [prospero-invalid](https://git.ramshacklegame.com/InvalidMiscProjects/prospero-invalid) (`src/voice_input.cpp`, commits `1b09eac`–`ea470a8`): adaptive noise floor tracking (`noise = noise * 0.98 + rms * 0.02`, clamped `[0.0002, 0.05]`), onset threshold (`noise * 4.0 + 0.006`, 2 consecutive blocks), 300 ms pre-roll buffer, `0.6x` silence hysteresis, minimum 200 ms utterance, and a bounded queue of 4 pending utterances. Utterances also flush immediately when Simple Voice Chat sends an empty Opus packet on push-to-talk release (or after 600 ms idle) and cap at 8 s for full spoken commands. Unlike Prospero's client-side mic mute during TTS playback, barge-in stays open so push-to-talk can interrupt an NPC (use push-to-talk on speakers).
