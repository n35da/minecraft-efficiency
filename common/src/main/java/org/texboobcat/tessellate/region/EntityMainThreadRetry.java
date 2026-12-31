package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import javax.annotation.Nullable;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

// An entity ticking on a region worker sometimes reaches for a chunk that is not loaded: a
// villager walking back to a remembered bed or job site, a mob pathing toward the edge of the
// loaded area. Vanilla loads the chunk right there on the main thread; a worker cannot, because
// the main thread is waiting for it.
//
// Until mt.6 the whole entity type moved to the main thread for the rest of the session, so one
// villager at the edge of a village sent every villager on the server to the main thread. Now
// only that entity moves: its tick is stopped where it asked for the chunk, run again in full on
// the main thread after the region phase (where the chunk can load as in vanilla), and its
// next ticks stay on the main thread for a short while, since it will most likely ask again.
// Other entities of the type keep ticking in parallel.
//
// The interrupted tick has already done whatever came before the chunk request, so that one
// tick of that one entity partly runs twice. That is the same exposure the type demotion had
// (its failing tick also stopped halfway), and much smaller than ticking the type serially.
public final class EntityMainThreadRetry {

    private static final Logger LOGGER = LogUtils.getLogger();
    // How long an entity that asked for an unloaded chunk keeps ticking on the main thread.
    private static final long STICKY_NANOS = 10_000_000_000L;

    private static final ConcurrentHashMap<Integer, Long> STICKY = new ConcurrentHashMap<>();
    // Block entities that stopped on a Miss, by level and position. A block entity at a region
    // edge would otherwise partly run twice on every tick; now it ticks on the main thread for
    // the same 10 s as an entity does.
    private record BlockKey(Object level, long pos) {
    }

    private static final ConcurrentHashMap<BlockKey, Long> STICKY_BLOCKS =
        new ConcurrentHashMap<>();
    private static final Set<Object> ANNOUNCED = ConcurrentHashMap.newKeySet();
    private static final LongAdder RETRIED = new LongAdder();
    private static final LongAdder STICKY_TICKS = new LongAdder();
    private static final LongAdder FOREIGN = new LongAdder();

    private EntityMainThreadRetry() {
    }

    // Thrown from a worker's chunk lookup when an entity tick asks to load a chunk.
    public static final class Miss extends RuntimeException {
        private final int chunkX;
        private final int chunkZ;
        private final String need;

        // Always keep the stack: misses are rare, and vanilla's crash-report wrapper in
        // guardEntityTick logs an ERROR when it meets an exception with an empty stack.
        Miss(int chunkX, int chunkZ, String need) {
            super("entity tick needed " + need + " [" + chunkX + ", " + chunkZ + "]", null, false,
                true);
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.need = need;
            StoppedTick.mark(this);
        }
    }

    // The subject of a scheduled block or fluid tick, a random tick or a block event, so those
    // can be rerun on the main thread like entity ticks. kind names the work for the log.
    public record BlockSubject(String kind, Object type) {
    }

    // True when the chunk lookup is inside an entity, block-entity or block tick on a worker, so
    // a Miss can be thrown and that one tick rerun on the main thread.
    public static boolean handles() {
        if (!Config.perTypeFallback || !RegionWorkers.isWorkerThread()) {
            return false;
        }
        Object subject = RegionThreadContext.currentSubject();
        return subject instanceof EntityType<?> || subject instanceof BlockEntityType<?>
            || subject instanceof BlockSubject;
    }

    // Worker thread: a block tick stopped on a Miss; it reruns on the main thread.
    public static void recordBlock(BlockSubject subject, Miss miss) {
        RETRIED.increment();
        if (ANNOUNCED.add(subject)) {
            LOGGER.info("tessellate: a {} of {} needed {} [{}, {}] ({}); that one ran on the main "
                    + "thread while the rest keep running in parallel", subject.kind(),
                subject.type(), miss.need, miss.chunkX, miss.chunkZ, caller(miss));
        }
    }

    public static Miss miss(int chunkX, int chunkZ, Object status) {
        return new Miss(chunkX, chunkZ, "unloaded chunk at status " + status);
    }

    // The entity tick would read a chunk that another region is ticking at the same moment.
    public static Miss foreign(int chunkX, int chunkZ) {
        FOREIGN.increment();
        return new Miss(chunkX, chunkZ, "a chunk another region was ticking");
    }

    // The tick reached code that must only run on the main thread, such as moving a player.
    public static Miss mainThreadOnly(int chunkX, int chunkZ, String what) {
        return new Miss(chunkX, chunkZ, what + " near chunk");
    }

    @Nullable
    public static Miss find(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof Miss miss) {
                return miss;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return null;
    }

