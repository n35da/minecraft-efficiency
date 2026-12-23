package org.texboobcat.tessellate.fabric.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import org.texboobcat.tessellate.gametest.RegionalChunkGameTestCases;

import java.util.UUID;

public final class RegionalChunkGameTests {

    @GameTest(maxTicks = 400, environment = "tessellate:redstone-ownership")
    public void loadedUnownedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.loadedUnownedUpdates(helper);
    }

    @GameTest(maxTicks = 400, environment = "tessellate:redstone-torches")
    public void torchBurnoutStaysLocal(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.torchBurnoutStaysLocal(helper);
    }

    @GameTest(maxTicks = 200, environment = "tessellate:redstone-boundary")
    public void unloadedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.unloadedUpdates(helper);
    }

    @GameTest(maxTicks = 400, environment = "tessellate:redstone-circuits")
    public void redstoneCircuitsAndConcurrentSignals(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.circuitsAndConcurrentSignals(helper);
    }

    // Fabric API's lookup cache map is changed from several threads at once, as region workers
    // would; with Tessellate's lock no write is lost and nothing throws (review-mt22 R2).
    @GameTest(maxTicks = 100)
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
                            ((net.fabricmc.fabric.impl.lookup.block.ServerLevelCache) level)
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
        helper.succeed();
    }

    @GameTest(maxTicks = 100)
    public void mainThreadBoundaryHandoffs(GameTestHelper helper) {
        RegionalChunkGameTestCases.mainThreadBoundaryHandoffs(helper);
    }

    @GameTest(maxTicks = 200)
    public void compatibilityApiRunsOnLiveOwners(GameTestHelper helper) {
        RegionalChunkGameTestCases.compatibilityApiRunsOnLiveOwners(helper);
    }

    @GameTest(maxTicks = 4800, skyAccess = true)
    public void regionalChunkTicksAndNaturalSpawning(GameTestHelper helper) {
        RegionalChunkGameTestCases.regionalChunkTicksAndNaturalSpawning(
            helper, RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(maxTicks = 200)
    public void pathfindingIsConcurrentOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.pathfindingIsConcurrentOnRegionWorkers(helper);
    }

    @GameTest(maxTicks = 120, padding = 16)
    public void mobAiTicksOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.mobAiTicksOnRegionWorkers(helper);
    }

    @GameTest(maxTicks = 100)
    public void scheduledTickRouterPreservesVanillaContainerSemantics(GameTestHelper helper) {
        RegionalChunkGameTestCases.scheduledTickRouterPreservesVanillaContainerSemantics(helper);
    }

    @GameTest(maxTicks = 100)
    public void blockEventRouterPreservesOrderDedupAndMainThreadPackets(GameTestHelper helper) {
        RegionalChunkGameTestCases.blockEventRouterPreservesOrderDedupAndMainThreadPackets(helper);
    }

    @GameTest(maxTicks = 100)
    public void auditFixesRouteWorkToTheMainThread(GameTestHelper helper) {
        RegionalChunkGameTestCases.auditFixesRouteWorkToTheMainThread(
            helper, RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(maxTicks = 100)
    public void sharedChunkStateSurvivesConcurrentWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.sharedChunkStateSurvivesConcurrentWorkers(helper);
    }

    private static ServerPlayer makeMockPlayer(ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile,
            ClientInformation.createDefault()) {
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
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }
}
