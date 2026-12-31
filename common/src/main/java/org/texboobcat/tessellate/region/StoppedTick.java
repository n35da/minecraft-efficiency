package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;

// Remembers that this thread's current tick was stopped on purpose, to run again on the main
// thread (EntityMainThreadRetry) or to wait for a chunk (ChunkWait). Both stop a tick with an
// exception, so a mod that catches every tick exception must be able to tell it from a real one.
public final class StoppedTick {

    private static final Logger LOGGER = LogUtils.getLogger();
    // One for each thread that ticks, kept for its lifetime: it is cleared before every tick.
    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);
    private static final AtomicBoolean ANNOUNCED = new AtomicBoolean();

    private static final class State {
        @Nullable private Throwable stopped;
        @Nullable private Throwable held;
    }

    private StoppedTick() {
    }

    static void mark(Throwable stop) {
        STATE.get().stopped = stop;
    }

    // Before each tick: a stop that something swallowed must not colour the next tick.
    static void clear() {
        State state = STATE.get();
        state.stopped = null;
        state.held = null;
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
        State state = STATE.get();
        state.held = state.stopped == null ? failure : state.stopped;
        return null;
    }

    public static void throwHeld() {
        State state = STATE.get();
        Throwable failure = state.held;
        if (failure != null) {
            state.held = null;
            throw StoppedTick.<RuntimeException>unchecked(failure);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> T unchecked(Throwable failure) throws T {
        throw (T) failure;
    }

    public static boolean pending() {
        return STATE.get().stopped != null;
    }
}
