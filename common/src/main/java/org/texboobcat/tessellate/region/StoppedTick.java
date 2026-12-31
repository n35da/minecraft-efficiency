package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.concurrent.atomic.AtomicBoolean;

// Remembers that this thread's current tick was stopped on purpose, to run again on the main
// thread (EntityMainThreadRetry) or to wait for a chunk (ChunkWait). Both stop a tick with an
// exception, so a mod that catches every tick exception must be able to tell it from a real one.
public final class StoppedTick {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadLocal<Throwable> STOPPED = new ThreadLocal<>();

    private static final ThreadLocal<Throwable> HELD = new ThreadLocal<>();
    private static final AtomicBoolean ANNOUNCED = new AtomicBoolean();

    private StoppedTick() {
    }

    static void mark(Throwable stop) {
        STOPPED.set(stop);
    }

    // Before each tick: a stop that something swallowed must not colour the next tick.
    static void clear() {
        STOPPED.remove();
        HELD.remove();
    }

    // Called where a mod is about to catch a tick's exception (Neruina, KubeJS). An exception that this
    // mod has to see is kept for throwHeld, and the mod sees a tick that ended normally. Any other
    // one is thrown again at once.
    public static Object holdBack(Throwable failure, boolean anyWorkerFailure) {
        if (!pending() && !(anyWorkerFailure && RegionWorkers.isWorkerThread())) {
            throw StoppedTick.<RuntimeException>unchecked(failure);
        }
        if (ANNOUNCED.compareAndSet(false, true)) {
            LOGGER.info("tessellate: kept another mod from handling a tick's exception, "
                + "because that tick only moves to the main thread ({})", failure.toString());
        }
        // The other mod may have wrapped the stop in an exception of its own.
        Throwable stop = STOPPED.get();
        HELD.set(stop == null ? failure : stop);
        return null;
    }

    public static void throwHeld() {
        Throwable failure = HELD.get();
        if (failure != null) {
            HELD.remove();
            throw StoppedTick.<RuntimeException>unchecked(failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T unchecked(Throwable failure) throws T {
        throw (T) failure;
    }

    public static boolean pending() {
        return STOPPED.get() != null;
    }
}