    // Worker thread, before ticking: whether this entity still ticks on the main thread.
    public static boolean isSticky(Entity entity) {
        if (STICKY.isEmpty()) {
            return false;
        }
        Long until = STICKY.get(entity.getId());
        if (until == null) {
            return false;
        }
        if (System.nanoTime() - until > 0 || entity.isRemoved()) {
            STICKY.remove(entity.getId(), until);
            return false;
        }
        STICKY_TICKS.increment();
        return true;
    }

    // Worker thread: the entity's tick stopped on a Miss; it will be run again on the main thread.
    public static void record(Entity entity, Miss miss) {
        RETRIED.increment();
        STICKY.put(entity.getId(), System.nanoTime() + STICKY_NANOS);
        EntityType<?> type = entity.getType();
        if (ANNOUNCED.add(type)) {
            LOGGER.info("tessellate: a {} needed {} [{}, {}] ({}); that "
                    + "entity ticks on the main thread for the next {} s while other {} entities "
                    + "keep ticking in parallel",
                BuiltInRegistries.ENTITY_TYPE.getKey(type), miss.need, miss.chunkX, miss.chunkZ,
                caller(miss), STICKY_NANOS / 1_000_000_000L,
                BuiltInRegistries.ENTITY_TYPE.getKey(type));
        }
    }

    // Worker thread, before a block entity ticks: whether it still ticks on the main thread.
    public static boolean isSticky(Object level, net.minecraft.core.BlockPos pos) {
        if (STICKY_BLOCKS.isEmpty()) {
            return false;
        }
        BlockKey key = new BlockKey(level, pos.asLong());
        Long until = STICKY_BLOCKS.get(key);
        if (until == null) {
            return false;
        }
        if (System.nanoTime() - until > 0) {
            STICKY_BLOCKS.remove(key, until);
            return false;
        }
        STICKY_TICKS.increment();
        return true;
    }

    // Worker thread: the block entity at pos stopped on a Miss; it reruns on the main thread and
    // keeps ticking there for a while.
    public static void recordBlockEntity(BlockEntityType<?> type, Object level,
                                         net.minecraft.core.BlockPos pos, Miss miss) {
        recordBlockEntity(type, miss);
        STICKY_BLOCKS.put(new BlockKey(level, pos.asLong()), System.nanoTime() + STICKY_NANOS);
    }

    // Main thread, now and then: forget expired entries, so entities and block entities that
    // never ask again do not stay in the maps (and keep their level reachable) for the session.
    public static void pruneExpired() {
        long now = System.nanoTime();
        STICKY.values().removeIf(until -> now - until > 0);
        STICKY_BLOCKS.values().removeIf(until -> now - until > 0);
    }

    static int stickyEntries() {
        return STICKY.size() + STICKY_BLOCKS.size();
    }

    // Worker thread: a block entity's tick stopped on a Miss; this one tick reruns on the main
    // thread, and the type keeps ticking on workers.
    public static void recordBlockEntity(BlockEntityType<?> type, Miss miss) {
        RETRIED.increment();
        if (ANNOUNCED.add(type)) {
            LOGGER.info("tessellate: a {} block entity needed {} [{}, {}] ({}); that tick ran on "
                    + "the main thread while other {} block entities keep ticking in parallel",
                BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type), miss.need, miss.chunkX,
                miss.chunkZ, caller(miss), BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type));
        }
    }

    // The first frame outside chunk loading and Tessellate, which names the code that asked.
    private static String caller(Miss miss) {
        StackTraceElement[] frames = miss.getStackTrace();
        if (frames.length == 0) {
            return "caller unknown";
        }
        StringBuilder out = new StringBuilder("asked by ");
        int shown = 0;
        for (StackTraceElement frame : frames) {
            String cls = frame.getClassName();
            if (isPlumbing(cls)) {
                continue;
            }
            if (shown > 0) {
                out.append(" <- ");
            }
            out.append(cls.substring(cls.lastIndexOf('.') + 1)).append('.')
                .append(frame.getMethodName());
            if (++shown == 3) {
                break;
            }
        }
        return shown == 0 ? "caller unknown" : out.toString();
    }

    private static final String[] PLUMBING = {"ServerChunkCache", "ChunkSource", "LevelReader",
        "BlockGetter", "CollisionGetter", "SignalGetter", "LevelAccessor"};

    // Chunk lookup and level accessor frames, which say nothing about who asked.
    private static boolean isPlumbing(String cls) {
        if (cls.startsWith("org.texboobcat.") || cls.startsWith("java.") || cls.endsWith("Level")) {
            return true;
        }
        for (String part : PLUMBING) {
            if (cls.contains(part)) {
                return true;
            }
        }
        return false;
    }

    public static long retriedTicks() {
        return RETRIED.sum();
    }

    public static long foreignReads() {
        return FOREIGN.sum();
    }

    public static long stickyTicks() {
        return STICKY_TICKS.sum();
    }

    public static void reset() {
        STICKY.clear();
        STICKY_BLOCKS.clear();
        ANNOUNCED.clear();
        RETRIED.reset();
        STICKY_TICKS.reset();
        FOREIGN.reset();
    }
}
