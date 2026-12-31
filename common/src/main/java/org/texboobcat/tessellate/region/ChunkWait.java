package org.texboobcat.tessellate.region;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import javax.annotation.Nullable;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.texboobcat.tessellate.Config;

// Lets an entity wait for an unloaded chunk instead of the whole server waiting for it.
//
// An entity that asked a region worker for an unloaded chunk reruns on the main thread, where
// vanilla loads the chunk on the spot: it adds a ticket and blocks until the chunk is generated.
// For a chunk that was never generated that takes seconds, and every player waits (q45: a
// Naturalist whale checking for water at the edge of the loaded area, 3 to 5 s each time).
//
// While such a rerun runs, a request to load a full chunk that is not loaded yet adds a loading
// ticket that lasts until the chunk is loaded (so it loads in the background, without blocking) and stops this entity's tick for this
// server tick instead of blocking. The entity is not removed, moved or copied; its next ticks run
// on the main thread as before and go on normally once the chunk is there. Nothing changes for
// entities whose chunks are loaded, for players, or for anything that is not such a rerun.
// After MAX_WAIT_NANOS of waiting the next tick runs as vanilla does, blocking, so no entity can
// wait forever. compatibility.waitForUnloadedChunks = false turns all of this off.
public final class ChunkWait {

    static final long MAX_WAIT_NANOS = 5_000_000_000L;
    private static final long FORGET_NANOS = 60_000_000_000L;

    // Thrown on the main thread from the chunk request; caught in run() below.
    public static final class Waiting extends RuntimeException {
        private final int chunkX;
        private final int chunkZ;

        Waiting(int chunkX, int chunkZ) {
            super("entity tick waits for chunk [" + chunkX + ", " + chunkZ + "]", null, false,
                false);
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            StoppedTick.mark(this);
        }

        public int chunkX() {
            return this.chunkX;
        }

        public int chunkZ() {
            return this.chunkZ;
        }
    }

    // Entity id -> when it first had to wait, while it waits.
    private static final ConcurrentHashMap<Integer, Long> WAITING = new ConcurrentHashMap<>();
    private static final LongAdder WAITED_TICKS = new LongAdder();
    private static final LongAdder GAVE_UP = new LongAdder();

    // The entity whose rerun is running on the main thread, or null. Main thread only.
    @Nullable
    private static Entity current;

    private ChunkWait() {
    }

    // Main thread: true while a rerun that may wait is running, so the chunk request should not
    // block for a full chunk that is not loaded.
    public static boolean active() {
        return current != null;
    }

    // Main thread: runs one deferred rerun of this entity's tick, letting it wait for chunks.
    public static void run(Entity entity, Runnable tick) {
        if (!Config.waitForUnloadedChunks || entity instanceof Player || current != null) {
            tick.run();
            return;
        }
        int id = entity.getId();
        Long since = WAITING.get(id);
        long now = System.nanoTime();
        if (since != null && now - since >= MAX_WAIT_NANOS) {
            // Waited long enough: load as vanilla does this time.
            WAITING.remove(id);
            GAVE_UP.increment();
            tick.run();
            return;
        }
        current = entity;
        try {
            tick.run();
            WAITING.remove(id);
        } catch (Waiting waiting) {
            WAITING.putIfAbsent(id, now);
            WAITED_TICKS.increment();
        } finally {
            current = null;
        }
    }

    // Main thread, inside a chunk request: the reason to stop the tick, if it should wait.
    public static Waiting waiting(int chunkX, int chunkZ) {
        return new Waiting(chunkX, chunkZ);
    }

    @Nullable
    public static Waiting find(@Nullable Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof Waiting waiting) {
                return waiting;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    // Main thread, now and then: forget entities that stopped waiting without a further rerun.
    public static void prune() {
        long now = System.nanoTime();
        WAITING.values().removeIf(since -> now - since > FORGET_NANOS);
    }

    public static long waitedTicks() {
        return WAITED_TICKS.sum();
    }

    public static long gaveUp() {
        return GAVE_UP.sum();
    }

    static int waiting() {
        return WAITING.size();
    }

    static void resetForTest() {
        WAITING.clear();
        WAITED_TICKS.reset();
        GAVE_UP.reset();
        current = null;
    }
}
