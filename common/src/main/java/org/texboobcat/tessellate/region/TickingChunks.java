package org.texboobcat.tessellate.region;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.RandomAccess;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.world.level.chunk.LevelChunk;

// One region's ticking chunks, asked of its holders the first time the list is used, which is
// normally inside that region's task on a worker (q28: asking every holder on the main thread cost
// 2.6 ms a tick). The first use fills the list once; every later use, from any thread, sees the
// same chunks, and callers may reorder them as with an ArrayList. A holder is asked exactly as
// vanilla asks it (getTickingChunk), only later in the same tick: in barrier mode while the main
// thread waits for the workers; with asyncRegionLoops a list no spawn task used may be filled while
// the main thread goes on, which is still safe because the holder lists are never changed in place
// and asking does not wait for the main thread (review-mt32).
public final class TickingChunks extends AbstractList<LevelChunk> implements RandomAccess {

    private static final AtomicLong ON_WORKERS = new AtomicLong();
    private static final AtomicLong ON_MAIN = new AtomicLong();

    private final List<ChunkHolder> holders;
    private volatile ArrayList<LevelChunk> chunks;

    public TickingChunks(List<ChunkHolder> holders) {
        this.holders = holders;
    }

    // False only when the list is sure to be empty, without asking the holders.
    public static boolean mayHaveChunks(List<LevelChunk> list) {
        if (list instanceof TickingChunks lazy) {
            ArrayList<LevelChunk> filled = lazy.chunks;
            return filled == null ? !lazy.holders.isEmpty() : !filled.isEmpty();
        }
        return !list.isEmpty();
    }

    private ArrayList<LevelChunk> chunks() {
        ArrayList<LevelChunk> filled = this.chunks;
        if (filled == null) {
            synchronized (this) {
                filled = this.chunks;
                if (filled == null) {
                    filled = ask(this.holders);
                    (RegionWorkers.isWorkerThread() ? ON_WORKERS : ON_MAIN).incrementAndGet();
                    this.chunks = filled;
                }
            }
        }
        return filled;
    }

    static ArrayList<LevelChunk> ask(List<ChunkHolder> holders) {
        ArrayList<LevelChunk> chunks = new ArrayList<>(holders.size());
        for (ChunkHolder holder : holders) {
            LevelChunk chunk = holder.getTickingChunk();
            if (chunk != null) {
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    // A random order drawn from the level's own random source, as vanilla draws it.
    public static void shuffle(List<LevelChunk> list, net.minecraft.util.RandomSource random) {
        for (int i = list.size(); i > 1; i--) {
            int j = random.nextInt(i);
            list.set(i - 1, list.set(j, list.get(i - 1)));
        }
    }

    @Override
    public LevelChunk get(int index) {
        return chunks().get(index);
    }

    @Override
    public LevelChunk set(int index, LevelChunk chunk) {
        return chunks().set(index, chunk);
    }

    @Override
    public int size() {
        return chunks().size();
    }

    public static long filledOnWorkers() {
        return ON_WORKERS.get();
    }

    public static long filledOnMain() {
        return ON_MAIN.get();
    }
}
