package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import javax.annotation.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.slf4j.Logger;

// A thread that places trees, structures and their creatures in a new chunk is given a view of the
// unfinished land. Code that asks the level itself instead waits for the server thread, which
// waits for the finished chunk, which waits for the first: the server stands still for good. A
// drowned that a structure placed on a zombie nautilus did that on a test PC (q59), and vanilla
// does the same. Such a question is answered from the unfinished land.
public final class LandInTheMaking {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadLocal<LandInTheMaking> CURRENT = new ThreadLocal<>();
    private static final AtomicBoolean TOLD = new AtomicBoolean();
    private static final AtomicLong ANSWERED = new AtomicLong();
    private static final AtomicLong STEPS = new AtomicLong();

    private final WorldGenRegion land;
    private final Long2ObjectOpenHashMap<LevelChunk> views = new Long2ObjectOpenHashMap<>();

    private LandInTheMaking(WorldGenRegion land) {
        this.land = land;
    }

    public static void during(LevelAccessor land, Runnable step) {
        if (!(land instanceof WorldGenRegion region)) {
            step.run();
            return;
        }
        LandInTheMaking outer = CURRENT.get();
        CURRENT.set(new LandInTheMaking(region));
        STEPS.incrementAndGet();
        try {
            step.run();
        } finally {
            if (outer == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(outer);
            }
        }
    }

    // The chunk, if this thread is making land that holds it. Null leaves the question to vanilla.
    @Nullable
    public static ChunkAccess answer(ServerLevel level, int x, int z, ChunkStatus status) {
        LandInTheMaking current = CURRENT.get();
        if (current == null || current.land.getLevel() != level || !current.land.hasChunk(x, z)) {
            return null;
        }
        ChunkAccess chunk = current.land.getChunk(x, z, ChunkStatus.EMPTY, false);
        if (chunk == null) {
            return null;
        }
        if (status == ChunkStatus.FULL) {
            return current.finished(level, chunk);
        }
        return chunk.getStatus().isOrAfter(status) ? chunk : null;
    }

    @Nullable
    private ChunkAccess finished(ServerLevel level, ChunkAccess chunk) {
        if (chunk instanceof ImposterProtoChunk finished) {
            return finished.getWrapped();
        }
        if (chunk instanceof ProtoChunk unfinished) {
            ChunkPos pos = chunk.getPos();
            tell(pos.x, pos.z);
            return this.views.computeIfAbsent(pos.toLong(),
                key -> new UnfinishedChunk(level, unfinished));
        }
        return chunk instanceof LevelChunk ? chunk : null;
    }

    // Whether this thread is making this chunk, so that it can't be finished yet.
    public static boolean unfinishedHere(ServerLevel level, int x, int z) {
        LandInTheMaking current = CURRENT.get();
        if (current == null || current.land.getLevel() != level || !current.land.hasChunk(x, z)) {
            return false;
        }
        ChunkAccess chunk = current.land.getChunk(x, z, ChunkStatus.EMPTY, false);
        return chunk instanceof ProtoChunk && !(chunk instanceof ImposterProtoChunk);
    }

    private static void tell(int x, int z) {
        ANSWERED.incrementAndGet();
        if (TOLD.compareAndSet(false, true)) {
            LOGGER.info("tessellate: a mod asked for the chunk at {} {} while that land was being "
                + "made, which freezes a server for good; it is answered from the unfinished land. "
                + "Told once. Asked by: {}", x, z, StackWalker.getInstance().walk(
                    frames -> frames.skip(5).limit(12).map(StackWalker.StackFrame::toString)
                        .collect(Collectors.joining(" < "))));
        }
    }

    public static long answered() {
        return ANSWERED.get();
    }

    public static long steps() {
        return STEPS.get();
    }
}
