# Letting other computers think for the bots

A **brain** is a small program that does the path searches and block scans of the bots on another computer. It needs Java 21 and the mod's jar: no Minecraft, no game account, no world files. The server sends it copies of the blocks around the bots and gets paths back. The bots' bodies (moving, fighting, digging) stay on the server.

Try without it first. The server's own worker threads (`workerThreads`) do the same work, and `/npc stats` shows how busy they are. A brain helps when the server has no processor cores to spare for them. It does not make the bodies cheaper, and those are most of what hundreds of bots cost the server thread.

## Setup

1. On the server, in `config/autisnautics_npc-server.toml` (or the world's `serverconfig` folder), set `enabled = true` under `[remote]` and restart. The log says where the new secret is: `config/autisnautics_npc-brain.secret`.
2. Copy that file and the mod's jar to the other computer. Treat the file like a password.
3. Connect, in one of two ways:
   - **SSH tunnel**, nothing to open on the server: leave `bindAddress = "127.0.0.1"`, and on the other computer run `ssh -N -L 25585:127.0.0.1:25585 user@server`. The brain then connects to `127.0.0.1:25585`.
   - **Directly in your own network**: set `bindAddress` to the server's address in that network, and let the port (`port`, 25585) through its firewall for the other computer only.
4. On the other computer: `java -Xmx1g -jar autisnautics-npc-<version>.jar --server <address>:25585 --secret-file autisnautics_npc-brain.secret`

`/npc stats` then lists the brain. Start as many as you like on as many computers (`maxBrains`, 8); the work is shared by how much each has to do. `--threads` limits how many processor cores one uses, `--name` sets the name in the log. The secret can also come from the environment variable `NPC_BRAIN_SECRET`.

A brain connects again by itself when the connection is lost. It ends with an error if the secret or the mod version is not the same: use the same jar on both sides.

## When one is slow or gone

The server never waits for a brain. Questions not answered within `timeoutMillis` (1000) go to the server's own threads, and that brain gets a rest of five times as long. If the connection breaks, all its questions go there at once. The bots carry on either way.

## What is safe and what is not

- Off by default, and only reachable from the same computer until `bindAddress` is changed.
- Both sides prove that they know the secret without sending it (HMAC-SHA256 over random numbers of both). After that everything is encrypted and signed (AES-256-GCM) with keys made for that connection; changed, repeated or missing messages end it. The secret is never logged.
- Keys are derived from the secret alone. Whoever recorded the traffic and gets hold of the secret later can read it. Delete the file and restart to get a new secret. This is made for your own network or a tunnel, not for an open port on the internet.
- Messages are a fixed binary format with limits on every length (1 MB on the line, 4 MB unpacked), not Java serialization. Strangers get 8 places and 10 seconds at most to say who they are.
- The server believes nothing. Every path is walked through the server's own copy of the world before a bot gets it, with the bot's rights and tools; what cannot be walked is thrown away and searched for again locally, and so is what got dearer since. Blocks from scans are looked at in the live world, claims included. Each step is checked again when the bot takes it. The worst that a hostile brain with the secret can do is to make bots take poor routes, say that there is no way or no block, and cost some processor time. It also learns what the blocks around the bots are (not which: only whether they are solid, dangerous and so on, and which of them are asked for).

## What is sent

Copies of 16x16x16 sections the first time a brain needs them and when they have changed, packed; the questions; the answers. A new brain gets a burst of sections, later only changes and new ground.

Stays on the server: anything near ships and contraptions, land where the bot has only some rights, craft planning, the choice of whom to fight, and everything the bodies do.
