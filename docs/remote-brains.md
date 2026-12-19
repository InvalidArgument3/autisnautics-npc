# Remote Brains and Distributed Planning

A **brain** is a standalone Java 21 worker process that executes immutable NPC path searches (`Job.Route`) and block scans (`Job.Scan`) on another machine using the mod's jar — no Minecraft installation, game account, or world files required. The server streams compressed 16x16x16 terrain snapshots (`Section`s) and receives candidate answers back. All authoritative simulation, live block/claim validation, chunk admission, and bot bodies remain on the server.

## When to use it

Try the server's local worker pool (`thinking.workerThreads`, bounded by default to at most 4 threads) first. `/npc stats` and `/npc stats json` show queue depth, search latency, local worker busy percentage, and chunk-area saturation. Add remote brains when the game server host has no spare CPU cores for pathfinding and resource scanning. Remote brains do not offload entity body ticks on the main thread.

## Setup (opt-in, private loopback / SSH tunnel only)

Remote brains are **disabled by default** (`remote.enabled = false`). The server listener **only accepts loopback addresses** (`127.0.0.1` or `::1`); non-loopback `bindAddress` values are refused in both `RemoteBrains` and `BrainServer`. Never expose the brain port directly to a public network.

1. On the server, in `world/serverconfig/autisnautics_npc-server.toml`, set:
   ```toml
   [remote]
   enabled = true
   bindAddress = "127.0.0.1"
   port = 25585
   maxBrains = 8
   timeoutMillis = 1000
   ```
   Restart the server. On first enable, it generates a 256-bit shared secret at `config/autisnautics_npc-brain.secret` (POSIX `0600` on Linux, minimum 32 characters enforced).
2. Copy `config/autisnautics_npc-brain.secret` and the exact same `autisnautics-npc-<version>.jar` to the worker host. Keep the secret private.
3. Forward the loopback port over SSH (no firewall port opened on the server):
   - **Forward tunnel from worker to server**:
     ```sh
     ssh -N -L 127.0.0.1:25585:127.0.0.1:25585 user@server
     ```
   - **Or reverse tunnel from server to worker**:
     ```sh
     ssh -N -R 127.0.0.1:25585:127.0.0.1:25585 user@worker
     ```
4. On the worker host (Java 21):
   ```sh
   java -Xmx1g -jar autisnautics-npc-<version>.jar \
     --server 127.0.0.1:25585 \
     --secret-file autisnautics_npc-brain.secret \
     --threads 4 \
     --name worker-1
   ```
   The secret may also be supplied through the `NPC_BRAIN_SECRET` environment variable (never via command-line flags).

`/npc stats` lists each connected brain (`threads`, `running`, `answered`, `MB sent/received`, `CPU seconds`) alongside local worker fallback/rejection/stale counters. A brain automatically reconnects with exponential backoff after transient disconnects and exits if the secret or mod/protocol version mismatches.

## Security and server-authoritative validation

- **Loopback-only listener**: non-loopback binds are refused; cross-host traffic must use an SSH tunnel or equivalent private loopback forwarder.
- **Mutual authentication & encryption**: both sides prove knowledge of the shared secret via HMAC-SHA256 over both nonces without sending the secret, then encrypt and authenticate all frames with per-connection AES-256-GCM. Tampered, replayed, malformed, or oversized frames (>1 MB compressed / >4 MB unpacked) terminate the connection. At most 8 unauthenticated handshakes may run concurrently with a strict 5s/10s deadline.
- **Untrusted candidate answers**:
  - Every remote path (`Answer.Routed`) is converted into a local `Job.Check` on the server's trusted worker pool against authoritative server snapshots, verifying start, goal, every step transition, and step cost. Invalid paths increment `rejected` and are recomputed locally.
  - Stale results (sections changed since planning, or remembered terrain refreshed upon live chunk load) are rechecked locally or replanned.
  - Block scan results (`Answer.Found`) are treated only as hints and validated in the live world for loaded chunk state, block match, visibility, harvest eligibility, and land-claim protection.
  - Each movement step is validated live by `Navigator` before execution.

## Timeout, disconnect, and bounded local fallback

The server never blocks on a remote brain.
- If a remote brain does not answer a job within `timeoutMillis` (default `1000` ms), `Dispatcher` takes the job back, increments `fallbacks`, puts that brain in cooldown for `5 * timeoutMillis`, and runs the job on the bounded local `LocalPool`. Late answers from the timed-out remote are ignored.
- If a remote brain disconnects or crashes, all of its in-flight jobs immediately fall back to `LocalPool`.
- When the remote brain reconnects, it seamlessly resumes receiving work.

## Remote chunk areas and strategic routing

- Active remote orders reuse naturally ticking chunks first (0 remote tickets near players, spawn chunks, or `/forceload`).
- When outside naturally ticking chunks, active remote orders share moving 3x3 block-ticking areas (`radius = 2`: 1 entity-ticking center at level 31, 9 block-ticking chunks at <=32, 25 FULL border chunks at <=33) keyed by dimension, with bounded 1-chunk lookahead and prompt release behind.
- Global unique remote block-ticking chunks are capped by `bots.remoteChunks` (default `81`, `0` disables remote areas), with fair FIFO queued admission when saturated.
- Idle bots keep an existing remote area for `bots.idleDormancyTicks` (default `600` = 30s) before going dormant; offline owners' bots immediately sleep and hold zero remote areas.
- Before adding any ticket, `WorkAreas` asynchronously reads saved region NBT (`ChunkMap.read`) across the entire ticket propagation fringe (`2 + ChunkLevel.RADIUS_AROUND_FULL_CHUNK`) and fails closed if any required chunk is missing or below its required `ChunkStatus`, preventing terrain generation including indirect loads.
- Previously loaded snapshot sections are retained as non-live remembered sections (within `thinking.snapshotSections`) when chunks unload, enabling strategic routing over previously known terrain across both local and remote workers, with live refresh and validation as chunks load.
- Debug visibility: `/npc debug all`, `/npc info <bot>`, `/npc list`, `/npc stats`, and `/npc stats json` display area state (`natural`, `remote`, `remote+la`, `queued #N`, `checking terrain`, `loading`, `blocked: ungenerated`, `dormant`), requested vs actual ticking/full counts, live/remembered section counts, and last planner source.
