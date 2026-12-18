package dev.autisnautics.npc.ai;

import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.NpcMod;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.remote.BrainServer;
import dev.autisnautics.npc.think.Dispatcher;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Opens the door for brain processes if the config says so, with the secret from its file. */
final class RemoteBrains {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String FILE = NpcMod.MODID + "-brain.secret";

    private RemoteBrains() {}

    /** Null if switched off, or if it does not work, which the log then says. */
    @Nullable
    static BrainServer open(Snapshots snapshots, Dispatcher dispatcher) {
        if (!NpcConfig.REMOTE_ENABLED.get()) return null;
        String address = NpcConfig.REMOTE_ADDRESS.get();
        if (!address.equals("127.0.0.1") && !address.equals("::1")) {
            LOG.error("Brain listener requires loopback. Use SSH forwarding.");
            return null;
        }
        int port = NpcConfig.REMOTE_PORT.get();
        try {
            String version = ModList.get().getModContainerById(NpcMod.MODID).orElseThrow().getModInfo().getVersion().toString();
            BrainServer s = new BrainServer(address, port, secret(), version, NpcConfig.REMOTE_MAX.get(), snapshots.kinds(), snapshots::terrain, snapshots::tools,
                dispatcher.inbox(), what -> LOG.info("[autisnautics_npc] {}", what));
            LOG.info("[autisnautics_npc] waiting for brain processes on {} port {}", address, s.port());
            return s;
        } catch (IOException e) {
            LOG.error("[autisnautics_npc] cannot wait for brain processes on {} port {}: {}. The server's own threads do the thinking", address, port, e.getMessage());
            return null;
        }
    }

    /** Never logged; only where it is. */
    private static byte[] secret() throws IOException {
        Path file = FMLPaths.CONFIGDIR.get().resolve(FILE);
        if (!Files.exists(file)) {
            byte[] b = new byte[32];
            new SecureRandom().nextBytes(b);
            if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(file);
            }
            Files.writeString(file, HexFormat.of().formatHex(b) + "\n");
            LOG.info("[autisnautics_npc] made a new secret for brain processes: {}", file);
        }
        String secret = Files.readString(file).strip();
        if (secret.length() < 32) throw new IOException("Brain secret too short");
        return secret.getBytes(StandardCharsets.UTF_8);
    }
}
