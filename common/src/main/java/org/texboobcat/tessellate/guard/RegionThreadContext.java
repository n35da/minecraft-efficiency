package org.texboobcat.tessellate.guard;

import org.texboobcat.tessellate.region.Region;

import javax.annotation.Nullable;
import java.util.function.LongFunction;

// Which region, if any, the current thread is ticking.
//
// A null current region means the main thread, which is allowed to touch anything. This is the
// single source of truth used by the ownership guard during parallel execution.
public final class RegionThreadContext {

    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<>();

    private RegionThreadContext() {
    }

    // A thread that carries its own binding. Region workers ask for it several times for each
    // chunk they read, and a field is quicker to find than a ThreadLocal's entry.
    public abstract static class BoundThread extends Thread {
        // Touched by this thread alone.
        @Nullable private Binding binding;

        protected BoundThread(Runnable target, String name) {
            super(target, name);
        }
    }

    // One worker's binding to the region it is ticking.
    //
    // Besides the region, a binding carries what the ownership audit needs to answer quickly on
    // the hot chunk-read path: the level the region belongs to, a lookup from chunk to owning
    // region, and a one-entry cache of the last chunk that passed. It also records what the worker
    // is ticking right now (an entity or block-entity type), so a violation or a failure can be
    // pinned on one type instead of on the whole server.
    //
    // Mutable state is only ever touched by the owning thread, so it needs no synchronisation.
    public static final class Binding {
        private final Region region;
        private final String levelKey;
        @Nullable private final Object level;
        @Nullable private final LongFunction<Region> ownerOf;

        private long cachedChunk;
        // 0 = nothing cached, 1 = reads of cachedChunk are fine, 2 = reads and writes are fine.
        private int cachedGrant;
        @Nullable private Object subject;
        private int violations;

        Binding(Region region, String levelKey, @Nullable Object level,
                @Nullable LongFunction<Region> ownerOf) {
            this.region = region;
            this.levelKey = levelKey;
            this.level = level;
            this.ownerOf = ownerOf;
        }

        public Region region() {
            return this.region;
        }

        public String levelKey() {
            return this.levelKey;
        }

        @Nullable
        public Object level() {
            return this.level;
        }

        // True if another region owns the chunk. Without an owner lookup (async mode) nothing
        // is known to be owned elsewhere.
        public boolean ownedElsewhere(long chunkPos) {
            Region owner = ownerOf(chunkPos);
            return owner != null && owner != this.region;
        }

        @Nullable
        Region ownerOf(long chunkPos) {
            if (this.ownerOf == null) {
                return this.region.ownsChunkLong(chunkPos) ? this.region : null;
            }
            return this.ownerOf.apply(chunkPos);
        }

        boolean cachedAllows(long chunkPos, int grant) {
            return this.cachedGrant >= grant && this.cachedChunk == chunkPos;
        }

        void cache(long chunkPos, int grant) {
            if (this.cachedChunk != chunkPos || this.cachedGrant < grant) {
                this.cachedChunk = chunkPos;
                this.cachedGrant = grant;
            }
        }

        int countViolation() {
            return ++this.violations;
        }

        // What this worker is ticking right now, or null between ticks.
        @Nullable
        public Object subject() {
            return this.subject;
        }

        // Sets the current subject and returns the previous one, for restoring in a finally block.
        @Nullable
        public Object enterSubject(@Nullable Object newSubject) {
            Object previous = this.subject;
            this.subject = newSubject;
            return previous;
        }

        public void exitSubject(@Nullable Object previous) {
            this.subject = previous;
        }
    }

    public static void enter(Region region, String levelKey) {
        enter(region, levelKey, null, null);
    }

    // Binds the current thread to region. level and ownerOf let the ownership audit tell a
    // chunk owned by another region apart from the unowned buffer between regions.
    public static void enter(Region region, String levelKey, @Nullable Object level,
                             @Nullable LongFunction<Region> ownerOf) {
        Binding binding = new Binding(region, levelKey, level, ownerOf);
        if (Thread.currentThread() instanceof BoundThread bound) {
            bound.binding = binding;
        } else {
            CURRENT.set(binding);
        }
    }

    public static void exit() {
        clear();
    }

    public static void clear() {
        if (Thread.currentThread() instanceof BoundThread bound) {
            bound.binding = null;
        } else {
            CURRENT.remove();
        }
    }

    @Nullable
    public static Binding currentBinding() {
        return Thread.currentThread() instanceof BoundThread bound
            ? bound.binding : CURRENT.get();
    }

    @Nullable
    public static Region current() {
        Binding binding = currentBinding();
        return binding == null ? null : binding.region();
    }

    // The type the current worker is ticking, or null on the main thread or between ticks.
    @Nullable
    public static Object currentSubject() {
        Binding binding = currentBinding();
        return binding == null ? null : binding.subject();
    }

    public static boolean onMainThread() {
        return currentBinding() == null;
    }
}
