package dev.autisnautics.npc.ai;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/** Navigation trace, on with -Dautisnautics_npc.debug=true. */
public final class NpcDebug {
    public static final boolean ON = Boolean.getBoolean("autisnautics_npc.debug");
    private static final Logger LOG = LogUtils.getLogger();

    private NpcDebug() {}

    public static void log(String fmt, Object... args) {
        LOG.info("[autisnautics_npc/debug] " + fmt, args);
    }
}
