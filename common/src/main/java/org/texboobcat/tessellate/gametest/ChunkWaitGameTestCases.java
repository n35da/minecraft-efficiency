package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.AABB;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.ChunkWait;

// An edge entity's main-thread rerun that asks for an unloaded full chunk stops for that tick
// while the chunk loads in the background, and goes on once it is there; a loaded chunk changes
// nothing; with the switch off it loads on the spot as vanilla does. The entity is never removed
// or copied, and the background load must finish before the wait would give up.
public final class ChunkWaitGameTestCases {

    private static final int FAR = 300;
    // Longer than mt.41's whole wait (5 s), shorter than the limit for one chunk that does not load.
    private static final long SLOW_NANOS = 7_000_000_000L;

    private ChunkWaitGameTestCases() {
    }

    public static void edgeEntityWaitsForItsChunk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Mob sheep = helper.spawn(net.minecraft.world.entity.EntityTypes.SHEEP, new BlockPos(1, 1, 1));
        sheep.setNoAi(true);
        BlockPos at = sheep.blockPosition();
        long waitedBefore = ChunkWait.waitedTicks();
        long gaveUpBefore = ChunkWait.gaveUp();

        int[] near = {0};
        ChunkWait.run(sheep, () -> {
            level.getChunk(at);
            near[0]++;
        });
        helper.assertTrue(near[0] == 1 && ChunkWait.waitedTicks() == waitedBefore,
            "a loaded chunk made the tick wait");

        int farX = SectionPos.blockToSectionCoord(at.getX()) + FAR;
        int farZ = SectionPos.blockToSectionCoord(at.getZ()) + FAR;
        helper.assertTrue(level.getChunkSource().getChunkNow(farX, farZ) == null,
            "the far chunk was already loaded");
        int[] far = {0};
        Runnable farTick = () -> {
            level.getChunk(farX, farZ);
            far[0]++;
        };
        ChunkWait.run(sheep, farTick);
        helper.assertTrue(far[0] == 0 && ChunkWait.waitedTicks() == waitedBefore + 1,
            "the tick did not wait for an unloaded chunk");
        // The wait must not load the chunk on the spot: if the request blocked the server thread
        // until the chunk was ready (mt.40, q47), the chunk is already there now.
        helper.assertTrue(level.getChunkSource().getChunkNow(farX, farZ) == null,
            "the request loaded the chunk on the spot instead of in the background");
        helper.assertTrue(!sheep.isRemoved(), "the waiting entity was removed");

        int[] off = {0};
        Config.configureChunkWait(false);
        try {
            ChunkWait.run(sheep, () -> {
                level.getChunk(farX + 40, farZ);
                off[0]++;
            });
        } finally {
            Config.configureChunkWait(true);
        }
        helper.assertTrue(off[0] == 1, "with the switch off the chunk did not load on the spot");

        helper.succeedWhen(() -> {
            if (far[0] == 0) {
                ChunkWait.run(sheep, farTick);
            }
            helper.assertTrue(far[0] == 1, "still waiting for the far chunk");
            helper.assertTrue(ChunkWait.gaveUp() == gaveUpBefore,
                "the wait gave up: the chunk did not load in the background");
            helper.assertTrue(!sheep.isRemoved(), "the waiting entity was removed");
            int sheepHere = level.getEntitiesOfClass(Mob.class, new AABB(at).inflate(3),
                mob -> mob.getType() == sheep.getType()).size();
            helper.assertTrue(sheepHere == 1, "expected one sheep, found " + sheepHere);
        });
    }

    // A chunk that takes longer to load than mt.41's 5 s limit: the entity keeps waiting instead of
    // giving up and loading it on the spot (q48 run 2: 5.5 s, two entities gave up). The test
    // keeps the chunk from loading for 7 s by taking the wait's loading ticket away each tick,
    // then lets it load in the background. The test server runs far faster than 20 ticks a
    // second, so the tick limit is set high; the test ends as soon as the chunk is there.
    public static void slowChunkKeepsWaitingPastTheOldLimit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Mob sheep = helper.spawn(net.minecraft.world.entity.EntityTypes.SHEEP, new BlockPos(1, 1, 1));
        sheep.setNoAi(true);
        BlockPos at = sheep.blockPosition();
        long gaveUpBefore = ChunkWait.gaveUp();
        int farX = SectionPos.blockToSectionCoord(at.getX()) - FAR;
        int farZ = SectionPos.blockToSectionCoord(at.getZ()) + FAR + 20;
        net.minecraft.world.level.ChunkPos farPos = new net.minecraft.world.level.ChunkPos(farX, farZ);
        helper.assertTrue(level.getChunkSource().getChunkNow(farX, farZ) == null,
            "the far chunk was already loaded");
        int[] far = {0};
        Runnable farTick = () -> {
            level.getChunk(farX, farZ);
            far[0]++;
        };
        long start = System.nanoTime();
        helper.succeedWhen(() -> {
            boolean slow = System.nanoTime() - start < SLOW_NANOS;
            if (far[0] == 0) {
                ChunkWait.run(sheep, farTick);
                if (slow) {
                    level.getChunkSource().removeTicketWithRadius(
                        net.minecraft.server.level.TicketType.PLAYER_SPAWN, farPos, 0);
                }
            }
            helper.assertTrue(ChunkWait.gaveUp() == gaveUpBefore,
                "the wait gave up and loaded the chunk on the spot while it was still loading");
            helper.assertTrue(!slow, "the chunk is still being held back");
            helper.assertTrue(far[0] == 1, "still waiting for the far chunk");
            helper.assertTrue(!sheep.isRemoved(), "the waiting entity was removed");
        });
    }
}
