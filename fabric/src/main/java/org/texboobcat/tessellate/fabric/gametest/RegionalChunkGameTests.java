package org.texboobcat.tessellate.fabric.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.texboobcat.tessellate.gametest.RegionalChunkGameTestCases;

import java.util.UUID;

public final class RegionalChunkGameTests {

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "redstone-ownership")
    public void loadedUnownedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.loadedUnownedUpdates(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "redstone-torches")
    public void torchBurnoutStaysLocal(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.torchBurnoutStaysLocal(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "redstone-boundary")
    public void unloadedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.unloadedUpdates(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "redstone-circuits")
    public void redstoneCircuitsAndConcurrentSignals(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.circuitsAndConcurrentSignals(helper);
    }

    // Fabric API's lookup cache map is changed from several threads at once, as region workers
    // would; with Tessellate's lock no write is lost and nothing throws (review-mt22 R2).
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void lookupCachesSurviveConcurrentWorkers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        java.util.List<Throwable> failures = java.util.Collections.synchronizedList(
            new java.util.ArrayList<>());
        java.util.List<Object> keep = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int lane = t;
            threads.add(new Thread(() -> {
                try {
                    for (int i = 0; i < 400; i++) {
                        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(
                            30_000 + lane * 64 + i % 16, 64, 30_000 + i / 16);
                        keep.add(net.fabricmc.fabric.api.lookup.v1.block.BlockApiCache.create(
                            net.fabricmc.fabric.api.transfer.v1.item.ItemStorage.SIDED, level, pos));
                        if (i % 7 == 0) {
                            ((net.fabricmc.fabric.impl.lookup.block.ServerWorldCache) level)
                                .fabric_invalidateCache(pos);
                        }
                    }
                } catch (Throwable failure) {
                    failures.add(failure);
                }
            }, "tessellate-lookup-test-" + t));
        }
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            try {
                thread.join(20_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failures.add(e);
            }
        }
        helper.assertTrue(failures.isEmpty(), "lookup cache writes failed: " + failures);
        helper.assertTrue(keep.size() == 8 * 400, "every cache was created");
        helper.assertTrue(registerWaitsForLock(level), "the lock is not around fabric_registerCache");
        helper.succeed();
    }

    // Holds Tessellate's lock and checks that a register on another thread waits for it, which
    // shows the wrapper applied (it is optional, so a missing target would pass silently).
    private static boolean registerWaitsForLock(ServerLevel level) {
        Object lock;
        try {
            java.lang.reflect.Field field = ServerLevel.class.getDeclaredField(
                "tessellate$lookupCacheLock");
            field.setAccessible(true);
            lock = field.get(level);
        } catch (ReflectiveOperationException e) {
            return false;
        }
        Thread other = new Thread(() -> net.fabricmc.fabric.api.lookup.v1.block.BlockApiCache.create(
            net.fabricmc.fabric.api.transfer.v1.item.ItemStorage.SIDED, level,
            new net.minecraft.core.BlockPos(31_000, 64, 31_000)), "tessellate-lookup-lock-test");
        boolean blocked = false;
        synchronized (lock) {
            other.start();
            for (int i = 0; i < 200 && !blocked; i++) {
                blocked = other.getState() == Thread.State.BLOCKED;
                Thread.onSpinWait();
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        try {
            other.join(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return blocked;
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400)
    public void mobWalksAroundAWallAWorkerPlaced(GameTestHelper helper) {
        RegionalChunkGameTestCases.mobWalksAroundAWallAWorkerPlaced(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void newTickContainerJoinsItsRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.newTickContainerJoinsItsRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 300)
    public void villagerTradeLevelsUpOnAWorker(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.VillagerTradeGameTestCases
            .villagerTradeLevelsUpOnAWorker(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void edgeEntityWaitsForItsChunk(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.ChunkWaitGameTestCases.edgeEntityWaitsForItsChunk(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200000)
    public void slowChunkKeepsWaitingPastTheOldLimit(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.ChunkWaitGameTestCases
            .slowChunkKeepsWaitingPastTheOldLimit(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void vanillaStepTimersRun(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.VanillaTimerGameTestCases.vanillaStepTimersRun(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void tagSelectorsFindTheSameEntities(GameTestHelper helper)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        org.texboobcat.tessellate.gametest.EntitySelectorGameTestCases
            .tagSelectorsFindTheSameEntities(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void typeTagSelectorsFindTheSameEntities(GameTestHelper helper)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        org.texboobcat.tessellate.gametest.EntitySelectorGameTestCases
            .typeTagSelectorsFindTheSameEntities(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void needsAreSeenAsSoonAsTheyAreMet(GameTestHelper helper)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        org.texboobcat.tessellate.gametest.EntitySelectorGameTestCases
            .needsAreSeenAsSoonAsTheyAreMet(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void onlyMobsWithoutSpawnCostSkipTheirBiome(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.MobCountGameTestCases
            .onlyMobsWithoutSpawnCostSkipTheirBiome(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void aStoppingServerHandsOutChunksWhileItWaits(GameTestHelper helper)
            throws ReflectiveOperationException {
        org.texboobcat.tessellate.gametest.StoppingServerGameTestCases
            .aStoppingServerHandsOutChunksWhileItWaits(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void newAndReplacedHoppersKeepWorking(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.BlockEntityGroupsGameTestCases
            .newAndReplacedHoppersKeepWorking(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void landInTheMakingAnswersForItself(GameTestHelper helper) throws Exception {
        org.texboobcat.tessellate.gametest.LandInTheMakingGameTestCases
            .landInTheMakingAnswersForItself(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void chunkMissBuildsNoCrashReport(GameTestHelper helper) {
        RegionalChunkGameTestCases.chunkMissBuildsNoCrashReport(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void realDifferenceIgnoresOnlyStoppedChunks(GameTestHelper helper) {
        RegionalChunkGameTestCases.realDifferenceIgnoresOnlyStoppedChunks(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 600)
    public void keptChunkListsFollowChunkChanges(GameTestHelper helper) {
        RegionalChunkGameTestCases.keptChunkListsFollowChunkChanges(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 600)
    public void hopperUnpacksAMapChest(GameTestHelper helper) {
        RegionalChunkGameTestCases.hopperUnpacksAMapChest(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 600)
    public void largeSearchesIntoAnotherRegionRerun(GameTestHelper helper) {
        RegionalChunkGameTestCases.largeSearchesIntoAnotherRegionRerun(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 300)
    public void otherModsWrappersStillRun(GameTestHelper helper) {
        RegionalChunkGameTestCases.otherModsWrappersStillRun(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void mainThreadBoundaryHandoffs(GameTestHelper helper) {
        RegionalChunkGameTestCases.mainThreadBoundaryHandoffs(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void compatibilityApiRunsOnLiveOwners(GameTestHelper helper) {
        RegionalChunkGameTestCases.compatibilityApiRunsOnLiveOwners(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 4800)
    public void regionalChunkTicksAndNaturalSpawning(GameTestHelper helper) {
        RegionalChunkGameTestCases.regionalChunkTicksAndNaturalSpawning(
            helper, RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void pathfindingIsConcurrentOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.pathfindingIsConcurrentOnRegionWorkers(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 120)
    public void mobAiTicksOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.mobAiTicksOnRegionWorkers(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void scheduledTickRouterPreservesVanillaContainerSemantics(GameTestHelper helper) {
        RegionalChunkGameTestCases.scheduledTickRouterPreservesVanillaContainerSemantics(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void blockEventRouterPreservesOrderDedupAndMainThreadPackets(GameTestHelper helper) {
        RegionalChunkGameTestCases.blockEventRouterPreservesOrderDedupAndMainThreadPackets(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void auditFixesRouteWorkToTheMainThread(GameTestHelper helper) {
        RegionalChunkGameTestCases.auditFixesRouteWorkToTheMainThread(
            helper, RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void sharedChunkStateSurvivesConcurrentWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.sharedChunkStateSurvivesConcurrentWorkers(helper);
    }

    private static ServerPlayer makeMockPlayer(ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return true;
            }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player);
        return player;
    }
}
