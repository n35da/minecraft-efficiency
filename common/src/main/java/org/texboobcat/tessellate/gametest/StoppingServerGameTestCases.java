package org.texboobcat.tessellate.gametest;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.texboobcat.tessellate.region.RegionTracker;

// Homestead's stop waits, on the server thread, for terrain jobs, and one of them can ask the
// server for a chunk. Outside a tick's own time vanilla leaves such an ask waiting, for ever if
// the server thread waits for the asker (MinecraftServerMixin).
public final class StoppingServerGameTestCases {

    private StoppingServerGameTestCases() {
    }

    public static void aStoppingServerHandsOutChunksWhileItWaits(GameTestHelper helper)
            throws ReflectiveOperationException {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        ChunkPos far = new ChunkPos(helper.absolutePos(BlockPos.ZERO));
        CompletableFuture<ChunkAccess> asked = CompletableFuture.supplyAsync(
            () -> level.getChunkSource().getChunk(far.x + 40, far.z + 40,
                ChunkStatus.STRUCTURE_STARTS, true));

        // The test server runs its ticks back to back, so its next tick is planned far ahead and
        // it always has time for chunk work. A server that has begun to stop has none. The names
        // are those of the development environment, the only place where this runs.
        Field nextTick = MinecraftServer.class.getDeclaredField("nextTickTime");
        Field delayedTasks = MinecraftServer.class.getDeclaredField("delayedTasksMaxNextTickTime");
        nextTick.setAccessible(true);
        delayedTasks.setAccessible(true);
        long planned = nextTick.getLong(server);
        nextTick.setLong(server, 0L);
        delayedTasks.setLong(server, 0L);
        String withoutHelp;
        CompletableFuture<Boolean> many;
        try {
            waitFor(server, asked, 500);
            withoutHelp = outcome(asked);
            RegionTracker.beginShutdown();
            waitFor(server, asked, 10_000);
            // A terrain job goes on asking, for every tree it plants: answered at once, one after
            // the other, not one in every round of serving.
            many = CompletableFuture.supplyAsync(() -> {
                for (int i = 0; i < 200; i++) {
                    level.getChunkSource().getChunk(far.x + 40, far.z + 40,
                        ChunkStatus.STRUCTURE_STARTS, true);
                }
                return true;
            });
            waitFor(server, many, 3_000);
        } finally {
            RegionTracker.serverStarting();
            nextTick.setLong(server, planned);
        }
        helper.assertTrue("waiting".equals(withoutHelp),
            "the wait shows nothing: the request was already " + withoutHelp);
        helper.assertTrue("served".equals(outcome(asked)),
            "a stopping server left a request for a chunk " + outcome(asked));
        helper.assertTrue(many.isDone() && !many.isCompletedExceptionally(),
            "a stopping server was slow to answer many requests for a chunk");
        helper.succeed();
    }

    private static String outcome(CompletableFuture<ChunkAccess> asked) {
        if (!asked.isDone()) {
            return "waiting";
        }
        return asked.handle((chunk, failure) -> failure != null ? "failed: " + failure
            : chunk == null ? "answered with nothing" : "served").join();
    }

    private static void waitFor(MinecraftServer server, CompletableFuture<?> asked, long millis) {
        long end = System.nanoTime() + millis * 1_000_000L;
        server.managedBlock(() -> asked.isDone() || System.nanoTime() - end >= 0);
    }
}
