package dev.autisnautics.npc.think;

/** Something that answers {@link Job}s: this server's own threads, or another computer. */
public interface Runner {
    /** Hands over a job; never waits. The answer turns up in {@link Dispatcher}'s inbox under the same number. */
    void start(long id, Job job);

    /** How many jobs it can hold at once. */
    int capacity();

    /** False once it is gone; what it had not answered is given to others. */
    boolean alive();

    /** Whether what it says has to be checked. */
    boolean trusted();

    String name();
}
