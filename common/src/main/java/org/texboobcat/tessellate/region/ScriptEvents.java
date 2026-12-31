package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

// Runs a script pack's event handlers one at a time. The lock is reentrant because a script may
// cause another event. Workers never wait for the main thread, but a mod's own lock taken in the
// opposite order could still make two regions wait for each other; so a thread waits a limited
// time, then says so and runs its handler anyway.
public final class ScriptEvents {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long MAX_WAIT_SECONDS = 5;
    private static final ReentrantLock LOCK = new ReentrantLock();
    private static final LongAdder WAITED = new LongAdder();

    private ScriptEvents() {
    }

    public static <T> T call(Supplier<T> handler) {
        boolean locked = LOCK.tryLock();
        if (!locked) {
            WAITED.increment();
            locked = waitForTurn();
        }
        try {
            return handler.get();
        } finally {
            if (locked) {
                LOCK.unlock();
            }
        }
    }

    private static boolean waitForTurn() {
        try {
            if (LOCK.tryLock(MAX_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return true;
            }
            LOGGER.warn("tessellate: a script event waited {} s for another one and now runs beside "
                + "it", MAX_WAIT_SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    /** How many handlers had to wait for one that another region was running. */
    public static long waited() {
        return WAITED.sum();
    }
}
