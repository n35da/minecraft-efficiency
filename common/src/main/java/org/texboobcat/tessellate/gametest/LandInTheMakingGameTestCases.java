package org.texboobcat.tessellate.gametest;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.texboobcat.tessellate.region.LandInTheMaking;

// The test holds the server thread while another thread asks the level for land that this thread
// is making. Vanilla answers only from the server thread, so that ask cannot end by itself.
public final class LandInTheMakingGameTestCases {

    private LandInTheMakingGameTestCases() {
    }

    public static void landInTheMakingAnswersForItself(GameTestHelper helper) throws Exception {
        helper.assertTrue(LandInTheMaking.steps() > 0,
            "no chunk of the test world was decorated through LandInTheMaking");

        ServerLevel level = helper.getLevel();
        ChunkPos here = new ChunkPos(helper.absolutePos(BlockPos.ZERO));
        ChunkPos far = new ChunkPos(here.x + 60, here.z + 60);
        ProtoChunk unfinished = new ProtoChunk(far, UpgradeData.EMPTY, level,
            level.registryAccess().registryOrThrow(Registries.BIOME), null);
        unfinished.setStatus(ChunkStatus.CARVERS);
        BlockPos pos = far.getMiddleBlockPosition(70);
        unfinished.setBlockState(pos, Blocks.GOLD_BLOCK.defaultBlockState(), false);
        WorldGenRegion land = new WorldGenRegion(level, List.<ChunkAccess>of(unfinished),
            ChunkStatus.FEATURES, 0);

        long before = LandInTheMaking.answered();
        BlockState seen = elsewhere(() -> {
            BlockState[] found = new BlockState[1];
            LandInTheMaking.during(land, () -> found[0] = level.getBlockState(pos));
            return found[0];
        }, 5_000);
        helper.assertTrue(seen != null, "the ask waited for the server thread");
        helper.assertTrue(seen.is(Blocks.GOLD_BLOCK), "the ask saw " + seen);
        helper.assertTrue(LandInTheMaking.answered() == before + 1, "the answer was not counted");

        ChunkAccess step = elsewhere(() -> {
            ChunkAccess[] found = new ChunkAccess[1];
            LandInTheMaking.during(land, () -> found[0] = level.getChunkSource().getChunk(
                far.x, far.z, ChunkStatus.STRUCTURE_REFERENCES, true));
            return found[0];
        }, 5_000);
        helper.assertTrue(step == unfinished, "an ask for an earlier step got " + step);

        Boolean loaded = elsewhere(() -> {
            boolean[] found = new boolean[1];
            LandInTheMaking.during(land, () -> found[0] = level.getChunkSource().getChunk(
                far.x, far.z, ChunkStatus.FULL, false) != null);
            return found[0];
        }, 5_000);
        helper.assertTrue(Boolean.FALSE.equals(loaded),
            "land in the making passed for loaded land: " + loaded);

        BlockState written = elsewhere(() -> {
            LandInTheMaking.during(land,
                () -> level.setBlock(pos, Blocks.STONE.defaultBlockState(), 3));
            return unfinished.getBlockState(pos);
        }, 5_000);
        helper.assertTrue(written != null && written.is(Blocks.GOLD_BLOCK),
            "the level changed land in the making to " + written);

        // Without it the same ask waits, which shows that the test can see the difference. The
        // server thread answers it after the test.
        helper.assertTrue(elsewhere(() -> level.getBlockState(pos), 300) == null,
            "vanilla answered without the server thread, so this test shows nothing");
        helper.succeed();
    }

    // What the other thread found, or null if it was still waiting.
    private static <T> T elsewhere(Supplier<T> ask, long millis)
            throws InterruptedException, ExecutionException {
        try {
            return CompletableFuture.supplyAsync(ask).get(millis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException waiting) {
            return null;
        }
    }
}
