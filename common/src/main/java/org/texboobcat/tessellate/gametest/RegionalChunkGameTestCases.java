package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathTypeCache;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.monster.Monster;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.PhaseStats;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.RegionalLevelTicks;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

// Checks the vanilla systems moved into the regional chunk task.
public final class RegionalChunkGameTestCases {

    private RegionalChunkGameTestCases() {
    }

    // Another mod's wrapper around a call Tessellate wraps still runs, also on region workers
    // (S14), and the startup scan sees such wrappers by their merged name (review-mt23 R3, R4).
    public static void otherModsWrappersStillRun(GameTestHelper helper) {
        helper.assertTrue(Boolean.getBoolean("tessellate.testProbes"),
            "run GameTests with -Dtessellate.testProbes=true so the probe wrapper is applied");
        long calls = org.texboobcat.tessellate.diag.WrapperProbe.calls();
        long workerCalls = org.texboobcat.tessellate.diag.WrapperProbe.workerCalls();
        java.util.List<String> merged = org.texboobcat.tessellate.diag.MixinNeighbours.wrappers(
            ServerLevel.class, "no.such.package.");
        helper.assertTrue(merged.stream().anyMatch(name ->
                name.contains("LevelTicksWrapperProbeMixin#wrapOperation$")),
            "the merged-wrapper scan did not find the probe: " + merged);
        helper.assertTrue(org.texboobcat.tessellate.diag.MixinNeighbours.wrappers(
                ServerLevel.class, "org.texboobcat.tessellate.").stream()
                .noneMatch(name -> name.contains("LevelTicksWrapperProbeMixin")),
            "the scan lists Tessellate's own wrappers");
        // A single region runs on the main thread, so force a distant chunk: its own region
        // makes two, and the drains go to workers.
        ServerLevel level = helper.getLevel();
        net.minecraft.world.level.ChunkPos far = net.minecraft.world.level.ChunkPos.containing(
            helper.absolutePos(BlockPos.ZERO).offset(16 * 300, 0, -16 * 300));
        // GameTestRunner unforces every forced chunk when the batch ends.
        level.setChunkForced(far.x(), far.z(), true);
        boolean parallel = Config.regionsEnabled && Config.scopedScheduledTicks
            && Config.parallelTickingConfigured();
        // The far chunk may hold no scheduled tick of its own (a flake on Dec 24, 1 in 40):
        // schedule a harmless one there every tick until the probe has seen a worker call.
        BlockPos farBlock = new BlockPos(far.getMinBlockX() + 8,
            helper.absolutePos(BlockPos.ZERO).getY(), far.getMinBlockZ() + 8);
        helper.onEachTick(() -> {
            if (level.isLoaded(farBlock)
                    && !level.getBlockTicks().hasScheduledTick(farBlock, Blocks.STONE)) {
                level.scheduleTick(farBlock, Blocks.STONE, 1);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(org.texboobcat.tessellate.diag.WrapperProbe.calls() > calls,
                "a wrapper inside Tessellate's scheduled-tick wrapper never ran");
            helper.assertTrue(!parallel
                    || org.texboobcat.tessellate.diag.WrapperProbe.workerCalls() > workerCalls,
                "a wrapper inside Tessellate's scheduled-tick wrapper never ran on a region worker");
        });
    }

    // S9: an entity search from a worker whose box reaches a cell another region ticks stops
    // that tick with a foreign-chunk miss, so it reruns on the main thread, where the search
    // finds the same entities a serial server would. (Without a tick subject the read is only
    // audited; not tested here, since that records an ownership violation other tests check.)
    public static void largeSearchesIntoAnotherRegionRerun(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        BlockPos near = helper.absolutePos(BlockPos.ZERO).above(2);
        // Far enough that tests in between cannot join the two into one region.
        BlockPos far = near.offset(16 * 64, 0, 0);
        // GameTestRunner unforces every forced chunk when the batch ends.
        level.setChunkForced(near.getX() >> 4, near.getZ() >> 4, true);
        level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, true);
        Region[] owners = new Region[2];
        Entity[] pig = new Entity[1];
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
            near.getX() - 8, near.getY() - 8, near.getZ() - 8,
            far.getX() + 8, far.getY() + 8, far.getZ() + 8);
        helper.startSequence()
            .thenWaitUntil(() -> {
                // Another test's batch end may unforce them while this one waits (review-mt24 T4).
                level.setChunkForced(near.getX() >> 4, near.getZ() >> 4, true);
                level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, true);
                helper.assertTrue(level.isPositionEntityTicking(near)
                    && level.isPositionEntityTicking(far), "waiting for both chunks to tick");
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(near));
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(far));
                owners[0] = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(near));
                owners[1] = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(far));
                helper.assertTrue(owners[0] != null && owners[1] != null && owners[0] != owners[1],
                    "waiting for the two chunks to belong to two regions");
            })
            .thenExecute(() -> {
                pig[0] = net.minecraft.world.entity.EntityTypes.PIG.create(level,
                    net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                helper.assertTrue(pig[0] != null, "could not create a pig");
                pig[0].setPos(far.getX() + 0.5, far.getY(), far.getZ() + 0.5);
                level.addFreshEntity(pig[0]);
            })
            .thenWaitUntil(() -> helper.assertTrue(
                level.getEntities((Entity) null, box, e -> e == pig[0]).contains(pig[0]),
                "the serial search does not find the pig yet"))
            .thenExecute(() -> {
                assertForeignSearchStops(helper, level, index, owners[0], box);
                helper.succeed();
            });
    }

    // review-mt18: a hopper ticking on a worker pulls from an unopened chest whose loot table
    // holds an explorer map. Unpacking searches for a structure, so on a worker it must stop
    // before anything changes (the loot table stays) and rerun on the main thread; the items must
    // still arrive, and parallel ticking must stay on. A far forced chunk gives a second region,
    // so the work below really runs on workers (review-mt24 T5).
    public static void hopperUnpacksAMapChest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        BlockPos hopperPos = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockPos chestPos = hopperPos.above();
        BlockPos far = hopperPos.offset(16 * 64, 0, 0);
        // GameTestRunner unforces every forced chunk when the batch ends.
        level.setChunkForced(hopperPos.getX() >> 4, hopperPos.getZ() >> 4, true);
        level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, true);
        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        helper.assertTrue(level.getBlockEntity(chestPos)
                instanceof net.minecraft.world.level.block.entity.ChestBlockEntity,
            "no chest block entity");
        net.minecraft.world.level.block.entity.ChestBlockEntity chest =
            (net.minecraft.world.level.block.entity.ChestBlockEntity) level.getBlockEntity(chestPos);
        chest.setLootTable(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.LOOT_TABLE,
                net.minecraft.resources.Identifier.withDefaultNamespace("chests/shipwreck_map")),
            20261223L);
        Region[] owner = new Region[1];
        helper.startSequence()
            .thenWaitUntil(() -> {
                level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, true);
                helper.assertTrue(level.isPositionEntityTicking(chestPos)
                    && level.isPositionEntityTicking(far), "waiting for both chunks to tick");
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(chestPos));
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(far));
                owner[0] = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(chestPos));
                Region other = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(far));
                helper.assertTrue(owner[0] != null && other != null && owner[0] != other,
                    "waiting for the two chunks to belong to two regions");
            })
            .thenExecute(() -> assertUnpackStopsOnAWorker(helper, level, index, owner[0], chest))
            .thenExecute(() -> level.setBlockAndUpdate(hopperPos, Blocks.HOPPER.defaultBlockState()))
            .thenWaitUntil(() -> {
                helper.assertTrue(chest.getLootTable() == null, "the chest is not unpacked yet");
                int items = 0;
                for (BlockPos pos : List.of(chestPos, hopperPos)) {
                    if (level.getBlockEntity(pos) instanceof net.minecraft.world.Container container) {
                        for (int slot = 0; slot < container.getContainerSize(); slot++) {
                            items += container.getItem(slot).getCount();
                        }
                    }
                }
                helper.assertTrue(items > 0, "the unpacked chest and hopper hold no items");
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "parallel ticking stopped: " + RegionTracker.degradeReason());
            })
            .thenSucceed();
    }

    // A hopper's read of the chest on a worker, as its tick does it: the unpack must stop before
    // it clears the loot table.
    private static void assertUnpackStopsOnAWorker(GameTestHelper helper, ServerLevel level,
            LevelRegionIndex index, Region region,
            net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
        java.util.concurrent.atomic.AtomicReference<Throwable> stop =
            new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean onWorker =
            new java.util.concurrent.atomic.AtomicBoolean();
        RegionWorkers.runAllAndWait(List.of(() -> {
            onWorker.set(RegionWorkers.isWorkerThread());
            RegionThreadContext.enter(region, index.levelKey(), level, index.ownerLookup());
            RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
            Object previous = binding.enterSubject(
                net.minecraft.world.level.block.entity.BlockEntityTypes.HOPPER);
            try {
                chest.getItem(0);
            } catch (Throwable failure) {
                stop.set(failure);
            } finally {
                binding.exitSubject(previous);
                RegionThreadContext.exit();
            }
        }, () -> { }));
        helper.assertTrue(onWorker.get(), "the unpack did not run on a region worker");
        if (Config.perTypeFallback) {
            helper.assertTrue(stop.get() instanceof
                    org.texboobcat.tessellate.region.EntityMainThreadRetry.Miss,
                "unpacking on a worker did not stop for a rerun: " + stop.get());
            helper.assertTrue(chest.getLootTable() != null,
                "the stopped unpack cleared the loot table, so the rerun would find no loot");
        }
    }

    // E7: a block placed by a worker across a walking mob's path marks the path for a delayed
    // re-path; the mob's next navigation tick finds a new path around the wall. The test checks
    // the new path, not the arrival: a pig with no goals stands still for good once vanilla's
    // stuck detection stops it (review-mt24 T6).
    public static void mobWalksAroundAWallAWorkerPlaced(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 6; z++) {
                level.setBlockAndUpdate(helper.absolutePos(new BlockPos(x, 0, z)),
                    Blocks.STONE.defaultBlockState());
                for (int y = 1; y <= 4; y++) {
                    level.setBlockAndUpdate(helper.absolutePos(new BlockPos(x, y, z)),
                        Blocks.AIR.defaultBlockState());
                }
            }
        }
        BlockPos goal = helper.absolutePos(new BlockPos(7, 1, 2));
        // A freshly placed test chunk joins a region when the next topology update runs,
        // which is not always before the test's first tick.
        Region[] region = new Region[1];
        Mob mob = helper.spawnWithNoFreeWill(net.minecraft.world.entity.EntityTypes.PIG,
            new BlockPos(1, 1, 2));
        boolean[] walled = new boolean[1];
        net.minecraft.world.level.pathfinder.Path[] before = new net.minecraft.world.level.pathfinder.Path[1];
        helper.startSequence()
            .thenWaitUntil(() -> {
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(goal));
                region[0] = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(goal));
                helper.assertTrue(region[0] != null, "waiting for the test chunk to join a region");
            })
            .thenWaitUntil(() -> helper.assertTrue(mob.onGround() && mob.getNavigation().moveTo(
                    goal.getX() + 0.5, goal.getY(), goal.getZ() + 0.5, 1.0),
                "no path to the goal before the wall"))
            .thenWaitUntil(() -> helper.assertTrue(mob.getX() > helper.absolutePos(
                    new BlockPos(2, 0, 0)).getX(), "the mob has not started walking"))
            .thenExecute(() -> {
                before[0] = mob.getNavigation().getPath();
                RegionWorkers.runAllAndWait(List.of(() -> {
                    RegionThreadContext.enter(region[0], index.levelKey(), level, index.ownerLookup());
                    try {
                        // A wide gap at z 3 to 6, so a corner of the test area cannot trap the mob.
                        for (int z = 0; z <= 2; z++) {
                            for (int y = 1; y <= 2; y++) {
                                level.setBlockAndUpdate(helper.absolutePos(new BlockPos(4, y, z)),
                                    Blocks.OBSIDIAN.defaultBlockState());
                            }
                        }
                        walled[0] = true;
                    } finally {
                        RegionThreadContext.exit();
                    }
                }, () -> { }));
                helper.assertTrue(walled[0], "the worker did not place the wall");
            })
            .thenWaitUntil(() -> assertPathAvoidsWall(helper, mob, before[0]))
            .thenSucceed();
    }

    private static void assertPathAvoidsWall(GameTestHelper helper, Mob mob,
            net.minecraft.world.level.pathfinder.Path before) {
        net.minecraft.world.level.pathfinder.Path path = mob.getNavigation().getPath();
        helper.assertTrue(path != null && path != before && path.canReach(),
            "the mob has no new path to the goal since the wall: " + path);
        for (int n = 0; n < path.getNodeCount(); n++) {
            BlockPos local = helper.relativePos(path.getNodePos(n));
            boolean inWall = local.getX() == 4 && local.getZ() <= 2
                && local.getY() >= 1 && local.getY() <= 2;
            helper.assertTrue(!inWall, "the new path still goes through the wall at " + local);
        }
        helper.assertTrue(RegionTracker.parallelAllowed(),
            "parallel ticking stopped: " + RegionTracker.degradeReason());
    }

    // q25: the chunk holders' sorting into regions is kept between ticks. With the self-check on
    // every tick, a chunk that starts ticking in a new region and then stops must never leave a
    // kept sorting that differs from a fresh build.
    public static void keptChunkListsFollowChunkChanges(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        BlockPos far = helper.absolutePos(BlockPos.ZERO).offset(16 * 80, 0, 16 * 8);
        long mismatchesBefore = org.texboobcat.tessellate.region.ChunkTickLists.mismatches();
        long rebuiltBefore = org.texboobcat.tessellate.region.ChunkTickLists.rebuilt();
        org.texboobcat.tessellate.region.ChunkTickLists.checkEveryTick = true;
        helper.startSequence()
            .thenExecute(() -> level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, true))
            .thenWaitUntil(() -> helper.assertTrue(index.regionForChunk(
                    net.minecraft.world.level.ChunkPos.containing(far)) != null,
                "waiting for the far chunk to join a region"))
            .thenIdle(20)
            .thenExecute(() -> level.setChunkForced(far.getX() >> 4, far.getZ() >> 4, false))
            .thenWaitUntil(() -> helper.assertTrue(index.regionForChunk(
                    net.minecraft.world.level.ChunkPos.containing(far)) == null,
                "waiting for the far chunk to leave its region"))
            .thenIdle(20)
            .thenExecute(() -> {
                org.texboobcat.tessellate.region.ChunkTickLists.checkEveryTick = false;
                helper.assertTrue(org.texboobcat.tessellate.region.ChunkTickLists.rebuilt()
                        > rebuiltBefore, "the lists were never rebuilt after a chunk change");
                helper.assertTrue(org.texboobcat.tessellate.region.ChunkTickLists.mismatches()
                        == mismatchesBefore, "a kept chunk-holder sorting differed from a fresh build");
            })
            .thenSucceed();
    }

    // review-mt29: a chunk in only one list counts as a difference while it still ticks, and is
    // ignored once its holder is gone or no longer returns that chunk (C2ME lowering it mid-check).
    public static void realDifferenceIgnoresOnlyStoppedChunks(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunkAt(origin);
        net.minecraft.world.level.ChunkPos pos = chunk.getPos();
        net.minecraft.server.level.ChunkHolder holder =
            ((org.texboobcat.tessellate.mixin.ChunkMapInvoker) level.getChunkSource().chunkMap)
                .tessellate$getVisibleChunks().get(pos.pack());
        helper.assertTrue(holder != null && holder.getTickingChunk() == chunk,
            "the test chunk is not ticking");
        it.unimi.dsi.fastutil.longs.Long2ObjectMap<net.minecraft.server.level.ChunkHolder> visible =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
        visible.put(pos.pack(), holder);
        it.unimi.dsi.fastutil.longs.Long2ObjectMap<net.minecraft.server.level.ChunkHolder> gone =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
        List<net.minecraft.world.level.chunk.LevelChunk> one = List.of(chunk);
        List<net.minecraft.world.level.chunk.LevelChunk> none = List.of();
        helper.assertFalse(org.texboobcat.tessellate.region.SpawnCandidates.realDifference(one, one, visible),
            "equal lists counted as a difference");
        helper.assertTrue(org.texboobcat.tessellate.region.SpawnCandidates.realDifference(one, none, visible),
            "a ticking chunk only in the fast list was not counted");
        helper.assertTrue(org.texboobcat.tessellate.region.SpawnCandidates.realDifference(none, one, visible),
            "a ticking chunk only in vanilla's list was not counted");
        helper.assertFalse(org.texboobcat.tessellate.region.SpawnCandidates.realDifference(one, none, gone),
            "a chunk whose holder is gone was counted");
        helper.assertFalse(org.texboobcat.tessellate.region.SpawnCandidates.realDifference(none, one, gone),
            "a chunk whose holder is gone was counted (vanilla's list)");
        helper.succeed();
    }

    // mt.31: createState skips the spawn-settings lookup for pigs (no biome gives them a spawn
    // cost) and gets the same costs as vanilla: each call is compared first, then skipped.
    public static void spawnStateLookupsMatchVanilla(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Entity> pigs = new ArrayList<>();
        long checksBefore = org.texboobcat.tessellate.region.SpawnCostLookups.checks();
        long differencesBefore = org.texboobcat.tessellate.region.SpawnCostLookups.differences();
        long stoppedBefore = org.texboobcat.tessellate.region.SpawnCostLookups.stoppedLevels();
        long[] skippedBefore = new long[1];
        helper.assertFalse(org.texboobcat.tessellate.region.SpawnCostLookups
                .collectTypesWithCost(level).contains(net.minecraft.world.entity.EntityTypes.PIG),
            "pigs have a spawn cost in some biome");
        helper.assertTrue(org.texboobcat.tessellate.region.SpawnCostLookups
                .collectTypesWithCost(level).contains(net.minecraft.world.entity.EntityTypes.ENDERMAN),
            "endermen have no spawn cost in any biome (soul sand valley gives them one)");
        helper.startSequence()
            .thenExecute(() -> {
                org.texboobcat.tessellate.region.SpawnCostLookups.checkEveryCall = true;
                for (int i = 0; i < 12; i++) {
                    Entity pig = net.minecraft.world.entity.EntityTypes.PIG.create(level,
                        net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                    helper.assertTrue(pig != null, "no pig");
                    BlockPos pos = helper.absolutePos(new BlockPos(1 + i % 4, 1, 1 + i / 4));
                    pig.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                    level.addFreshEntity(pig);
                    pigs.add(pig);
                }
            })
            .thenIdle(20)
            .thenExecute(() -> {
                org.texboobcat.tessellate.region.SpawnCostLookups.checkEveryCall = false;
                skippedBefore[0] = org.texboobcat.tessellate.region.SpawnCostLookups.skipped();
            })
            .thenIdle(20)
            .thenExecute(() -> {
                pigs.forEach(Entity::discard);
                helper.assertTrue(org.texboobcat.tessellate.region.SpawnCostLookups.checks()
                    > checksBefore, "no spawn-state call was compared with vanilla's");
                helper.assertTrue(org.texboobcat.tessellate.region.SpawnCostLookups.differences()
                    == differencesBefore, "a skipped lookup differed from vanilla's spawn cost");
                helper.assertTrue(org.texboobcat.tessellate.region.SpawnCostLookups.stoppedLevels()
                    == stoppedBefore, "a level stopped skipping the spawn-settings lookup");
                helper.assertTrue(org.texboobcat.tessellate.region.SpawnCostLookups.skipped()
                    > skippedBefore[0], "createState never skipped a lookup");
            })
            .thenSucceed();
    }

    // mt.34 (q30): a chunk miss on a worker leaves CrashReport.forThrowable before any report is
    // built, so vanilla's tick guards pass it on without the costly system report.
    public static void chunkMissBuildsNoCrashReport(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        Region region = index.regionForChunk(
            net.minecraft.world.level.ChunkPos.containing(helper.absolutePos(BlockPos.ZERO)));
        helper.assertTrue(region != null, "the test area has no region");
        AtomicReference<Object> outcome = new AtomicReference<>();
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey(), level, index.ownerLookup());
            RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
            Object previous = binding.enterSubject(net.minecraft.world.entity.EntityTypes.PIG);
            try {
                RuntimeException miss = org.texboobcat.tessellate.region.EntityMainThreadRetry
                    .miss(1_000_000, 1_000_000, net.minecraft.world.level.chunk.status.ChunkStatus.FULL);
                outcome.set(net.minecraft.CrashReport.forThrowable(
                    new IllegalStateException("wrapped", miss), "Ticking entity"));
            } catch (Throwable failure) {
                outcome.set(failure);
            } finally {
                binding.exitSubject(previous);
                RegionThreadContext.exit();
            }
        }, () -> { }));
        helper.assertTrue(outcome.get() instanceof
                org.texboobcat.tessellate.region.EntityMainThreadRetry.Miss,
            "a chunk miss on a worker built a crash report: " + outcome.get());
        net.minecraft.CrashReport real = net.minecraft.CrashReport.forThrowable(
            new IllegalStateException("real"), "Ticking entity");
        helper.assertTrue(real != null, "a real failure got no crash report");
        helper.succeed();
    }

    // mt.35: with the region map unchanged, reconcile places a newly added scheduled-tick
    // container in its region's scheduler without a full pass.
    @SuppressWarnings("unchecked")
    public static void newTickContainerJoinsItsRegion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        BlockPos pos = helper.absolutePos(BlockPos.ZERO);
        net.minecraft.world.level.ChunkPos chunkPos = net.minecraft.world.level.ChunkPos.containing(pos);
        Region region = index.regionForChunk(chunkPos);
        helper.assertTrue(region != null, "the test area has no region");
        helper.assertTrue(level.getBlockTicks() instanceof RegionalLevelTicks<?>,
            "block ticks are not regional");
        RegionalLevelTicks<net.minecraft.world.level.block.Block> ticks =
            (RegionalLevelTicks<net.minecraft.world.level.block.Block>) level.getBlockTicks();
        var chunkTicks = (net.minecraft.world.ticks.LevelChunkTicks<net.minecraft.world.level.block.Block>)
            level.getChunkAt(pos).getBlockTicks();
        ticks.reconcile(index);
        long fullBefore = RegionalLevelTicks.fullRehomes();
        long partialBefore = RegionalLevelTicks.partialRehomes();
        ticks.addContainer(chunkPos, chunkTicks);
        helper.assertFalse(ticks.isOwnedBy(chunkPos.pack(), region),
            "a new container should start unowned");
        ticks.reconcile(index);
        helper.assertTrue(ticks.isOwnedBy(chunkPos.pack(), region),
            "the new container was not placed in its region's scheduler");
        helper.assertTrue(RegionalLevelTicks.partialRehomes() == partialBefore + 1
                && RegionalLevelTicks.fullRehomes() == fullBefore,
            "placing one new container took a full pass");
        ticks.reconcile(index);
        helper.assertTrue(RegionalLevelTicks.partialRehomes() == partialBefore + 1,
            "reconcile ran a pass with nothing new");
        helper.succeed();
    }

    private static void assertForeignSearchStops(GameTestHelper helper, ServerLevel level,
            LevelRegionIndex index, Region near, net.minecraft.world.phys.AABB box) {
        java.util.concurrent.atomic.AtomicReference<Throwable> withSubject =
            new java.util.concurrent.atomic.AtomicReference<>();
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(near, index.levelKey(), level, index.ownerLookup());
            RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
            Object previous = binding.enterSubject(net.minecraft.world.entity.EntityTypes.PIG);
            try {
                level.getEntities((Entity) null, box, e -> true);
            } catch (Throwable failure) {
                withSubject.set(failure);
            } finally {
                binding.exitSubject(previous);
                RegionThreadContext.exit();
            }
        }, () -> { }));
        if (Config.perTypeFallback) {
            helper.assertTrue(withSubject.get() instanceof
                    org.texboobcat.tessellate.region.EntityMainThreadRetry.Miss,
                "a worker's search into another region's cell did not stop for a rerun: "
                    + withSubject.get());
        }
    }

    @SuppressWarnings("PMD.NcssCount")
    public static void mainThreadBoundaryHandoffs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        BlockPos start = helper.absolutePos(BlockPos.ZERO).above(2);
        helper.assertTrue(index != null, "test level has no region index");
        index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(start));
        Region region = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(start));
        helper.assertTrue(region != null, "test chunk has no region owner");

        Entity entity = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(entity != null, "could not create boundary-test entity");
        entity.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        level.addFreshEntity(entity);

        Entity spawned = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(spawned != null, "could not create worker-spawned entity");
        spawned.setPos(start.getX() + 1.5, start.getY(), start.getZ() + 0.5);

        double targetX = entity.getX() + 2.0;
        String source = MainThreadBoundaries.source(index.levelKey(), region.id());
        MainThreadBoundaries.Snapshot before = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.TELEPORT_DIMENSION);
        Runnable teleport = () -> {
            RegionThreadContext.enter(region, index.levelKey());
            try {
                entity.teleportTo(targetX, entity.getY(), entity.getZ());
            } finally {
                RegionThreadContext.exit();
            }
        };
        Runnable spawn = () -> level.addFreshEntity(spawned);
        RegionWorkers.runAllAndWait(List.of(teleport, spawn));

        helper.assertTrue(entity.getX() != targetX,
            "worker teleport became visible before its main-thread commit");
        helper.assertTrue(level.getEntity(spawned.getUUID()) == null,
            "worker entity insertion became visible before its main-thread commit");
        RegionTracker.quiesceAndDrain();
        MainThreadBoundaries.Snapshot after = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.TELEPORT_DIMENSION);
        helper.assertTrue(entity.getX() == targetX,
            "main-thread barrier did not replay the worker teleport");
        helper.assertTrue(level.getEntity(spawned.getUUID()) == spawned,
            "main-thread barrier did not replay the worker entity insertion");
        helper.assertTrue(after.queued() == before.queued() + 1
                && after.replayed() == before.replayed() + 1
                && after.pending() == before.pending() && after.balanced(),
            "teleport boundary did not balance exactly: " + after);
        helper.assertTrue(source.equals(after.lastSource()),
            "teleport boundary lost its source region: " + after.lastSource());

        int remoteChunkX = (start.getX() >> 4) + 512;
        int remoteChunkZ = start.getZ() >> 4;
        BlockPos outputPos = new BlockPos((remoteChunkX << 4) + 14, start.getY(),
            (remoteChunkZ << 4) + 8);
        level.getChunkAt(outputPos).setBlockState(outputPos.east(),
            Blocks.STONE.defaultBlockState(), 0);
        helper.assertTrue(!level.hasChunkAt(outputPos.east(2)),
            "output-signal regression setup loaded the adjacent chunk");
        long unavailableBefore = RegionTracker.unavailableChunks();
        RegionWorkers.runAllAndWait(List.of(
            () -> level.updateNeighbourForOutputSignal(outputPos, Blocks.STONE), () -> { }));
        helper.assertTrue(RegionTracker.unavailableChunks() == unavailableBefore,
            "output-signal check requested its unloaded adjacent chunk");
        assertPendingOutputSignalChunk(helper, level, outputPos, unavailableBefore);
        RegionWorkers.runAllAndWait(List.of(() -> level.getChunk(
            remoteChunkX + 1, remoteChunkZ, ChunkStatus.FULL, false), () -> { }));
        helper.assertTrue(RegionTracker.unavailableChunks() == unavailableBefore
                && RegionTracker.parallelAllowed(),
            "a non-loading chunk probe degraded region ticking");

        assertWorkerChunkFuture(helper, level, start);
        // Leases only matter in async mode: in wait-for-all-regions mode the main thread never
        // runs while a region is ticking, so there is no owner to wait for.
        if (Config.asyncRegionLoops) {
            assertChunkPacketWaitsForOwner(helper, level, start, index, region);
            assertNavigationWaitsForOwner(helper, level, start, index, region);
        }

        MainThreadBoundaries.Snapshot sectionBefore = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE);
        double targetY = entity.getY() + 16.0;
        Runnable sectionMove = () -> {
            RegionThreadContext.enter(region, index.levelKey());
            try {
                entity.setPos(entity.getX(), targetY, entity.getZ());
            } finally {
                RegionThreadContext.exit();
            }
        };
        RegionWorkers.runAllAndWait(List.of(sectionMove, () -> { }));
        MainThreadBoundaries.Snapshot sectionQueued = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE);
        // The exact number of lifecycle callbacks this move raises differs between async and
        // wait-for-all-regions mode (two and one in CI). What matters is that every one raised on
        // the worker waited for the main thread and was replayed there exactly once.
        long sectionEvents = sectionQueued.queued() - sectionBefore.queued();
        helper.assertTrue(sectionEvents >= 1
                && sectionQueued.replayed() == sectionBefore.replayed()
                && sectionQueued.pending() == sectionBefore.pending() + sectionEvents,
            "entity section event escaped its worker boundary: before " + sectionBefore
                + ", after " + sectionQueued);
        RegionTracker.quiesceAndDrain();
        MainThreadBoundaries.Snapshot sectionAfter = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE);
        helper.assertTrue(sectionAfter.queued() == sectionQueued.queued()
                && sectionAfter.replayed() == sectionBefore.replayed() + sectionEvents
                && sectionAfter.pending() == sectionBefore.pending()
                && sectionAfter.balanced(),
            "entity section event was not replayed exactly once on main: " + sectionAfter);
        entity.discard();
        spawned.discard();
        helper.succeed();
    }

    private static void assertPendingOutputSignalChunk(GameTestHelper helper, ServerLevel level,
                                                      BlockPos outputPos, long unavailableBefore) {
        var source = level.getChunkSource();
        var pending = net.minecraft.world.level.ChunkPos.containing(outputPos.east(2));
        source.addTicketWithRadius(net.minecraft.server.level.TicketType.UNKNOWN, pending, 0);
        try {
            source.getChunk(pending.x(), pending.z(), ChunkStatus.FULL, true);
            var holder = ((org.texboobcat.tessellate.mixin.ChunkMapInvoker) source.chunkMap)
                .tessellate$getVisibleChunkIfPresent(pending.pack());
            helper.assertTrue(holder != null, "pending chunk has no holder");
            var statusField = net.minecraft.server.level.GenerationChunkHolder.class
                .getDeclaredField("highestAllowedStatus");
            statusField.setAccessible(true);
            Object previousStatus = statusField.get(holder);
            try {
                // Keep the ticket, but pin availability below FULL for the worker probe.
                // Relying on background generation to remain incomplete is a timing race.
                statusField.set(holder, ChunkStatus.LIGHT);
                helper.assertTrue(level.hasChunkAt(outputPos.east(2)), "pending chunk has no ticket");
                RegionWorkers.runAllAndWait(List.of(() -> {
                    helper.assertTrue(source.getChunk(pending.x(), pending.z(), ChunkStatus.FULL, false) == null,
                        "pinned fixture unexpectedly exposed a FULL chunk");
                    level.updateNeighbourForOutputSignal(outputPos, Blocks.STONE);
                    level.updateNeighbourForOutputSignal(outputPos.east(), Blocks.STONE);
                }, () -> { }));
                helper.assertTrue(RegionTracker.unavailableChunks() == unavailableBefore,
                    "a comparator read tried to load a ticketed but unavailable chunk");
            } finally {
                statusField.set(holder, previousStatus);
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("could not pin the pending chunk holder", failure);
        } finally {
            source.removeTicketWithRadius(net.minecraft.server.level.TicketType.UNKNOWN, pending, 0);
        }
    }

    private static void assertChunkPacketWaitsForOwner(GameTestHelper helper, ServerLevel level,
            BlockPos pos, LevelRegionIndex index, Region region) {
        var chunk = level.getChunkAt(pos);
        new net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData(chunk);
        var state = index.stateFor(region);
        helper.assertTrue(state.tryClaim(), "could not claim packet-test owner");
        var release = java.util.concurrent.CompletableFuture.runAsync(state::release,
            java.util.concurrent.CompletableFuture.delayedExecutor(200, TimeUnit.MILLISECONDS));
        try {
            new net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData(chunk);
            helper.assertTrue(!state.isInFlight(), "chunk packet read its owner while it was still ticking");
        } finally {
            release.join();
            state.release();
        }
    }

    private static void assertNavigationWaitsForOwner(GameTestHelper helper, ServerLevel level,
            BlockPos pos, LevelRegionIndex index, Region region) {
        Mob probe = net.minecraft.world.entity.EntityTypes.ZOMBIE.create(
            level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(probe != null, "could not create navigation lease probe");
        probe.setNoAi(true);
        probe.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        helper.assertTrue(level.addFreshEntity(probe), "could not insert navigation lease probe");
        try {
            var state = index.stateFor(region);
            assertNavigationLease(helper, state,
                () -> probe.getNavigation().createPath(pos.east(), 0));
            assertNavigationLease(helper, state, probe.getNavigation()::recomputePath);
        } finally {
            probe.discard();
        }
    }

    private static void assertNavigationLease(GameTestHelper helper,
            org.texboobcat.tessellate.region.RegionTickState state, Runnable navigation) {
        helper.assertTrue(state.tryClaim(), "could not claim navigation-test owner");
        var release = java.util.concurrent.CompletableFuture.runAsync(state::release,
            java.util.concurrent.CompletableFuture.delayedExecutor(200, TimeUnit.MILLISECONDS));
        try {
            navigation.run();
            helper.assertTrue(!state.isInFlight(),
                "main-thread navigation touched a mob while its owner was still ticking");
        } finally {
            release.join();
            state.release();
        }
    }

    private static void assertWorkerChunkFuture(GameTestHelper helper, ServerLevel level,
                                                BlockPos loadedPos) {
        AtomicBoolean completed = new AtomicBoolean();
        AtomicBoolean succeeded = new AtomicBoolean();
        RegionWorkers.runAllAndWait(List.of(() -> {
            var future = level.getChunkSource().getChunkFuture(
                loadedPos.getX() >> 4, loadedPos.getZ() >> 4, ChunkStatus.FULL, true);
            completed.set(future.isDone());
            if (future.isDone()) {
                future.join().ifSuccess(ignored -> succeeded.set(true));
            }
        }, () -> { }));
        helper.assertTrue(completed.get() && succeeded.get(),
            "a worker chunk future escaped to the main-thread distance manager");
    }

    public static void compatibilityApiRunsOnLiveOwners(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        BlockPos regionPos = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockPos mainPos = regionPos.east();
        BlockPos beaconPos = regionPos.south();
        helper.assertTrue(index != null, "test level has no region index");
        // A freshly placed test chunk joins a region when the next topology update runs,
        // which is not always before the test's first tick.
        Region[] owner = new Region[1];

        AtomicBoolean regionExecuted = new AtomicBoolean();
        AtomicBoolean regionOwned = new AtomicBoolean();
        AtomicBoolean mainExecuted = new AtomicBoolean();
        AtomicBoolean mainThread = new AtomicBoolean();
        AtomicBoolean entityExecuted = new AtomicBoolean();
        AtomicBoolean entityMainThread = new AtomicBoolean();
        MainThreadBoundaries.Snapshot[] blockEntityBefore = new MainThreadBoundaries.Snapshot[1];
        Entity[] probeRef = new Entity[1];

        helper.startSequence()
            .thenWaitUntil(() -> {
                // The probe entity ticks only in an entity-ticking chunk. The test's own chunk
                // sometimes has no ticket of its own (level 32 from a neighbour, block ticking
                // only), so force it. GameTestRunner unforces every forced chunk when the batch
                // ends; unforcing it here could take the ticket from a neighbouring test.
                level.setChunkForced(regionPos.getX() >> 4, regionPos.getZ() >> 4, true);
                helper.assertTrue(level.isPositionEntityTicking(regionPos),
                    "waiting for the test chunk to become entity-ticking");
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(regionPos));
                owner[0] = index.regionForChunk(
                    net.minecraft.world.level.ChunkPos.containing(regionPos));
                helper.assertTrue(owner[0] != null, "test chunk has no region owner");
            })
            .thenExecute(() -> TessellateApi.executeOnRegion(level, regionPos, () -> {
                regionOwned.set(TessellateApi.isRegionThread()
                    && TessellateApi.ownsCurrentRegion(level, regionPos));
                level.setBlockAndUpdate(regionPos, Blocks.EMERALD_BLOCK.defaultBlockState());
                regionExecuted.set(true);
            }))
            .thenExecuteAfter(5, () -> {
                Region region = owner[0];
                helper.assertTrue(regionExecuted.get() && regionOwned.get(),
                    "executeOnRegion ran without the target ownership scope");
                helper.assertTrue(level.getBlockState(regionPos).is(Blocks.EMERALD_BLOCK),
                    "executeOnRegion did not apply its world mutation");

                Runnable queueMain = () -> {
                    RegionThreadContext.enter(region, index.levelKey());
                    try {
                        TessellateApi.executeOnMainThread(level, mainPos, () -> {
                            mainThread.set(level.getServer().isSameThread());
                            level.setBlockAndUpdate(mainPos, Blocks.GOLD_BLOCK.defaultBlockState());
                            mainExecuted.set(true);
                        });
                    } finally {
                        RegionThreadContext.exit();
                    }
                };
                RegionWorkers.runAllAndWait(List.of(queueMain, () -> { }));
                helper.assertTrue(!mainExecuted.get(),
                    "executeOnMainThread ran synchronously on a worker");
                RegionTracker.quiesceAndDrain();
                helper.assertTrue(mainExecuted.get() && mainThread.get(),
                    "positional main-thread work did not replay on the server thread");
                helper.assertTrue(level.getBlockState(mainPos).is(Blocks.GOLD_BLOCK),
                    "positional main-thread work did not apply its world mutation");

                blockEntityBefore[0] = MainThreadBoundaries.snapshot(
                    MainThreadBoundaries.Boundary.MOD_COMPATIBILITY);
                TessellateApi.registerMainThreadBlockEntity(net.minecraft.world.level.block.entity.BlockEntityTypes.BEACON);
                level.setBlockAndUpdate(beaconPos, Blocks.BEACON.defaultBlockState());
            })
            .thenExecuteAfter(10, () -> {
                MainThreadBoundaries.Snapshot current = MainThreadBoundaries.snapshot(
                    MainThreadBoundaries.Boundary.MOD_COMPATIBILITY);
                // In wait-for-all-regions mode a lone region runs on the server thread itself
                // (RegionWorkers.runAllAndWait skips the pool for one task), so the beacon is
                // already on the main thread and has no boundary to cross.
                helper.assertTrue(!Config.asyncRegionLoops
                        || current.queued() > blockEntityBefore[0].queued()
                        && current.replayed() > blockEntityBefore[0].replayed(),
                    "registered beacon ticker did not cross the compatibility boundary");
            })
            .thenExecute(() -> {
                level.removeBlock(beaconPos, false);
                TessellateApi.registerMainThreadEntity(net.minecraft.world.entity.EntityTypes.MARKER);
                Entity probe = new Entity(net.minecraft.world.entity.EntityTypes.MARKER, level) {
                    @Override
                    public boolean hurtServer(ServerLevel serverLevel, net.minecraft.world.damagesource.DamageSource source, float amount) {
                        return false;
                    }
                    @Override
                    protected void defineSynchedData(SynchedEntityData.Builder builder) {
                    }

                    @Override
                    protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
                    }

                    @Override
                    protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
                    }

                    @Override
                    public void tick() {
                        entityMainThread.set(level.getServer().isSameThread());
                        entityExecuted.set(true);
                        discard();
                    }
                };
                probe.setPos(regionPos.getX() + 0.5, regionPos.getY() + 1.0,
                    regionPos.getZ() + 0.5);
                probeRef[0] = probe;
                helper.assertTrue(level.addFreshEntity(probe),
                    "could not add compatibility API entity probe");
            })
            // A loaded CI runner can throttle the region for a few ticks, so wait for the first
            // tick instead of expecting it within a fixed number of ticks.
            .thenWaitUntil(() -> helper.assertTrue(entityExecuted.get(),
                "registered entity has not ticked yet: " + probeState(level, index, probeRef[0])))
            .thenExecute(() -> helper.assertTrue(entityMainThread.get(),
                "registered entity did not tick on the server thread"))
            .thenSucceed();
    }

    @SuppressWarnings({"removal", "PMD.CognitiveComplexity"})
    public static void regionalChunkTicksAndNaturalSpawning(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerLevel level = helper.getLevel();
        BlockPos cropPos = helper.absolutePos(BlockPos.ZERO).above();
        BlockPos[] cropPositions = {cropPos, cropPos.offset(2048, 0, 0)};
        ServerPlayer[] players = {
            mockPlayerFactory.apply(level, "test-mock-player-a"),
            mockPlayerFactory.apply(level, "test-mock-player-b")
        };
        for (int i = 0; i < players.length; i++) {
            BlockPos position = cropPositions[i];
            players[i].teleportTo(level, position.getX() + 0.5, position.getY() + 2.0,
                position.getZ() + 0.5, Set.of(), 0.0F, 0.0F, false);
            level.getChunkSource().move(players[i]);
        }

        var randomTicks = GameRules.RANDOM_TICK_SPEED;
        var mobSpawning = GameRules.SPAWN_MOBS;
        int oldRandomTicks = level.getGameRules().get(randomTicks);
        boolean oldMobSpawning = level.getGameRules().get(mobSpawning);
        long oldDayTime = level.getOverworldClockTime();
        PhaseStats.Snapshot spawningBefore = PhaseStats.snapshot(
            PhaseStats.Phase.NATURAL_SPAWNING);
        ParallelNaturalSpawner.Stats reservationsBefore = ParallelNaturalSpawner.stats();
        int[] topologyStage = {0};
        long[] topologyVersion = {-1L};

        level.getGameRules().set(randomTicks, 3000, level.getServer());
        level.getGameRules().set(mobSpawning, true, level.getServer());
        // 26.3 caches the monster-spawn flag separately; NeoForge starts tests with mobs disabled.
        level.getServer().updateMobSpawningFlags();
        level.clockManager().setTotalTicks(level.registryAccess().getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), 18000L);
        for (BlockPos position : cropPositions) {
            level.setBlockAndUpdate(position.below(), Blocks.FARMLAND.defaultBlockState()
                .setValue(FarmlandBlock.MOISTURE, FarmlandBlock.MAX_MOISTURE));
            level.setBlockAndUpdate(position, Blocks.WHEAT.defaultBlockState());
            level.setBlockAndUpdate(position.east(), Blocks.GLOWSTONE.defaultBlockState());
        }

        helper.succeedWhen(() -> {
            LevelRegionIndex index = RegionTracker.index(level);
            helper.assertTrue(index != null, "test level has no region index");

            if (topologyStage[0] == 1) {
                Region first = index.regionForChunk(players[0].chunkPosition());
                Region second = index.regionForChunk(players[1].chunkPosition());
                helper.assertTrue(first != null && first == second,
                    "player regions did not merge after moving together");
                // Vanilla's player ticket tracker forgets the tickets of a player who returns to
                // an area before its background thread has removed the old ones (reproduced on
                // vanilla 26.3 without this mod). Wait for that removal before moving back.
                helper.assertTrue(!hasPlayerLoadingTicket(level, cropPositions[1]),
                    "waiting for vanilla to drop player b's old chunk tickets");
                players[1].teleportTo(level, cropPositions[1].getX() + 0.5,
                    cropPositions[1].getY() + 2.0, cropPositions[1].getZ() + 0.5,
                    Set.of(), 0.0F, 0.0F, false);
                level.getChunkSource().move(players[1]);
                // While merged, the two players shared one region with a two-player mob cap, so
                // more than one player's worth of monsters may stand here. Clear them, so the
                // check after the split sees only what one player's cap allows.
                level.getEntitiesOfClass(Monster.class,
                    new AABB(cropPositions[0]).inflate(256.0, 128.0, 256.0)).forEach(Monster::discard);
                topologyStage[0] = 2;
                helper.fail("merged topology passed; waiting for the split and reload");
            }

            Region first = index.regionForChunk(players[0].chunkPosition());
            Region second = index.regionForChunk(players[1].chunkPosition());
            helper.assertTrue(first != null && second != null && first != second,
                splitFailure(level, index, players, first, second, topologyStage[0]));
            for (int currentLocation = 0; currentLocation < cropPositions.length;
                 currentLocation++) {
                BlockPos activeCrop = cropPositions[currentLocation];
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(
                    activeCrop.getX() >> 4, activeCrop.getZ() >> 4));
                var monsters = level.getEntitiesOfClass(Monster.class,
                    new AABB(activeCrop).inflate(128.0, 64.0, 128.0));
                helper.assertTrue(!monsters.isEmpty(),
                    "regional natural spawning produced no hostile mob in region "
                        + currentLocation + "; difficulty=" + level.getDifficulty()
                        + ", time=" + level.getOverworldClockTime()
                        + ", spawning=" + PhaseStats.snapshot(PhaseStats.Phase.NATURAL_SPAWNING)
                        + ", reservations=" + ParallelNaturalSpawner.stats());
                // Count what vanilla's per-player cap counts: non-persistent monsters whose
                // chunk centre is within 128 blocks of the player. The square above also holds
                // monsters at the edge that the cap does not count (review-mt20 part 4).
                ServerPlayer capPlayer = players[currentLocation];
                long capped = monsters.stream().filter(monster -> !monster.isPersistenceRequired()
                        && !monster.requiresCustomPersistence()
                        && chunkCentreWithin128(monster, capPlayer)).count();
                helper.assertTrue(capped <= 70,
                    "regional hostile mob cap exceeded vanilla's one-player limit in region "
                        + currentLocation + ": " + capped + " counted, " + monsters.size()
                        + " in the box (stage " + topologyStage[0]
                        + ", persistent " + monsters.stream().filter(
                            monster -> monster.isPersistenceRequired()
                                || monster.requiresCustomPersistence()).count()
                        + ", reservations " + ParallelNaturalSpawner.stats() + ")");
                if (topologyStage[0] == 0) {
                    monsters.forEach(Monster::discard);
                }
            }

            if (topologyStage[0] == 0) {
                topologyVersion[0] = index.topologyVersion();
                BlockPos together = cropPositions[0].offset(32, 0, 0);
                players[1].teleportTo(level, together.getX() + 0.5, together.getY() + 2.0,
                    together.getZ() + 0.5, Set.of(), 0.0F, 0.0F, false);
                level.getChunkSource().move(players[1]);
                topologyStage[0] = 1;
                helper.fail("initial caps passed; waiting for the topology merge");
            }
            helper.assertTrue(index.topologyVersion() > topologyVersion[0],
                "player movement did not exercise region topology changes");

            helper.assertTrue(RegionTracker.violations().total() == 0,
                "regional chunk tick raised an ownership violation");
            helper.assertTrue(RegionTracker.parallelAllowed(),
                "regional chunk tick degraded to serial execution");
            PhaseStats.Snapshot chunkStats = PhaseStats.snapshot(PhaseStats.Phase.CHUNK_TICKS);
            helper.assertTrue(chunkStats.workerCalls() > 0,
                "regional chunk ticks were not observed on workers");
            PhaseStats.Snapshot spawning = PhaseStats.snapshot(
                PhaseStats.Phase.NATURAL_SPAWNING);
            ParallelNaturalSpawner.Stats reservations = ParallelNaturalSpawner.stats();
            if (Config.parallelNaturalSpawning) {
                helper.assertTrue(spawning.workerCalls() > spawningBefore.workerCalls(),
                    "natural spawning was not observed on workers: " + spawning);
                helper.assertTrue(spawning.maxConcurrent() >= 2,
                    "natural spawning remained serialized: " + spawning);
                helper.assertTrue(reservations.committed() + reservations.rolledBack()
                        == reservations.reserved() && reservations.outstanding() == 0,
                    "natural-spawn reservation leaked: " + reservations);
                helper.assertTrue(
                    reservations.capViolations() == reservationsBefore.capViolations(),
                    "natural-spawn cap invariant failed: " + reservations);
                helper.assertTrue(reservations.failures() == reservationsBefore.failures(),
                    "parallel natural spawning reported a failure: " + reservations);
                helper.assertTrue(ParallelNaturalSpawner.parallelAllowed(),
                    "natural spawning fell back to serial: "
                        + ParallelNaturalSpawner.degradeReason());
            } else {
                helper.assertTrue(spawning.mainCalls() > spawningBefore.mainCalls()
                        && spawning.workerCalls() == spawningBefore.workerCalls(),
                    "natural-spawn rollback did not stay on main: " + spawning);
                helper.assertTrue(reservations.reserved() == reservationsBefore.reserved(),
                    "serial rollback unexpectedly used reservations: " + reservations);
            }

            level.getGameRules().set(randomTicks, oldRandomTicks, level.getServer());
            level.getGameRules().set(mobSpawning, oldMobSpawning, level.getServer());
            level.getServer().updateMobSpawningFlags();
            level.clockManager().setTotalTicks(level.registryAccess().getOrThrow(net.minecraft.world.clock.WorldClocks.OVERWORLD), oldDayTime);
            for (ServerPlayer player : players) {
                level.getServer().getPlayerList().remove(player);
            }
        });
    }

    private static boolean hasPlayerLoadingTicket(ServerLevel level, BlockPos pos) {
        net.minecraft.world.level.TicketStorage tickets =
            ((org.texboobcat.tessellate.mixin.ChunkMapInvoker) level.getChunkSource().chunkMap)
                .tessellate$getTicketStorage();
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        int radius = level.getServer().getPlayerList().getViewDistance() + 1;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                long chunk = net.minecraft.world.level.ChunkPos.pack(cx + dx, cz + dz);
                if (tickets.getTickets(chunk).stream().anyMatch(ticket ->
                        ticket.getType() == net.minecraft.server.level.TicketType.PLAYER_LOADING)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String probeState(ServerLevel level, LevelRegionIndex index, Entity probe) {
        if (probe == null) {
            return "the probe was never added";
        }
        Region region = index.regionForChunk(probe.chunkPosition());
        return "removed=" + probe.isRemoved() + ", inLevel=" + (level.getEntity(probe.getId()) == probe)
            + ", region=" + regionId(region)
            + ", entityTicking=" + level.isPositionEntityTicking(probe.blockPosition())
            + ", ownerless=" + ownerless(index.orphanMembers())
            + ", " + chunkLoadState(level, probe.chunkPosition().pack());
    }

    private static void assertMovedSpawnIsKept(GameTestHelper helper, ServerLevel level, BlockPos start,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        // A naturally spawned mob that moves between its reservation and its spawn is kept, and
        // natural spawning stays multithreaded (review-mt19 R2).
        ParallelNaturalSpawner.Stats spawnBefore = ParallelNaturalSpawner.stats();
        net.minecraft.world.entity.monster.zombie.Zombie spawned =
            net.minecraft.world.entity.EntityTypes.ZOMBIE.create(level,
                net.minecraft.world.entity.EntitySpawnReason.NATURAL);
        helper.assertTrue(spawned != null, "could not create a zombie");
        spawned.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        // Natural spawning admits a mob only near a player.
        ServerPlayer watcher = mockPlayerFactory.apply(level, "test-mock-spawn-watcher");
        watcher.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(),
            0.0F, 0.0F, false);
        ParallelNaturalSpawner.State spawnState = new ParallelNaturalSpawner.State(level, 289,
            it.unimi.dsi.fastutil.objects.Object2IntMaps.emptyMap(), List.of(),
            chunk -> level.getChunkSource().getChunkNow(
                net.minecraft.world.level.ChunkPos.getX(chunk),
                net.minecraft.world.level.ChunkPos.getZ(chunk)));
        AtomicBoolean reserved = new AtomicBoolean();
        ParallelNaturalSpawner.run(spawnState, () -> {
            reserved.set(ParallelNaturalSpawner.reserve(spawned));
            if (reserved.get()) {
                spawned.setPos(spawned.getX() + 3.0, spawned.getY(), spawned.getZ());
                ParallelNaturalSpawner.afterSpawn(spawned, () -> { });
            }
        });
        helper.assertTrue(reserved.get(), "the test spawn was not admitted: "
            + ParallelNaturalSpawner.stats());
        helper.assertTrue(ParallelNaturalSpawner.parallelAllowed(),
            "a mob that moved before its spawn ended parallel natural spawning: "
                + ParallelNaturalSpawner.degradeReason());
        helper.assertTrue(ParallelNaturalSpawner.stats().committed() == spawnBefore.committed() + 1,
            "a mob that moved before its spawn was not committed");
        RegionTracker.quiesceAndDrain();
        ParallelNaturalSpawner.resetMoveLog();
        spawned.discard();
        level.getServer().getPlayerList().remove(watcher);
    }

    private static void assertPlayersAreNeverSliced(GameTestHelper helper, ServerLevel level, BlockPos start,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        // A throttled region never slices a player or what the player rides (S11).
        ServerPlayer rower = mockPlayerFactory.apply(level, "test-mock-rower");
        Entity boat = net.minecraft.world.entity.EntityTypes.OAK_BOAT.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        Entity sliced = net.minecraft.world.entity.EntityTypes.PIG.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(boat != null && sliced != null, "could not create a boat and a pig");
        boat.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 4.5);
        level.addFreshEntity(boat);
        rower.teleportTo(level, boat.getX(), boat.getY(), boat.getZ(), Set.of(), 0.0F, 0.0F,
            false);
        helper.assertTrue(rower.startRiding(boat), "the player could not ride the boat");
        int pigSlices = 0;
        for (int slice = 0; slice < 4; slice++) {
            helper.assertTrue(org.texboobcat.tessellate.region.ThrottleSlices.ticks(rower, 4, slice),
                "a throttled region skipped a player on slice " + slice);
            helper.assertTrue(org.texboobcat.tessellate.region.ThrottleSlices.ticks(boat, 4, slice),
                "a throttled region skipped a player's boat on slice " + slice);
            pigSlices += org.texboobcat.tessellate.region.ThrottleSlices.ticks(sliced, 4, slice)
                ? 1 : 0;
        }
        helper.assertTrue(pigSlices == 1,
            "a pig ticked on " + pigSlices + " of 4 slices of a throttled region");
        rower.stopRiding();
        boat.discard();
        level.getServer().getPlayerList().remove(rower);
    }

    private static void assertZombieKillConverts(GameTestHelper helper, ServerLevel level,
            BlockPos start, java.util.function.Function<Runnable, Runnable> bound) {
        // A zombie that kills an unemployed villager on a worker still leaves a zombie villager.
        net.minecraft.world.Difficulty difficulty = level.getDifficulty();
        level.getServer().setDifficulty(net.minecraft.world.Difficulty.HARD, true);
        try {
            BlockPos killAt = start.above(3);
            net.minecraft.world.entity.npc.villager.Villager victim =
                net.minecraft.world.entity.EntityTypes.VILLAGER.create(level,
                    net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            net.minecraft.world.entity.monster.zombie.Zombie zombie =
                net.minecraft.world.entity.EntityTypes.ZOMBIE.create(level,
                    net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            helper.assertTrue(victim != null && zombie != null,
                "could not create a villager and a zombie");
            victim.setPos(killAt.getX() + 0.5, killAt.getY(), killAt.getZ() + 0.5);
            zombie.setPos(victim.getX(), victim.getY(), victim.getZ());
            level.addFreshEntity(victim);
            level.addFreshEntity(zombie);
            RegionWorkers.runAllAndWait(List.of(bound.apply(
                () -> org.texboobcat.tessellate.region.CompatibilityTicks.tickEntity(zombie,
                    e -> victim.hurtServer(level, level.damageSources().mobAttack(zombie),
                        1000.0F))), () -> { }));
            RegionTracker.quiesceAndDrain();
            List<net.minecraft.world.entity.monster.zombie.ZombieVillager> converted =
                level.getEntitiesOfClass(
                    net.minecraft.world.entity.monster.zombie.ZombieVillager.class,
                    new AABB(killAt).inflate(3.0));
            helper.assertTrue(!converted.isEmpty(),
                "a zombie's kill on a worker left no zombie villager");
            converted.forEach(Entity::discard);
            zombie.discard();
        } finally {
            level.getServer().setDifficulty(difficulty, true);
        }
    }

    // An advancement trigger for a player in another level waits for the main thread; one for a
    // player in the worker's own region runs at once (S12 change 1).
    private static void assertOtherLevelCriteriaWait(GameTestHelper helper, ServerLevel level,
            BlockPos start, Region region, LevelRegionIndex index,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerLevel nether = level.getServer().getLevel(net.minecraft.world.level.Level.NETHER);
        if (nether == null) {
            return;
        }
        ServerPlayer here = mockPlayerFactory.apply(level, "test-mock-criteria-here");
        here.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(),
            0.0F, 0.0F, false);
        ServerPlayer away = mockPlayerFactory.apply(nether, "test-mock-criteria-away");
        MainThreadBoundaries.Snapshot before = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.CROSS_REGION_WRITES);
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey(), level, index.ownerLookup());
            try {
                ((org.texboobcat.tessellate.mixin.SimpleCriterionTriggerInvoker)
                    net.minecraft.advancements.triggers.CriteriaTriggers.LOCATION)
                    .tessellate$trigger(here, instance -> true);
            } finally {
                RegionThreadContext.exit();
            }
        }, () -> { }));
        MainThreadBoundaries.Snapshot afterHere = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.CROSS_REGION_WRITES);
        helper.assertTrue(afterHere.queued() == before.queued(),
            "a trigger for the worker's own player was queued");
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey(), level, index.ownerLookup());
            try {
                ((org.texboobcat.tessellate.mixin.SimpleCriterionTriggerInvoker)
                    net.minecraft.advancements.triggers.CriteriaTriggers.LOCATION)
                    .tessellate$trigger(away, instance -> true);
            } finally {
                RegionThreadContext.exit();
            }
        }, () -> { }));
        MainThreadBoundaries.Snapshot afterAway = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.CROSS_REGION_WRITES);
        helper.assertTrue(afterAway.queued() == afterHere.queued() + 1,
            "a trigger for a player in another level was not queued for the main thread");
        // The same level, but outside the worker's region: also queued (the other branch of S12).
        BlockPos farPos = start.offset(16 * 640, 0, 16 * 64);
        level.getChunkAt(farPos);
        ServerPlayer far = mockPlayerFactory.apply(level, "test-mock-criteria-far");
        far.teleportTo(level, farPos.getX() + 0.5, farPos.getY(), farPos.getZ() + 0.5, Set.of(),
            0.0F, 0.0F, false);
        helper.assertTrue(!region.ownsChunk(farPos.getX() >> 4, farPos.getZ() >> 4),
            "the far player's chunk belongs to the worker's region");
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey(), level, index.ownerLookup());
            try {
                ((org.texboobcat.tessellate.mixin.SimpleCriterionTriggerInvoker)
                    net.minecraft.advancements.triggers.CriteriaTriggers.LOCATION)
                    .tessellate$trigger(far, instance -> true);
            } finally {
                RegionThreadContext.exit();
            }
        }, () -> { }));
        helper.assertTrue(MainThreadBoundaries.snapshot(
                MainThreadBoundaries.Boundary.CROSS_REGION_WRITES).queued() == afterAway.queued() + 1,
            "a trigger for a player in another region of the same level was not queued");
        RegionTracker.quiesceAndDrain();
        level.getServer().getPlayerList().remove(here);
        level.getServer().getPlayerList().remove(away);
    }

    // Two dispensers on two workers share one behaviour object; each keeps its own success
    // flag (S15).
    private static void assertDispenserSuccessPerWorker(GameTestHelper helper) {
        net.minecraft.core.dispenser.OptionalDispenseItemBehavior behaviour =
            new net.minecraft.core.dispenser.OptionalDispenseItemBehavior() { };
        CountDownLatch bothSet = new CountDownLatch(2);
        AtomicBoolean firstSaw = new AtomicBoolean(true);
        AtomicBoolean secondSaw = new AtomicBoolean(false);
        RegionWorkers.runAllAndWait(List.of(
            () -> {
                behaviour.setSuccess(false);
                awaitQuietly(bothSet);
                firstSaw.set(behaviour.isSuccess());
            },
            () -> {
                behaviour.setSuccess(true);
                awaitQuietly(bothSet);
                secondSaw.set(behaviour.isSuccess());
            }));
        helper.assertTrue(!firstSaw.get() && secondSaw.get(),
            "two workers' dispenser results overwrote each other: first saw " + firstSaw.get()
                + ", second saw " + secondSaw.get());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        latch.countDown();
        try {
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean chunkCentreWithin128(Entity entity, ServerPlayer player) {
        net.minecraft.world.level.ChunkPos chunk = entity.chunkPosition();
        double dx = chunk.getMinBlockX() + 8.0 - player.getX();
        double dz = chunk.getMinBlockZ() + 8.0 - player.getZ();
        return dx * dx + dz * dz < 128.0 * 128.0;
    }

    // The parallel spawner's snapshot built from vanilla's (P1) holds the same charges and counts
    // as one built by going through every entity itself.
    private static void assertSpawnSnapshotsAgree(GameTestHelper helper, ServerLevel level,
            BlockPos start, BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerPlayer watcher = mockPlayerFactory.apply(level, "test-mock-snapshot-watcher");
        watcher.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(),
            0.0F, 0.0F, false);
        // Vanilla counts a player for spawning only once the chunk map tracks it near here.
        level.getChunkSource().move(watcher);
        // Fabric's mock player is not always in the chunk map's player list; then only the
        // charges and level-wide counts can be compared.
        boolean tracked = !level.getChunkSource().chunkMap.getPlayersCloseForSpawning(
            watcher.chunkPosition()).isEmpty();
        List<Entity> added = new ArrayList<>();
        for (net.minecraft.world.entity.EntityType<?> type : List.of(
                net.minecraft.world.entity.EntityTypes.ZOMBIE,
                net.minecraft.world.entity.EntityTypes.ZOMBIE,
                net.minecraft.world.entity.EntityTypes.PIG)) {
            Entity mob = type.create(level, net.minecraft.world.entity.EntitySpawnReason.NATURAL);
            helper.assertTrue(mob != null, "could not create a " + type);
            mob.setPos(start.getX() + 2.5 + added.size(), start.getY(), start.getZ() + 2.5);
            level.addFreshEntity(mob);
            added.add(mob);
        }
        java.util.function.LongFunction<net.minecraft.world.level.chunk.LevelChunk> chunks =
            chunk -> level.getChunkSource().getChunkNow(net.minecraft.world.level.ChunkPos.getX(chunk),
                net.minecraft.world.level.ChunkPos.getZ(chunk));
        net.minecraft.world.level.NaturalSpawner.SpawnState vanilla =
            net.minecraft.world.level.NaturalSpawner.createState(289, level,
                (chunk, consumer) -> {
                    net.minecraft.world.level.chunk.LevelChunk loaded = chunks.apply(chunk);
                    if (loaded != null) {
                        consumer.accept(loaded);
                    }
                },
                new net.minecraft.world.level.LocalMobCapCalculator(
                    level.getChunkSource().chunkMap));
        List<Entity> all = new ArrayList<>();
        level.getAllEntities().forEach(all::add);
        String fromVanilla = new ParallelNaturalSpawner.State(level, 289, vanilla, chunks)
            .countsSummary(tracked);
        String ownPass = new ParallelNaturalSpawner.State(level, 289,
            vanilla.getMobCategoryCounts(), all, chunks).countsSummary(tracked);
        helper.assertTrue(fromVanilla.equals(ownPass),
            "the spawn snapshot built from vanilla's differs: " + fromVanilla + " against "
                + ownPass);
        // The test biome has no spawn costs, so check the charge copy with one added by hand.
        ((org.texboobcat.tessellate.mixin.accessor.SpawnStateAccessor) vanilla)
            .tessellate$spawnPotential().addCharge(start, 0.15);
        String withCharge = new ParallelNaturalSpawner.State(level, 289, vanilla, chunks)
            .countsSummary(tracked);
        helper.assertTrue(withCharge.startsWith("charges=" + (chargeCount(ownPass) + 1) + " "),
            "a charge in vanilla's snapshot was not copied: " + withCharge);
        added.forEach(Entity::discard);
        level.getServer().getPlayerList().remove(watcher);
    }

    private static int chargeCount(String summary) {
        return Integer.parseInt(summary.substring("charges=".length(), summary.indexOf(' ')));
    }

    private static String splitFailure(ServerLevel level, LevelRegionIndex index,
            ServerPlayer[] players, Region first, Region second, int stage) {
        return "distant players do not own separate regions: stage=" + stage
            + ", regions=" + regionId(first) + " and " + regionId(second)
            + ", pending topology=" + index.hasPendingTopology()
            + ", " + playerState(level, players[0]) + ", " + playerState(level, players[1])
            + ", ownerless=" + ownerless(index.orphanMembers());
    }

    private static String ownerless(List<Entity> orphans) {
        StringBuilder out = new StringBuilder().append(orphans.size());
        for (int i = 0; i < Math.min(3, orphans.size()); i++) {
            Entity entity = orphans.get(i);
            out.append(i == 0 ? " [" : ", ")
                .append(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                    .getKey(entity.getType()))
                .append(' ').append(entity.getStringUUID(), 0, 8)
                .append(" at ").append(entity.blockPosition().toShortString());
        }
        return orphans.isEmpty() ? out.toString() : out.append(']').toString();
    }

    private static String regionId(Region region) {
        return region == null ? "none" : Integer.toString(region.id());
    }

    private static String playerState(ServerLevel level, ServerPlayer player) {
        long chunk = player.chunkPosition().pack();
        return player.getScoreboardName() + "{at=" + player.blockPosition().toShortString()
            + ", chunkLoaded=" + level.hasChunk(player.chunkPosition().x(),
                player.chunkPosition().z())
            + ", removed=" + player.isRemoved()
            + ", inLevel=" + (level.getEntity(player.getId()) == player)
            + ", lastSection=" + player.getLastSectionPos()
            + ", ticking=" + level.getChunkSource().isPositionTicking(chunk)
            + ", entityTicking=" + level.isPositionEntityTicking(player.blockPosition())
            + ", " + chunkLoadState(level, chunk) + "}";
    }

    // Why a chunk is not loaded: its tickets, its holder and the player-ticket throttle.
    private static String chunkLoadState(ServerLevel level, long chunk) {
        net.minecraft.server.level.ChunkMap map = level.getChunkSource().chunkMap;
        org.texboobcat.tessellate.mixin.ChunkMapInvoker access =
            (org.texboobcat.tessellate.mixin.ChunkMapInvoker) map;
        net.minecraft.world.level.TicketStorage tickets = access.tessellate$getTicketStorage();
        net.minecraft.server.level.ChunkHolder holder = map.getUpdatingChunkIfPresent(chunk);
        String holderState = holder == null ? "none"
            : "level " + holder.getTicketLevel() + ", full " + holder.getFullStatus()
                + ", pendingUnload " + access.tessellate$getPendingUnloads().containsKey(chunk);
        return "ticketLevel=" + tickets.getTicketLevelAt(chunk, false)
            + ", tickets=" + tickets.getTicketDebugString(chunk, false)
            + ", holder=" + holderState
            + ", playerTicketThrottle=" + map.getDistanceManager().getDebugStatus();
    }

    public static void pathfindingIsConcurrentOnRegionWorkers(GameTestHelper helper) {
        helper.succeedIf(() -> {
            ServerLevel level = helper.getLevel();
            for (int x = 0; x <= 4; x++) {
                for (int z = 0; z <= 4; z++) {
                    level.setBlockAndUpdate(helper.absolutePos(new BlockPos(x, 0, z)),
                        Blocks.STONE.defaultBlockState());
                    for (int y = 1; y <= 3; y++) {
                        level.setBlockAndUpdate(helper.absolutePos(new BlockPos(x, y, z)),
                            Blocks.AIR.defaultBlockState());
                    }
                }
            }

            Mob first = helper.spawnWithNoFreeWill(net.minecraft.world.entity.EntityTypes.ZOMBIE, new BlockPos(1, 1, 1));
            Mob second = helper.spawnWithNoFreeWill(net.minecraft.world.entity.EntityTypes.ZOMBIE, new BlockPos(3, 1, 3));
            first.setOnGround(true);
            second.setOnGround(true);

            PhaseStats.Snapshot before = PhaseStats.snapshot(PhaseStats.Phase.PATHFINDING);
            CountDownLatch ready = new CountDownLatch(2);
            AtomicInteger stateChecks = new AtomicInteger();
            AtomicInteger blockedChecks = new AtomicInteger();
            AtomicInteger openChecks = new AtomicInteger();
            AtomicInteger reachablePaths = new AtomicInteger();
            PathTypeCache cache = level.getPathTypeCache();
            BlockPos blocked = helper.absolutePos(new BlockPos(2, 0, 2));
            BlockPos open = blocked.above();
            try {
                RegionWorkers.runAllAndWait(List.of(
                    () -> findPathsTogether(first, helper.absolutePos(new BlockPos(3, 1, 3)),
                        ready, cache, level, blocked, open, stateChecks, blockedChecks, openChecks,
                        reachablePaths),
                    () -> findPathsTogether(second, helper.absolutePos(new BlockPos(1, 1, 1)),
                        ready, cache, level, blocked, open, stateChecks, blockedChecks, openChecks,
                        reachablePaths)));

                PhaseStats.Snapshot after = PhaseStats.snapshot(PhaseStats.Phase.PATHFINDING);
                helper.assertTrue(stateChecks.get() == 64 && blockedChecks.get() == 64
                        && openChecks.get() == 64,
                    "concurrent path reads were incorrect: states=" + stateChecks.get()
                        + "/64, blocked=" + blockedChecks.get() + "/64, open="
                        + openChecks.get() + "/64");
                helper.assertTrue(after.workerCalls() - before.workerCalls() >= 64,
                    "path searches did not run on region workers: " + after);
                helper.assertTrue(reachablePaths.get() == 64,
                    "region-worker path searches could not reach their targets: "
                        + reachablePaths.get() + "/64");
                helper.assertTrue(after.maxConcurrent() >= 2,
                    "path searches remained serialized: " + after);
                helper.assertTrue(after.failures() == before.failures(),
                    "a worker path search failed: " + after);
                helper.assertTrue(RegionTracker.violations().total() == 0,
                    "concurrent path searches raised an ownership violation");
                helper.assertTrue(RegionTracker.parallelAllowed(),
                    "concurrent path searches degraded to serial execution");
            } finally {
                first.discard();
                second.discard();
            }
        });
    }

    public static void mobAiTicksOnRegionWorkers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var center = net.minecraft.world.level.ChunkPos.containing(
            helper.absolutePos(new BlockPos(8, 1, 8)));
        var addedTickets = new java.util.ArrayList<net.minecraft.world.level.ChunkPos>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                var pos = new net.minecraft.world.level.ChunkPos(center.x() + x, center.z() + z);
                if (level.setChunkForced(pos.x(), pos.z(), true)) {
                    addedTickets.add(pos);
                }
                level.getChunk(pos.x(), pos.z());
            }
        }
        RedstoneGameTestCases.awaitFixtureChunks(level, center);
        for (int x = 0; x < 17; x++) {
            for (int z = 0; z < 17; z++) {
                level.setBlockAndUpdate(helper.absolutePos(new BlockPos(x, 0, z)),
                    Blocks.STONE.defaultBlockState());
            }
        }

        // Clear of the barrier wall that vanilla builds one block outside each test structure
        // (at 8 on Fabric's 8-wide default structure).
        Mob sheep = helper.spawn(net.minecraft.world.entity.EntityTypes.SHEEP, new BlockPos(4, 1, 4));
        Mob attacker = helper.spawnWithNoFreeWill(net.minecraft.world.entity.EntityTypes.ZOMBIE, new BlockPos(4, 1, 5));
        double sheepX = sheep.getX();
        double sheepZ = sheep.getZ();
        helper.assertTrue(sheep.hurtServer(level, level.damageSources().mobAttack(attacker), 1.0F),
            "could not trigger sheep panic");

        // Panic picks a random target and can circle back, so judge the furthest the sheep got
        // rather than where it happens to stand on one tick.
        Runnable cleanup = () -> {
            sheep.discard();
            attacker.discard();
            for (var pos : addedTickets) {
                level.setChunkForced(pos.x(), pos.z(), false);
            }
        };
        double[] furthest = new double[1];
        helper.onEachTick(() -> {
            double dx = sheep.getX() - sheepX;
            double dz = sheep.getZ() - sheepZ;
            furthest[0] = Math.max(furthest[0], dx * dx + dz * dz);
        });
        helper.startSequence()
            .thenWaitUntil(() -> {
                RegionTracker.quiesceAndDrain();
                helper.assertTrue(furthest[0] > 0.25,
                    "damaged sheep did not run panic AI; entityTicks=" + sheep.tickCount
                        + ", noAI=" + sheep.isNoAi() + ", furthestSquared=" + furthest[0]);
            })
            .thenExecute(cleanup)
            .thenSucceed();
    }

    public static void scheduledTickRouterPreservesVanillaContainerSemantics(
        GameTestHelper helper) {
        helper.succeedIf(() -> {
            ServerLevel level = helper.getLevel();
            BlockPos origin = helper.absolutePos(new BlockPos(0, 1, 0));
            BlockPos first = new BlockPos((origin.getX() >> 4 << 4) + 4, origin.getY(),
                (origin.getZ() >> 4 << 4) + 4);
            LevelRegionIndex index = RegionTracker.index(level);
            if (index != null) {
                index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(
                    first.getX() >> 4, first.getZ() >> 4));
            }
            helper.assertTrue(level.getBlockTicks() instanceof RegionalLevelTicks,
                "server level did not install the regional scheduled-tick router");

            var container = level.getChunkAt(first).getBlockTicks();
            int before = container.count();
            BlockPos second = first.east();
            BlockPos third = second.east();
            long trigger = level.getGameTime() + 1000L;
            level.getBlockTicks().schedule(new ScheduledTick<>(Blocks.STONE, first, trigger, 1L));
            level.getBlockTicks().schedule(new ScheduledTick<>(Blocks.STONE, second, trigger, 2L));
            level.getBlockTicks().schedule(new ScheduledTick<>(Blocks.STONE, third, trigger, 3L));
            level.getBlockTicks().schedule(new ScheduledTick<>(Blocks.STONE, third, trigger, 4L));
            helper.assertTrue(container.count() == before + 3,
                "regional scheduler did not preserve per-position deduplication: before="
                    + before + ", after=" + container.count());

            BoundingBox source = new BoundingBox(first.getX(), first.getY(), first.getZ(),
                third.getX(), third.getY(), third.getZ());
            Vec3i offset = new Vec3i(0, 0, 4);
            level.getBlockTicks().copyArea(source, offset);
            helper.assertTrue(container.count() == before + 6,
                "regional scheduler did not copy every queued tick exactly once");
            helper.assertTrue(level.getBlockTicks().hasScheduledTick(first.offset(offset),
                    Blocks.STONE),
                "copied regional tick is not queryable");

            level.getBlockTicks().clearArea(source);
            helper.assertTrue(container.count() == before + 3,
                "regional scheduler clearArea removed the wrong ticks");
            level.getBlockTicks().clearArea(new BoundingBox(
                first.getX(), first.getY(), first.getZ() + 4,
                third.getX(), third.getY(), third.getZ() + 4));
            helper.assertTrue(container.count() == before,
                "regional scheduler left copied ticks behind after cleanup");

            Region region = index == null ? null
                : index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(first));
            helper.assertTrue(region != null, "test chunk has no region owner");
            AtomicInteger executed = new AtomicInteger();
            level.getBlockTicks().schedule(
                new ScheduledTick<>(Blocks.STONE, first, level.getGameTime(), 5L));
            level.getBlockTicks().schedule(
                new ScheduledTick<>(Blocks.STONE, second, level.getGameTime(), 6L));
            RegionThreadContext.enter(region, index.levelKey());
            try {
                level.getBlockTicks().tick(level.getGameTime(), 2, (pos, block) -> {
                    executed.incrementAndGet();
                    if (pos.equals(first)) {
                        helper.assertTrue(level.getBlockTicks().willTickThisTick(second, block),
                            "willTickThisTick lost the remaining vanilla run queue");
                    }
                });
            } finally {
                RegionThreadContext.exit();
            }
            helper.assertTrue(executed.get() == 2 && container.count() == before,
                "regional scheduler did not execute both accepted ticks exactly once");
        });
    }

    public static void blockEventRouterPreservesOrderDedupAndMainThreadPackets(
        GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos chestPos = pos.east();
        BlockPos bellPos = pos.south();
        BlockPos unloaded = pos.offset(4096, 0, 4096);
        BoundingBox area = new BoundingBox(pos.getX(), pos.getY(), pos.getZ(),
            pos.getX(), pos.getY(), pos.getZ());
        BoundingBox unloadedArea = new BoundingBox(
            unloaded.getX(), unloaded.getY(), unloaded.getZ(),
            unloaded.getX(), unloaded.getY(), unloaded.getZ());
        PhaseStats.Snapshot[] before = new PhaseStats.Snapshot[2];
        long[] callbacksAfterFirstPass = new long[1];

        helper.startSequence()
            .thenExecute(() -> {
                level.setBlockAndUpdate(pos, Blocks.SHULKER_BOX.defaultBlockState());
                level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
                level.setBlockAndUpdate(bellPos, Blocks.BELL.defaultBlockState());
                before[0] = PhaseStats.snapshot(PhaseStats.Phase.BLOCK_EVENTS);
                before[1] = PhaseStats.snapshot(PhaseStats.Phase.BLOCK_EVENT_PACKETS);
                level.blockEvent(pos, Blocks.SHULKER_BOX, 1, 1);
                level.blockEvent(pos, Blocks.SHULKER_BOX, 1, 1);
                level.blockEvent(pos, Blocks.SHULKER_BOX, 1, 0);
                level.blockEvent(chestPos, Blocks.CHEST, 1, 1);
                level.blockEvent(bellPos, Blocks.BELL, 1, Direction.NORTH.get3DDataValue());
            })
            .thenExecuteAfter(10, () -> {
                ShulkerBoxBlockEntity box = (ShulkerBoxBlockEntity) level.getBlockEntity(pos);
                helper.assertTrue(box != null
                        && box.getAnimationStatus()
                            == ShulkerBoxBlockEntity.AnimationStatus.CLOSED,
                    "regional block events did not preserve open-then-close order");
                helper.assertTrue(level.getBlockEntity(chestPos) instanceof ChestBlockEntity,
                    "chest block event lost its block entity");
                BellBlockEntity bell = (BellBlockEntity) level.getBlockEntity(bellPos);
                helper.assertTrue(bell != null && bell.shaking
                        && bell.clickDirection == Direction.NORTH,
                    "bell block event did not reach its block entity");

                PhaseStats.Snapshot events = PhaseStats.snapshot(PhaseStats.Phase.BLOCK_EVENTS);
                PhaseStats.Snapshot packets = PhaseStats.snapshot(
                    PhaseStats.Phase.BLOCK_EVENT_PACKETS);
                long callbackDelta = events.workerCalls() + events.mainCalls()
                    - before[0].workerCalls() - before[0].mainCalls();
                helper.assertTrue(callbackDelta == 4,
                    "duplicate block event was not collapsed: " + callbackDelta);
                helper.assertTrue(packets.workerCalls() == before[1].workerCalls()
                        && packets.mainCalls() - before[1].mainCalls() == 4,
                    "successful block-event packets did not stay on main: " + packets);
                LevelRegionIndex index = RegionTracker.index(level);
                helper.assertTrue(index != null && index.blockEvents().pendingCount() == 0,
                    "regional block-event queue did not drain");

                callbacksAfterFirstPass[0] = events.workerCalls() + events.mainCalls();
                level.blockEvent(pos, Blocks.SHULKER_BOX, 1, 1);
                level.clearBlockEvents(area);
            })
            .thenExecuteAfter(10, () -> {
                ShulkerBoxBlockEntity box = (ShulkerBoxBlockEntity) level.getBlockEntity(pos);
                helper.assertTrue(box != null
                        && box.getAnimationStatus()
                            == ShulkerBoxBlockEntity.AnimationStatus.CLOSED,
                    "clearBlockEvents left a cleared callback active");
                PhaseStats.Snapshot events = PhaseStats.snapshot(PhaseStats.Phase.BLOCK_EVENTS);
                helper.assertTrue(events.workerCalls() + events.mainCalls()
                        == callbacksAfterFirstPass[0],
                    "clearBlockEvents did not remove the regional event");
                LevelRegionIndex index = RegionTracker.index(level);
                helper.assertTrue(index != null && index.blockEvents().pendingCount() == 0,
                    "clearBlockEvents stranded a regional event");

                helper.assertTrue(!level.hasChunkAt(unloaded),
                    "unloaded block-event test position unexpectedly loaded");
                level.blockEvent(unloaded, Blocks.SHULKER_BOX, 1, 1);
            })
            .thenExecuteAfter(10, () -> {
                LevelRegionIndex index = RegionTracker.index(level);
                helper.assertTrue(index != null && index.blockEvents().pendingCount() == 1,
                    "unloaded block event was not rescheduled");
                level.clearBlockEvents(unloadedArea);
            })
            .thenExecuteAfter(2, () -> {
                LevelRegionIndex index = RegionTracker.index(level);
                helper.assertTrue(index != null && index.blockEvents().pendingCount() == 0,
                    "clearing an unloaded block event left it queued");
            })
            .thenSucceed();
    }

    // Region workers changing blocks in different chunks at the same moment used to add to
    // ChunkMap's unsaved-chunk set and ServerChunkCache's broadcast set together, which corrupted
    // both (the vault crash). Workers now hand unsaved chunks to the main thread, and the
    // broadcast set is concurrent.
    public static void sharedChunkStateSurvivesConcurrentWorkers(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).above(2);
        int workers = 4;
        List<net.minecraft.world.level.chunk.LevelChunk> chunks = new ArrayList<>();
        List<BlockPos> targets = new ArrayList<>();
        for (int i = 0; i < workers; i++) {
            BlockPos target = origin.offset(i * 16, 0, 0);
            targets.add(target);
            chunks.add(level.getChunkAt(target));
        }
        net.minecraft.server.level.ChunkMap chunkMap = level.getChunkSource().chunkMap;
        org.texboobcat.tessellate.mixin.ChunkMapInvoker invoker =
            (org.texboobcat.tessellate.mixin.ChunkMapInvoker) chunkMap;
        // Copy anything already waiting, so every mark below starts from a saved chunk.
        invoker.tessellate$saveChunksEagerly(() -> false);

        long queuedBefore = org.texboobcat.tessellate.region.SharedStateHandoff.queuedUnsavedChunks();
        int rounds = 200;
        for (int round = 0; round < rounds; round++) {
            for (net.minecraft.world.level.chunk.LevelChunk chunk : chunks) {
                chunk.tryMarkSaved();
            }
            List<Runnable> tasks = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                net.minecraft.world.level.chunk.LevelChunk chunk = chunks.get(i);
                BlockPos target = targets.get(i);
                tasks.add(() -> {
                    chunk.markUnsaved();
                    level.getChunkSource().blockChanged(target);
                });
            }
            RegionWorkers.runAllAndWait(tasks);
        }
        long queued = org.texboobcat.tessellate.region.SharedStateHandoff.queuedUnsavedChunks()
            - queuedBefore;
        helper.assertTrue(queued == (long) workers * rounds,
            "workers did not hand every unsaved chunk to the main thread: " + queued
                + " of " + workers * rounds);

        invoker.tessellate$saveChunksEagerly(() -> false);
        it.unimi.dsi.fastutil.longs.LongSet unsaved = invoker.tessellate$getChunksToEagerlySave();
        for (net.minecraft.world.level.chunk.LevelChunk chunk : chunks) {
            helper.assertTrue(unsaved.contains(chunk.getPos().pack()),
                "unsaved chunk " + chunk.getPos() + " never reached the eager-save set");
        }
        helper.assertTrue(org.texboobcat.tessellate.region.SharedStateHandoff.races() == 0,
            "a shared-state race was reported");
        helper.succeed();
    }

    @SuppressWarnings("PMD.CyclomaticComplexity")
    private static void findPathsTogether(Mob mob, BlockPos target, CountDownLatch ready,
                                           PathTypeCache cache, ServerLevel level, BlockPos blocked,
                                           BlockPos open, AtomicInteger stateChecks,
                                           AtomicInteger blockedChecks, AtomicInteger openChecks,
                                           AtomicInteger reachablePaths) {
        ready.countDown();
        try {
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out starting concurrent path searches");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted starting concurrent path searches",
                interrupted);
        }

        for (int i = 0; i < 32; i++) {
            if (level.getBlockState(blocked).is(Blocks.STONE)
                    && level.getBlockState(open).isAir()) {
                stateChecks.incrementAndGet();
            }
            if (cache.getOrCompute(level, blocked) == PathType.BLOCKED) {
                blockedChecks.incrementAndGet();
            }
            if (cache.getOrCompute(level, open) == PathType.OPEN) {
                openChecks.incrementAndGet();
            }
            mob.getNavigation().stop();
            var path = mob.getNavigation().createPath(Set.of(target), 0);
            if (path != null && path.canReach()) {
                reachablePaths.incrementAndGet();
            }
        }
    }

    // The mt.17 audit fixes: work that must not run on a region worker is moved to the main
    // thread, and none of it switches multithreaded ticking off.
    @SuppressWarnings("PMD.NcssCount")
    public static void auditFixesRouteWorkToTheMainThread(GameTestHelper helper,
            BiFunction<ServerLevel, String, ServerPlayer> mockPlayerFactory) {
        ServerLevel level = helper.getLevel();
        LevelRegionIndex index = RegionTracker.index(level);
        helper.assertTrue(index != null, "test level has no region index");
        BlockPos start = helper.absolutePos(BlockPos.ZERO).above(2);
        index.leaseChunk(net.minecraft.world.level.ChunkPos.pack(start));
        Region region = index.regionForChunk(net.minecraft.world.level.ChunkPos.containing(start));
        helper.assertTrue(region != null, "test chunk has no region owner");
        java.util.function.Function<Runnable, Runnable> bound = work -> () -> {
            RegionThreadContext.enter(region, index.levelKey());
            try {
                work.run();
            } finally {
                RegionThreadContext.exit();
            }
        };
        Thread main = Thread.currentThread();

        // Ender pearls always tick on the main thread.
        Entity pearl = net.minecraft.world.entity.EntityTypes.ENDER_PEARL.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(pearl != null, "could not create an ender pearl");
        pearl.setPos(start.getX() + 0.5, start.getY() + 1.0, start.getZ() + 0.5);
        level.addFreshEntity(pearl);
        java.util.concurrent.atomic.AtomicReference<Thread> pearlThread =
            new java.util.concurrent.atomic.AtomicReference<>();
        RegionWorkers.runAllAndWait(List.of(bound.apply(
            () -> org.texboobcat.tessellate.region.CompatibilityTicks.tickEntity(pearl,
                e -> pearlThread.set(Thread.currentThread()))), () -> { }));
        helper.assertTrue(pearlThread.get() == null, "an ender pearl ticked on a region worker");
        RegionTracker.quiesceAndDrain();
        helper.assertTrue(pearlThread.get() == main,
            "the ender pearl's tick did not run on the main thread: " + pearlThread.get());
        pearl.discard();

        // A rider that has to tick on the main thread takes its vehicle with it.
        Entity cart = net.minecraft.world.entity.EntityTypes.MINECART.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        Entity rider = net.minecraft.world.entity.EntityTypes.PIG.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(cart != null && rider != null, "could not create a minecart and pig");
        cart.setPos(start.getX() + 2.5, start.getY(), start.getZ() + 0.5);
        rider.setPos(cart.getX(), cart.getY(), cart.getZ());
        level.addFreshEntity(cart);
        level.addFreshEntity(rider);
        helper.assertTrue(rider.startRiding(cart), "the pig could not ride the minecart");
        org.texboobcat.tessellate.region.EntityMainThreadRetry.record(rider,
            org.texboobcat.tessellate.region.EntityMainThreadRetry.mainThreadOnly(0, 0,
                "a game test"));
        java.util.concurrent.atomic.AtomicReference<Thread> cartThread =
            new java.util.concurrent.atomic.AtomicReference<>();
        RegionWorkers.runAllAndWait(List.of(bound.apply(
            () -> org.texboobcat.tessellate.region.CompatibilityTicks.tickEntity(cart,
                e -> cartThread.set(Thread.currentThread()))), () -> { }));
        helper.assertTrue(cartThread.get() == null,
            "a vehicle ticked on a worker while its rider had to tick on the main thread");
        RegionTracker.quiesceAndDrain();
        helper.assertTrue(cartThread.get() == main,
            "the vehicle's tick did not run on the main thread: " + cartThread.get());
        rider.discard();
        cart.discard();

        // A rider whose own tick throws moves its own type to the main thread, not the
        // vehicle's. A giant stands in for the rider: no other test uses one.
        Entity giant = net.minecraft.world.entity.EntityTypes.GIANT.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(giant != null, "could not create a giant");
        RegionWorkers.runAllAndWait(List.of(bound.apply(
            () -> org.texboobcat.tessellate.region.CompatibilityTicks.tickPassenger(giant, () -> {
                throw new IllegalStateException("test rider failure");
            })), () -> { }));
        helper.assertTrue(org.texboobcat.tessellate.region.TypeFallback.isDemoted(
                net.minecraft.world.entity.EntityTypes.GIANT),
            "a failing rider did not move its own type to the main thread");
        helper.assertTrue(!org.texboobcat.tessellate.region.TypeFallback.isDemoted(
                net.minecraft.world.entity.EntityTypes.MINECART),
            "a failing rider moved its vehicle's type to the main thread");
        helper.assertTrue(RegionTracker.parallelAllowed(),
            "a failing rider switched off multithreading: " + RegionTracker.degradeReason());

        // A player teleport asked for on a worker waits for the main thread.
        ServerPlayer player = mockPlayerFactory.apply(level, "test-mock-pearl-owner");
        player.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(),
            0.0F, 0.0F, false);
        net.minecraft.world.phys.Vec3 target = new net.minecraft.world.phys.Vec3(
            start.getX() + 3.5, start.getY(), start.getZ() + 0.5);
        java.util.concurrent.atomic.AtomicReference<Object> teleported =
            new java.util.concurrent.atomic.AtomicReference<>("not called");
        RegionWorkers.runAllAndWait(List.of(bound.apply(() -> teleported.set(player.teleport(
            new net.minecraft.world.level.portal.TeleportTransition(level, target,
                net.minecraft.world.phys.Vec3.ZERO, 0.0F, 0.0F,
                net.minecraft.world.level.portal.TeleportTransition.DO_NOTHING)))), () -> { }));
        helper.assertTrue(teleported.get() == null,
            "a worker's player teleport was not handed to the main thread: " + teleported.get());
        helper.assertTrue(Math.abs(player.getX() - target.x) > 1.0E-6,
            "a player moved on a region worker");
        RegionTracker.quiesceAndDrain();
        helper.assertTrue(Math.abs(player.getX() - target.x) < 1.0E-6,
            "the queued player teleport did not run on the main thread: x=" + player.getX());

        // The locator bar's manager is only changed on the main thread.
        MainThreadBoundaries.Snapshot writesBefore = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.CROSS_REGION_WRITES);
        int calls = 50;
        RegionWorkers.runAllAndWait(List.of(
            bound.apply(() -> {
                for (int i = 0; i < calls; i++) {
                    level.getWaypointManager().updatePlayer(player);
                }
            }),
            () -> {
                for (int i = 0; i < calls; i++) {
                    level.getWaypointManager().updateWaypoint(player);
                }
            }));
        MainThreadBoundaries.Snapshot writesQueued = MainThreadBoundaries.snapshot(
            MainThreadBoundaries.Boundary.CROSS_REGION_WRITES);
        helper.assertTrue(writesQueued.queued() - writesBefore.queued() >= 2L * calls,
            "locator bar changes on workers were not queued: " + writesQueued);
        RegionTracker.quiesceAndDrain();
        level.getServer().getPlayerList().remove(player);

        // mt.18: a short teleport inside the worker's own region happens at once; block work
        // that needs the main thread reruns there; a worker never waits for the main thread.
        Entity hopper = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level,
            net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(hopper != null, "could not create an armor stand");
        hopper.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        level.addFreshEntity(hopper);
        double hopX = hopper.getX() + 2.0;
        RegionWorkers.runAllAndWait(List.of(() -> {
            RegionThreadContext.enter(region, index.levelKey(), level, index.ownerLookup());
            try {
                hopper.teleportTo(hopX, hopper.getY(), hopper.getZ());
            } finally {
                RegionThreadContext.exit();
            }
        }, () -> { }));
        helper.assertTrue(Math.abs(hopper.getX() - hopX) < 1.0E-6,
            "a short teleport inside the region waited for the main thread");
        hopper.discard();

        AtomicReference<Thread> blockRetry = new AtomicReference<>();
        RegionWorkers.runAllAndWait(List.of(bound.apply(
            () -> org.texboobcat.tessellate.region.CompatibilityTicks.runBlockWork(
                "scheduled tick", Blocks.STONE, () -> {
                    throw org.texboobcat.tessellate.region.EntityMainThreadRetry.foreign(0, 0);
                }, () -> blockRetry.set(Thread.currentThread()))), () -> { }));
        helper.assertTrue(blockRetry.get() == null, "a block tick rerun ran on a worker");
        RegionTracker.quiesceAndDrain();
        helper.assertTrue(blockRetry.get() == main,
            "a block tick that needed the main thread did not rerun there");

        AtomicBoolean waited = new AtomicBoolean();
        RegionWorkers.runAllAndWait(List.of(bound.apply(
            () -> level.getServer().executeBlocking(() -> waited.set(true))), () -> { }));
        helper.assertTrue(!waited.get(), "a worker's main-thread task ran before the drain");
        RegionTracker.quiesceAndDrain();
        helper.assertTrue(waited.get(), "a worker's main-thread task was lost");

        // An unopened loot chest broken on a worker: the block entity goes at once and the
        // items drop on the main thread, with no rerun.
        // Kept inside this test's own space, and its drops are removed again, so neighbouring
        // tests see none of it.
        BlockPos chestPos = start.above(3);
        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
            chest.setLootTable(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.LOOT_TABLE,
                net.minecraft.resources.Identifier.withDefaultNamespace("chests/simple_dungeon")),
                1L);
            long retriedBefore = org.texboobcat.tessellate.region.EntityMainThreadRetry
                .retriedTicks();
            Entity breaker = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level,
                net.minecraft.world.entity.EntitySpawnReason.COMMAND);
            helper.assertTrue(breaker != null, "could not create an armor stand");
            RegionWorkers.runAllAndWait(List.of(bound.apply(
                () -> org.texboobcat.tessellate.region.CompatibilityTicks.tickEntity(breaker,
                    e -> level.setBlock(chestPos, Blocks.AIR.defaultBlockState(), 3))),
                () -> { }));
            helper.assertTrue(org.texboobcat.tessellate.region.EntityMainThreadRetry.retriedTicks()
                    == retriedBefore,
                "breaking an unopened chest on a worker stopped the tick");
            RegionTracker.quiesceAndDrain();
            helper.assertTrue(level.getBlockEntity(chestPos) == null,
                "breaking an unopened chest on a worker left its block entity");
            List<net.minecraft.world.entity.item.ItemEntity> drops = level.getEntitiesOfClass(
                net.minecraft.world.entity.item.ItemEntity.class, new AABB(chestPos).inflate(3.0));
            helper.assertTrue(!drops.isEmpty(),
                "the unopened chest's loot did not drop on the main thread");
            drops.forEach(Entity::discard);
        }

        // An ordinary first trade roll stays on the worker (the undo after a stopped roll is
        // covered by RollGuardTest).
        net.minecraft.world.entity.npc.villager.Villager villager =
            net.minecraft.world.entity.EntityTypes.VILLAGER.create(level,
                net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        helper.assertTrue(villager != null, "could not create a villager");
        villager.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        AtomicReference<Thread> rolled = new AtomicReference<>();
        RegionWorkers.runAllAndWait(List.of(bound.apply(
            () -> org.texboobcat.tessellate.region.CompatibilityTicks.tickEntity(villager, e -> {
                villager.getOffers();
                rolled.set(Thread.currentThread());
            })), () -> { }));
        helper.assertTrue(rolled.get() != null && rolled.get() != main,
            "an ordinary first trade roll left the worker: " + rolled.get());

        assertMovedSpawnIsKept(helper, level, start, mockPlayerFactory);

        assertPlayersAreNeverSliced(helper, level, start, mockPlayerFactory);

        assertZombieKillConverts(helper, level, start, bound);
        assertOtherLevelCriteriaWait(helper, level, start, region, index, mockPlayerFactory);
        assertDispenserSuccessPerWorker(helper);
        assertSpawnSnapshotsAgree(helper, level, start, mockPlayerFactory);

        // Scheduled-tick questions from a worker get an answer and leave multithreading on.
        BlockPos remote = start.offset(16 * 640, 0, 0);
        level.getChunkAt(remote);
        level.scheduleTick(remote, Blocks.STONE, 200);
        boolean onMain = level.getBlockTicks().hasScheduledTick(remote, Blocks.STONE);
        Region remoteOwner = index.regionForChunk(
            net.minecraft.world.level.ChunkPos.containing(remote));
        AtomicBoolean answer = new AtomicBoolean();
        AtomicInteger counted = new AtomicInteger(-1);
        RegionWorkers.runAllAndWait(List.of(bound.apply(() -> {
            answer.set(level.getBlockTicks().hasScheduledTick(remote, Blocks.STONE));
            counted.set(level.getBlockTicks().count());
        }), () -> { }));
        boolean expected = onMain && remoteOwner == null && !Config.asyncRegionLoops;
        helper.assertTrue(answer.get() == expected, "a worker's scheduled-tick query answered "
            + answer.get() + " for a chunk owned by "
            + (remoteOwner == null ? "no region" : "region#" + remoteOwner.id()));
        helper.assertTrue(counted.get() >= 0, "a worker's scheduled-tick count failed");
        helper.assertTrue(RegionTracker.parallelAllowed(),
            "scheduled-tick queries from a worker switched off multithreading: "
                + RegionTracker.degradeReason());
        helper.succeed();
    }
}
