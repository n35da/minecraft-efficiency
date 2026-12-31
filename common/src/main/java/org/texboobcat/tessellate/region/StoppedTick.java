package org.texboobcat.tessellate.region;

// Remembers that this thread's current tick was stopped on purpose, to run again on the main
// thread (EntityMainThreadRetry) or to wait for a chunk (ChunkWait). Both stop a tick with an
// exception, so a mod that catches every tick exception must be able to tell it from a real one.
public final class StoppedTick {

    private static final ThreadLocal<Boolean> STOPPED = new ThreadLocal<>();

    private StoppedTick() {
    }

    static void mark() {
        STOPPED.set(Boolean.TRUE);
    }

    // Before each tick: a stop that something swallowed must not colour the next tick.
    static void clear() {
        STOPPED.remove();
    }

    public static boolean pending() {
        return STOPPED.get() != null;
    }
}
