package dev.autisnautics.npc.think;

import javax.annotation.Nullable;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The snapshots of one level (dimension). One thread puts sections in, any thread takes them out. A reader may get an
 * older and a newer section side by side; results carry the stamps of what they rest on, so that can be found out.
 */
public final class Terrain {
    public final int id, minY, maxY;
    /** The owner's clock, for {@link Section#used}. */
    public volatile int now;
    private final ConcurrentHashMap<Long, Section> sections = new ConcurrentHashMap<>();

    /** @param maxY exclusive */
    public Terrain(int id, int minY, int maxY) {
        this.id = id;
        this.minY = minY;
        this.maxY = maxY;
    }

    /** Null if there is no snapshot of it. */
    @Nullable
    public Section get(long key) {
        return sections.get(key);
    }

    public void put(long key, Section s) {
        sections.put(key, s);
    }

    public void remove(long key) {
        sections.remove(key);
    }

    public int size() {
        return sections.size();
    }

    public ConcurrentHashMap<Long, Section> all() {
        return sections;
    }
}
