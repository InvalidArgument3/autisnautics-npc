package dev.autisnautics.npc.ai;

import com.mojang.logging.LogUtils;
import dev.autisnautics.npc.config.NpcConfig;
import dev.autisnautics.npc.remote.BrainServer;
import dev.autisnautics.npc.remote.RemoteRunner;
import dev.autisnautics.npc.think.Dispatcher;
import dev.autisnautics.npc.think.LocalPool;
import dev.autisnautics.npc.think.Metrics;
import dev.autisnautics.npc.think.Thinker;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.List;

/** Everything that does the bots' thinking off the server thread, put together for one run of the server. */
public final class Thinking {
    private static final Logger LOG = LogUtils.getLogger();

    public final Snapshots snapshots;
    public final Dispatcher dispatcher;
    public final PathService paths;
    private final LocalPool pool;
    @Nullable private final BrainServer remote;

    public Thinking(Metrics metrics) {
        snapshots = new Snapshots(metrics);
        dispatcher = new Dispatcher(metrics, snapshots);
        paths = new PathService(metrics, snapshots, dispatcher);
        pool = new LocalPool(threads(), () -> new Thinker(snapshots.kinds(), snapshots::terrain, snapshots::tools), dispatcher.inbox());
        dispatcher.local(pool);
        dispatcher.timeoutMillis(NpcConfig.REMOTE_TIMEOUT.get());
        remote = RemoteBrains.open(snapshots, dispatcher);
        LOG.info("[autisnautics_npc] thinking on {} worker threads", pool.threads());
    }

    private static int threads() {
        int n = NpcConfig.WORKER_THREADS.get();
        return n > 0 ? n : n < 0 ? 1 : Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2 - 1));
    }

    public int workers() {
        return pool.threads();
    }

    /** The other computers that help. */
    public List<RemoteRunner> brains() {
        return remote == null ? List.of() : remote.brains();
    }

    /** Once per server tick. */
    public void tick() {
        snapshots.update();
        if (remote != null) remote.tick(dispatcher);
        dispatcher.tick();
        paths.tick();
    }

    public void stop() {
        pool.stop();
        if (remote != null) remote.stop();
    }
}
