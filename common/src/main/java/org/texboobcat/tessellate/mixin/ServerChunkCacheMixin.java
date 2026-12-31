package org.texboobcat.tessellate.mixin;

import com.mojang.datafixers.util.Either;
import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.Ownership;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.PhaseStats;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.TickingChunks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import javax.annotation.Nullable;

// Region workers read loaded chunks from ChunkMap's volatile snapshot because vanilla getChunk
// blocks on the main thread. A miss records the unavailable chunk and triggers serial fallback.
@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheMixin implements LevelRegionIndex.RegionalChunkAccess {

    @Unique
    private static final Logger TESSELLATE$LOGGER = LogUtils.getLogger();

    @Shadow
    @Final
    public ChunkMap chunkMap;

    @Shadow
    @Final
    public ServerLevel level;

    @Shadow
    @Final
    private DistanceManager distanceManager;

    @Shadow
    @Final
    private Thread mainThread;

    @Shadow
    @Nullable
    public abstract ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load);

    @Shadow
    private long lastInhabitedUpdate;

    @Shadow
    private boolean spawnEnemies;

    @Shadow
    private boolean spawnFriendlies;

    @Shadow
    @Nullable
    private NaturalSpawner.SpawnState lastSpawnState;

    // Holders whose chunk recorded a block or light change since the last broadcast. 1.20.1 asks
    // every ticking holder every tick; later versions keep a set like this one, and so does this
    // port (ChunkHolderMixin adds to it, from any thread).
    @Unique
    private final java.util.Set<ChunkHolder> tessellate$changedHolders =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    @Override
    public void tessellate$holderChanged(ChunkHolder holder) {
        this.tessellate$changedHolders.add(holder);
    }

    @Override
    public java.util.Set<ChunkHolder> tessellate$changedHolders() {
        return this.tessellate$changedHolders;
    }

    @Unique
    private LevelRegionIndex.RegionalChunkWork tessellate$regionalChunkWork =
        new LevelRegionIndex.RegionalChunkWork(region -> { }, () -> { },
            region -> { }, () -> { });

    // ServerChunkCache.move updates a player's entity tracking, section and player tickets in
    // ChunkMap and DistanceManager, none of which is thread-safe. Vanilla calls it from packet
    // handling on the main thread, but ServerPlayer.tick (camera) and mods' player subclasses
    // (Carpet's fake players, every 10 ticks) call it from the entity tick, which runs on a
    // region worker here. Workers hand it to the main thread for the end of the region phase.
    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferWorkerPlayerMove(net.minecraft.server.level.ServerPlayer player,
                                                CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ServerChunkCache self = (ServerChunkCache) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CHUNK_TICKETS,
            () -> self.move(player));
        ci.cancel();
    }

    @Inject(method = "tickChunks", at = @At("HEAD"), cancellable = true)
    private void tessellate$replaceWithRegionalChunkTick(CallbackInfo ci) {
        LevelRegionIndex index = RegionTracker.index(this.level);
        if (index == null || !index.usesFullRegionTick()) {
            // Vanilla's pass below asks every ticking holder itself.
            this.tessellate$changedHolders.clear();
            return;
        }
        tessellate$prepareRegionalChunks(index);
        // In 1.20.1 entity tracking is the last step of tickChunks, so it is run here.
        long start = PhaseStats.begin(PhaseStats.Phase.ENTITY_TRACKING);
        try {
            ((ChunkMapInvoker) this.chunkMap).tessellate$tick();
        } finally {
            PhaseStats.end(PhaseStats.Phase.ENTITY_TRACKING, start);
        }
        ci.cancel();
    }

    // The level's world border, looked up once per tick (P3): every lookup goes through the
    // saved-data storage, which is locked so workers can share it.
    @Unique
    private net.minecraft.world.level.border.WorldBorder tessellate$border;

    @Override
    public void tessellate$prepareRegionalChunks(LevelRegionIndex index) {
        long gameTime = this.level.getGameTime();
        long inhabitedDelta = gameTime - this.lastInhabitedUpdate;
        this.lastInhabitedUpdate = gameTime;
        this.tessellate$border = this.level.getWorldBorder();

        boolean chunksRunNormally = !this.level.isDebug()
            && org.texboobcat.tessellate.compat.TickFreeze.runsNormally(this.level);
        Map<Integer, List<LevelChunk>> regional = new HashMap<>();
        List<LevelChunk> unowned = new ArrayList<>();
        final org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks =
            tessellate$collectIfNotDebug(index, regional, unowned, chunksRunNormally);
        int randomTickSpeed = this.level.getGameRules().getInt(GameRules.RULE_RANDOMTICKING);
        boolean periodicSpawnTick = this.level.getLevelData().getGameTime() % 400L == 0L;

        NaturalSpawner.SpawnState spawnState = null;
        boolean parallelSpawnAttempted = false;
        if (chunksRunNormally) {
            int spawnableChunks = this.distanceManager.getNaturalSpawnChunkCount();
            long spawnStateStart = PhaseStats.begin(PhaseStats.Phase.SPAWN_STATE);
            long vanillaStart = PhaseStats.begin(PhaseStats.Phase.SPAWN_STATE_VANILLA);
            spawnState = tessellate$createSpawnState(spawnableChunks);
            PhaseStats.end(PhaseStats.Phase.SPAWN_STATE_VANILLA, vanillaStart);
            this.lastSpawnState = spawnState;
            boolean parallelSpawning = tessellate$canRunParallelSpawning(spawnableChunks);
            long snapshotStart = PhaseStats.begin(PhaseStats.Phase.SPAWN_SNAPSHOT);
            ParallelNaturalSpawner.State parallelState = parallelSpawning
                ? tessellate$newParallelSpawnState(spawnableChunks, spawnState)
                : null;
            PhaseStats.end(PhaseStats.Phase.SPAWN_SNAPSHOT, snapshotStart);
            PhaseStats.end(PhaseStats.Phase.SPAWN_STATE, spawnStateStart);

            if (parallelSpawning) {
                parallelSpawnAttempted = true;
                if (parallelState == null) {
                    tessellate$finishChunkFallback(regional, unowned, index, spawnState,
                        eligibleChunks, inhabitedDelta, randomTickSpeed, periodicSpawnTick, true);
                    return;
                }
                if (!tessellate$runParallelNaturalSpawning(index, regional, unowned, spawnState,
                    parallelState, eligibleChunks, periodicSpawnTick)) {
                    tessellate$finishChunkFallback(regional, unowned, index, spawnState,
                        eligibleChunks, inhabitedDelta, randomTickSpeed, periodicSpawnTick, false);
                    return;
                }
            }
        }

        NaturalSpawner.SpawnState capturedSpawnState = spawnState;
        boolean spawnInChunkWork = !parallelSpawnAttempted;
        this.tessellate$regionalChunkWork = new LevelRegionIndex.RegionalChunkWork(
            run -> tessellate$tickChunkList(
                regional.getOrDefault(run.region().id(), List.of()), run, capturedSpawnState,
                eligibleChunks, inhabitedDelta, chunksRunNormally, randomTickSpeed,
                periodicSpawnTick,
                spawnInChunkWork),
            () -> tessellate$tickChunkList(unowned, null, capturedSpawnState,
                eligibleChunks, inhabitedDelta, chunksRunNormally, randomTickSpeed,
                periodicSpawnTick,
                spawnInChunkWork),
            region -> tessellate$broadcastChanged(index, region,
                MainThreadBoundaries.source(index.levelKey(), region.id())),
            () -> tessellate$finishGlobalChunkWork(index, unowned, chunksRunNormally));
    }

    @Unique
    private org.texboobcat.tessellate.region.SpawnEligibility tessellate$collectIfNotDebug(
            LevelRegionIndex index, Map<Integer, List<LevelChunk>> regional,
            List<LevelChunk> unowned, boolean chunksRunNormally) {
        if (this.level.isDebug()) {
            return org.texboobcat.tessellate.region.SpawnEligibility.NONE;
        }
        long collectStart = PhaseStats.begin(PhaseStats.Phase.COLLECT_CHUNKS);
        try {
            return tessellate$collectTickingChunks(index, regional, unowned, chunksRunNormally);
        } finally {
            PhaseStats.end(PhaseStats.Phase.COLLECT_CHUNKS, collectStart);
        }
    }

    @Unique
    private org.texboobcat.tessellate.region.SpawnEligibility tessellate$collectTickingChunks(
            LevelRegionIndex index, Map<Integer, List<LevelChunk>> regional,
            List<LevelChunk> unowned, boolean chunksRunNormally) {
        org.texboobcat.tessellate.region.SpawnEligibility eligible =
            org.texboobcat.tessellate.region.SpawnEligibility.NONE;
        if (chunksRunNormally) {
            long candidatesStart = PhaseStats.begin(PhaseStats.Phase.SPAWN_CANDIDATES);
            eligible = this.tessellate$spawnCandidates.collect(
                ((ChunkMapInvoker) this.chunkMap).tessellate$getVisibleChunks(),
                this.level.players(),
                ((org.texboobcat.tessellate.mixin.accessor.DistanceManagerAccessor) this.distanceManager)
                    .tessellate$getPlayersPerChunk().keySet(),
                ((ChunkMapInvoker) this.chunkMap)::tessellate$anyPlayerCloseEnoughForSpawning);
            PhaseStats.end(PhaseStats.Phase.SPAWN_CANDIDATES, candidatesStart);
        }
        long tickingStart = PhaseStats.begin(PhaseStats.Phase.TICKING_CHUNKS);
        this.tessellate$chunkTickLists.fill(index,
            ((ChunkMapInvoker) this.chunkMap).tessellate$getVisibleChunks(), regional, unowned);
        PhaseStats.end(PhaseStats.Phase.TICKING_CHUNKS, tickingStart);
        return eligible;
    }

    @Unique
    private final org.texboobcat.tessellate.region.SpawnCandidates tessellate$spawnCandidates =
        new org.texboobcat.tessellate.region.SpawnCandidates();

    @Unique
    private final org.texboobcat.tessellate.region.ChunkTickLists tessellate$chunkTickLists =
        new org.texboobcat.tessellate.region.ChunkTickLists();

    @Unique
    private NaturalSpawner.SpawnState tessellate$createSpawnState(int spawnableChunks) {
        // Counts every mob of the level, chunk by chunk; no chunk comes or goes meanwhile.
        this.tessellate$countedChunks.clear();
        try (org.texboobcat.tessellate.region.MobCountBiomes biomes =
                org.texboobcat.tessellate.region.MobCountBiomes.forLevel(this.level)) {
            return NaturalSpawner.createState(spawnableChunks,
                biomes.watch(this.level.getAllEntities()), this::tessellate$countInChunk,
                new LocalMobCapCalculator(this.chunkMap));
        } finally {
            this.tessellate$countedChunks.clear();
        }
    }

    @Unique
    private final org.texboobcat.tessellate.region.ChunkMemo<LevelChunk> tessellate$countedChunks =
        new org.texboobcat.tessellate.region.ChunkMemo<>();

    @Unique
    private void tessellate$countInChunk(long chunkPos, Consumer<LevelChunk> consumer) {
        LevelChunk chunk = this.tessellate$countedChunks.get(chunkPos);
        if (chunk == null) {
            chunk = tessellate$getFullChunk(chunkPos);
            if (chunk == null) {
                return;
            }
            this.tessellate$countedChunks.put(chunkPos, chunk);
        }
        consumer.accept(chunk);
    }

    @Unique
    private boolean tessellate$canRunParallelSpawning(int spawnableChunks) {
        return Config.parallelNaturalSpawning && ParallelNaturalSpawner.parallelAllowed()
            && this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)
            && spawnableChunks > 0 && (this.spawnEnemies || this.spawnFriendlies);
    }

    @Unique
    @Nullable
    private ParallelNaturalSpawner.State tessellate$newParallelSpawnState(int spawnableChunks,
            NaturalSpawner.SpawnState spawnState) {
        try {
            return new ParallelNaturalSpawner.State(this.level, spawnableChunks, spawnState,
                this::tessellate$getFullChunk);
        } catch (Throwable failure) {
            VirtualMachineError fatal =
                org.texboobcat.tessellate.region.RegionWorkers.fatalError(failure);
            if (fatal != null) {
                throw fatal;
            }
            ParallelNaturalSpawner.failed();
            ParallelNaturalSpawner.degradeToSerial(
                "natural-spawn snapshot failed: " + failure, failure);
            TESSELLATE$LOGGER.error("tessellate: natural-spawn snapshot failed", failure);
            return null;
        }
    }

    @Unique
    private void tessellate$finishGlobalChunkWork(LevelRegionIndex index, List<LevelChunk> unowned,
                                                boolean chunksRunNormally) {
        if (chunksRunNormally
            && this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.CUSTOM_SPAWNERS,
                MainThreadBoundaries.globalSource(index.levelKey()), () -> {
                    for (net.minecraft.server.level.ServerPlayer player : this.level.players()) {
                        index.leaseChunk(player.chunkPosition().toLong());
                    }
                    this.level.tickCustomSpawners(this.spawnEnemies, this.spawnFriendlies);
                });
        }
        tessellate$broadcastChanged(index, null, MainThreadBoundaries.source(index.levelKey(), -1));
    }

    @Override
    public LevelRegionIndex.RegionalChunkWork tessellate$regionalChunkWork() {
        return this.tessellate$regionalChunkWork;
    }

    @Unique
    private void tessellate$tickChunkList(List<LevelChunk> source,
                                        LevelRegionIndex.RegionRun run,
                                        NaturalSpawner.SpawnState spawnState,
                                        org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks, long inhabitedDelta,
                                        boolean chunksRunNormally, int randomTickSpeed,
                                        boolean periodicSpawnTick, boolean spawnMobs) {
        if (!chunksRunNormally || source.isEmpty()) {
            return;
        }

        List<LevelChunk> chunks = tessellate$filterTickChunks(source, run);
        TickingChunks.shuffle(chunks, this.level.random);

        boolean mobSpawning = this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING);

        // One clock read per list, not per chunk (E4): per-chunk timing cost two clock reads and
        // three shared atomic updates for each of thousands of chunks a tick.
        long start = PhaseStats.begin(PhaseStats.Phase.CHUNK_TICKS);
        int ticked = 0;
        try {
            for (LevelChunk chunk : chunks) {
                if (tessellate$tickChunk(chunk, spawnState, eligibleChunks, inhabitedDelta,
                        randomTickSpeed, periodicSpawnTick, spawnMobs, mobSpawning)) {
                    ticked++;
                }
            }
        } catch (Throwable failure) {
            PhaseStats.failed(PhaseStats.Phase.CHUNK_TICKS);
            throw failure;
        } finally {
            PhaseStats.end(PhaseStats.Phase.CHUNK_TICKS, start);
            PhaseStats.addCalls(PhaseStats.Phase.CHUNK_TICKS, ticked - 1L);
        }
    }

    @Unique
    private List<LevelChunk> tessellate$filterTickChunks(List<LevelChunk> source,
                                                       @Nullable LevelRegionIndex.RegionRun run) {
        if (run == null || run.slice() < 0) {
            return source;
        }
        List<LevelChunk> chunks = new ArrayList<>(source.size());
        for (LevelChunk chunk : source) {
            if (run.includes(Long.hashCode(chunk.getPos().toLong()))) {
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    // Returns true if the chunk's blocks were ticked.
    @Unique
    private boolean tessellate$tickChunk(LevelChunk chunk, NaturalSpawner.SpawnState spawnState,
            org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks, long inhabitedDelta, int randomTickSpeed,
            boolean periodicSpawnTick, boolean spawnMobs, boolean mobSpawning) {
        ChunkPos pos = chunk.getPos();
        long key = pos.toLong();
        // 1.20.1 order: inhabited time, spawning and random ticks all need a player within 128
        // blocks, and only the random ticks also need the chunk's blocks to tick.
        if (!eligibleChunks.contains(key) || !this.level.isNaturalSpawningAllowed(pos)) {
            return false;
        }
        chunk.incrementInhabitedTime(inhabitedDelta);
        tessellate$spawnMobs(chunk, pos, spawnState, periodicSpawnTick, spawnMobs, mobSpawning);
        if (!this.level.shouldTickBlocksAt(key)) {
            return false;
        }
        this.level.tickChunk(chunk, randomTickSpeed);
        return true;
    }

    @Unique
    private void tessellate$spawnMobs(LevelChunk chunk, ChunkPos pos,
            NaturalSpawner.SpawnState spawnState, boolean periodicSpawnTick,
            boolean spawnMobs, boolean mobSpawning) {
        if (!spawnMobs || !mobSpawning || spawnState == null
            || !(this.spawnEnemies || this.spawnFriendlies)
            || !tessellate$border().isWithinBounds(pos)) {
            return;
        }
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.NATURAL_SPAWN_COMMITS,
                () -> tessellate$spawnForChunk(chunk, spawnState, periodicSpawnTick));
        } else {
            tessellate$spawnForChunk(chunk, spawnState, periodicSpawnTick);
        }
    }

    @Unique
    private boolean tessellate$runParallelNaturalSpawning(LevelRegionIndex index,
            Map<Integer, List<LevelChunk>> regional, List<LevelChunk> unowned,
            NaturalSpawner.SpawnState spawnState, ParallelNaturalSpawner.State parallelState,
            org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks, boolean periodicSpawnTick) {
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        List<Runnable> tasks = new ArrayList<>();
        tessellate$addSpawnTasks(index, regional, spawnState, parallelState, eligibleChunks,
            periodicSpawnTick, failures, tasks);

        tessellate$spawnUnowned(unowned, spawnState, parallelState, eligibleChunks,
            periodicSpawnTick, failures);
        long waitStart = PhaseStats.begin(PhaseStats.Phase.SPAWN_WAIT);
        try {
            RegionWorkers.runAllAndWait(tasks);
        } finally {
            PhaseStats.end(PhaseStats.Phase.SPAWN_WAIT, waitStart);
        }
        DeferredMainThreadWork.drain();

        return tessellate$parallelSpawningSucceeded(failures);
    }

    @Unique
    private void tessellate$addSpawnTasks(LevelRegionIndex index,
            Map<Integer, List<LevelChunk>> regional, NaturalSpawner.SpawnState spawnState,
            ParallelNaturalSpawner.State parallelState, org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks,
            boolean periodicSpawnTick, Queue<Throwable> failures, List<Runnable> tasks) {
        for (Region region : index.regionizer().regions()) {
            if (!index.regionIdle(region.id())) {
                continue;
            }
            int slice = region.sliceOn(index.serverTick());
            List<LevelChunk> source = regional.getOrDefault(region.id(), List.of());
            if (!org.texboobcat.tessellate.region.TickingChunks.mayHaveChunks(source)) {
                continue;
            }
            // The chunks are picked inside the task (mt.32): asking the holders and filtering by
            // eligibility and slice no longer runs on the main thread.
            tasks.add(tessellate$spawnTask(region, index, source, slice, eligibleChunks,
                spawnState, parallelState, periodicSpawnTick, failures));
        }
    }

    @Unique
    private Runnable tessellate$spawnTask(Region region, LevelRegionIndex index,
            List<LevelChunk> source, int slice, org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks,
            NaturalSpawner.SpawnState spawnState, ParallelNaturalSpawner.State parallelState,
            boolean periodicSpawnTick, Queue<Throwable> failures) {
        return () -> {
            RegionThreadContext.enter(region, index.levelKey(), index.level(),
                index.ownerLookup());
            long start = PhaseStats.begin(PhaseStats.Phase.NATURAL_SPAWNING);
            int count = 0;
            try {
                for (LevelChunk chunk : tessellate$spawnChunks(source, region, slice,
                        eligibleChunks)) {
                    count++;
                    tessellate$spawnForChunkParallel(chunk, spawnState, parallelState,
                        periodicSpawnTick);
                }
            } catch (Throwable failure) {
                ParallelNaturalSpawner.failed();
                PhaseStats.failed(PhaseStats.Phase.NATURAL_SPAWNING);
                failures.add(failure);
            } finally {
                PhaseStats.end(PhaseStats.Phase.NATURAL_SPAWNING, start);
                PhaseStats.addCalls(PhaseStats.Phase.NATURAL_SPAWNING, count - 1L);
                RegionThreadContext.exit();
            }
        };
    }

    @Unique
    private void tessellate$spawnUnowned(List<LevelChunk> unowned,
            NaturalSpawner.SpawnState spawnState, ParallelNaturalSpawner.State parallelState,
            org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks, boolean periodicSpawnTick, Queue<Throwable> failures) {
        long start = PhaseStats.begin(PhaseStats.Phase.NATURAL_SPAWNING);
        int count = 0;
        try {
            for (LevelChunk chunk : tessellate$spawnChunks(unowned, null, -1, eligibleChunks)) {
                count++;
                tessellate$spawnForChunkParallel(chunk, spawnState, parallelState,
                    periodicSpawnTick);
            }
        } catch (Throwable failure) {
            ParallelNaturalSpawner.failed();
            PhaseStats.failed(PhaseStats.Phase.NATURAL_SPAWNING);
            failures.add(failure);
        } finally {
            PhaseStats.end(PhaseStats.Phase.NATURAL_SPAWNING, start);
            PhaseStats.addCalls(PhaseStats.Phase.NATURAL_SPAWNING, count - 1L);
        }
    }

    @Unique
    private boolean tessellate$parallelSpawningSucceeded(Queue<Throwable> failures) {
        if (failures.isEmpty() && RegionTracker.parallelAllowed()
            && ParallelNaturalSpawner.parallelAllowed()) {
            return true;
        }
        for (Throwable failure : failures) {
            VirtualMachineError fatal =
                org.texboobcat.tessellate.region.RegionWorkers.fatalError(failure);
            if (fatal != null) {
                throw fatal;
            }
        }
        Throwable first = failures.peek();
        if (first != null) {
            ParallelNaturalSpawner.degradeToSerial(
                "natural spawning failed on a worker: " + first, first);
            TESSELLATE$LOGGER.error("tessellate: parallel natural spawning failed", first);
        }
        return false;
    }

    @Unique
    private List<LevelChunk> tessellate$spawnChunks(List<LevelChunk> source,
                                                  @Nullable Region region, int slice,
                                                  org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks) {
        List<LevelChunk> chunks = new ArrayList<>(source.size());
        net.minecraft.world.level.border.WorldBorder border = tessellate$border();
        for (LevelChunk chunk : source) {
            ChunkPos pos = chunk.getPos();
            if ((region == null || region.memberInSlice(
                    Long.hashCode(pos.toLong()), slice))
                && eligibleChunks.contains(pos.toLong())
                && this.level.isNaturalSpawningAllowed(pos)
                && border.isWithinBounds(pos)) {
                chunks.add(chunk);
            }
        }
        TickingChunks.shuffle(chunks, this.level.random);
        return chunks;
    }

    @Unique
    private void tessellate$spawnForChunkParallel(LevelChunk chunk,
                                                NaturalSpawner.SpawnState spawnState,
                                                ParallelNaturalSpawner.State parallelState,
                                                boolean periodicSpawnTick) {
        try {
            ParallelNaturalSpawner.run(parallelState,
                () -> tessellate$spawnForChunkUnmeasured(chunk, spawnState, periodicSpawnTick));
        } catch (ParallelNaturalSpawner.UnloadedChunk skipped) {
            ParallelNaturalSpawner.recordSkippedChunk();
        }
    }

    @Unique
    private void tessellate$finishChunkFallback(Map<Integer, List<LevelChunk>> regional,
            List<LevelChunk> unowned, LevelRegionIndex index,
            NaturalSpawner.SpawnState spawnState, org.texboobcat.tessellate.region.SpawnEligibility eligibleChunks,
            long inhabitedDelta, int randomTickSpeed, boolean periodicSpawnTick,
            boolean spawnMobs) {
        for (Region region : index.regionizer().regions()) {
            int slice = region.sliceOn(index.serverTick());
            LevelRegionIndex.RegionRun run = new LevelRegionIndex.RegionRun(region,
                Math.max(1, region.tickDivisor()), slice);
            tessellate$tickChunkList(regional.getOrDefault(region.id(), List.of()), run, spawnState,
                eligibleChunks, inhabitedDelta, true, randomTickSpeed, periodicSpawnTick,
                spawnMobs);
        }
        tessellate$tickChunkList(unowned, null, spawnState, eligibleChunks, inhabitedDelta, true,
            randomTickSpeed, periodicSpawnTick, spawnMobs);
        if (this.level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.CUSTOM_SPAWNERS,
                MainThreadBoundaries.globalSource(index.levelKey()),
                () -> this.level.tickCustomSpawners(
                    this.spawnEnemies, this.spawnFriendlies));
        }
        for (Region region : index.regionizer().regions()) {
            tessellate$broadcastChanged(index, region,
                MainThreadBoundaries.source(index.levelKey(), region.id()));
        }
        tessellate$broadcastChanged(index, null, MainThreadBoundaries.source(index.levelKey(), -1));
        if (!RegionTracker.parallelAllowed()) {
            index.drainCapturedScheduledFallback();
        }
        this.tessellate$regionalChunkWork = new LevelRegionIndex.RegionalChunkWork(
            run -> { }, () -> { }, region -> { }, () -> { });
    }

    @Unique
    private void tessellate$spawnForChunk(LevelChunk chunk, NaturalSpawner.SpawnState spawnState,
                                       boolean periodicSpawnTick) {
        PhaseStats.measure(PhaseStats.Phase.NATURAL_SPAWNING,
            () -> tessellate$spawnForChunkUnmeasured(chunk, spawnState, periodicSpawnTick));
    }

    // The spawn task measures its whole list once (E4).
    @Unique
    private void tessellate$spawnForChunkUnmeasured(LevelChunk chunk,
            NaturalSpawner.SpawnState spawnState, boolean periodicSpawnTick) {
        NaturalSpawner.spawnForChunk(this.level, chunk, spawnState, this.spawnFriendlies,
            this.spawnEnemies, periodicSpawnTick);
    }

    @Unique
    private void tessellate$getFullChunk(long chunkPos, Consumer<LevelChunk> consumer) {
        ChunkHolder holder = this.tessellate$getVisibleChunkIfPresent(chunkPos);
        if (holder != null) {
            holder.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK).left()
                .ifPresent(consumer);
        }
    }

    @Unique
    @Nullable
    private LevelChunk tessellate$getFullChunk(long chunkPos) {
        ChunkHolder holder = this.tessellate$getVisibleChunkIfPresent(chunkPos);
        if (holder == null) {
            return null;
        }
        return holder.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK)
            .left().orElse(null);
    }

    @Unique
    private net.minecraft.world.level.border.WorldBorder tessellate$border() {
        net.minecraft.world.level.border.WorldBorder border = this.tessellate$border;
        return border != null ? border : this.level.getWorldBorder();
    }

    // A loaded chunk that does not tick records changes only when a mod (C2ME's no-tick view
    // distance) lets it; send those too with the full chunk, as C2ME's redirect of vanilla's
    // broadcast does (review-mt21 R1).
    @Unique
    private static void tessellate$sendChanges(ChunkHolder holder) {
        LevelChunk chunk = holder.getTickingChunk();
        if (chunk == null) {
            chunk = holder.getFullChunkFuture().getNow(ChunkHolder.UNLOADED_LEVEL_CHUNK)
                .left().orElse(null);
        }
        if (chunk != null) {
            holder.broadcastChanges(chunk);
        }
    }

    // Sends block changes for the chunks of one region (or, with region null, of no region):
    // only holders that recorded a change are visited (P2). Main thread, after the
    // region has finished.
    @Unique
    private void tessellate$broadcastChanged(LevelRegionIndex index, @Nullable Region region,
                                           String source) {
        if (this.tessellate$changedHolders.isEmpty()) {
            return;
        }
        MainThreadBoundaries.measure(
            MainThreadBoundaries.Boundary.CHUNK_PLAYER_BROADCASTS, source, () -> {
                java.util.Iterator<ChunkHolder> holders = this.tessellate$changedHolders.iterator();
                while (holders.hasNext()) {
                    ChunkHolder holder = holders.next();
                    long pos = holder.getPos().toLong();
                    boolean mine = region != null
                        ? region.ownsChunkLong(pos)
                        : index.regionizer().regionForChunkLong(pos) == null;
                    if (!mine) {
                        continue;
                    }
                    holders.remove();
                    tessellate$sendChanges(holder);
                }
            }
        );
    }

    @Inject(
        method = "getChunk(IILnet/minecraft/world/level/chunk/ChunkStatus;Z)"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;",
        at = @At("HEAD"),
        cancellable = true)
    private void tessellate$workerChunkRead(int x, int z, ChunkStatus status, boolean load,
                                         CallbackInfoReturnable<ChunkAccess> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            if (RegionTracker.shuttingDown() && Thread.currentThread() != this.mainThread) {
                if (tessellate$askTheLandInTheMaking(x, z, status, load, cir)) {
                    return;
                }
                cir.setReturnValue(org.texboobcat.tessellate.region.StoppingRequests.ask(
                    this.mainThread, () -> getChunk(x, z, status, load)));
                return;
            }
            if (Thread.currentThread() != this.mainThread) {
                tessellate$askTheLandInTheMaking(x, z, status, load, cir);
                return;
            }
            tessellate$waitInsteadOfBlocking(x, z, status, load);
            return;
        }

        cir.setReturnValue(tessellate$getChunkForWorker(x, z, status, load));
    }

    @Unique
    private boolean tessellate$askTheLandInTheMaking(int x, int z, ChunkStatus status,
            boolean load, CallbackInfoReturnable<ChunkAccess> cir) {
        // "Only if it is loaded" gets nothing for land that isn't finished.
        if (!load && status == ChunkStatus.FULL
                && org.texboobcat.tessellate.region.LandInTheMaking.unfinishedHere(
                    this.level, x, z)) {
            cir.setReturnValue(null);
            return true;
        }
        ChunkAccess chunk = org.texboobcat.tessellate.region.LandInTheMaking.answer(
            this.level, x, z, status);
        if (chunk == null) {
            return false;
        }
        cir.setReturnValue(chunk);
        return true;
    }

    // Main thread, during an edge entity's rerun (ChunkWait): a full chunk that is not loaded gets
    // a loading ticket, and the entity's tick stops here for this server tick. Asking for the
    // chunk itself (getChunkFuture) would block: on the server thread it waits (mt.41).
    @Unique
    private void tessellate$waitInsteadOfBlocking(int x, int z, ChunkStatus status, boolean load) {
        if (!load || status != ChunkStatus.FULL
                || !org.texboobcat.tessellate.region.ChunkWait.active()) {
            return;
        }
        if (tessellate$getFullChunk(ChunkPos.asLong(x, z)) != null) {
            return;
        }
        ChunkPos pos = new ChunkPos(x, z);
        this.distanceManager.addTicket(
            org.texboobcat.tessellate.region.ChunkWait.LOADING, pos,
            net.minecraft.server.level.ChunkLevel.byStatus(ChunkStatus.FULL), pos);
        throw org.texboobcat.tessellate.region.ChunkWait.waiting(x, z);
    }

    // Vanilla rejects every off-thread getChunkNow call before checking loaded chunks.
    @Inject(method = "getChunkNow", at = @At("HEAD"), cancellable = true)
    private void tessellate$workerChunkNow(int x, int z,
            CallbackInfoReturnable<LevelChunk> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ChunkAccess chunk = tessellate$getChunkForWorker(x, z, ChunkStatus.FULL, false);
        cir.setReturnValue(chunk instanceof LevelChunk levelChunk ? levelChunk : null);
    }

    // The future API otherwise queues getChunkFutureMainThread, which can re-enter
    // DistanceManager while the server thread is already draining its priority graph.
    @Inject(method = "getChunkFuture", at = @At("HEAD"), cancellable = true)
    private void tessellate$workerChunkFuture(int x, int z, ChunkStatus status, boolean load,
            CallbackInfoReturnable<CompletableFuture<Either<ChunkAccess,
                ChunkHolder.ChunkLoadingFailure>>> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ChunkAccess chunk = tessellate$getChunkForWorker(x, z, status, load);
        cir.setReturnValue(chunk == null
            ? ChunkHolder.UNLOADED_CHUNK_FUTURE
            : CompletableFuture.completedFuture(Either.left(chunk)));
    }

    @Override
    @Nullable
    public ChunkAccess tessellate$getChunkForWorker(int x, int z, ChunkStatus status,
                                                    boolean load) {
        long chunkPos = ChunkPos.asLong(x, z);
        // An entity reading a chunk that another worker is ticking reruns on the main thread
        // instead of reading half-updated state.
        if (org.texboobcat.tessellate.region.EntityMainThreadRetry.handles()
            && Ownership.ownedByAnotherRegion(this.level, chunkPos)) {
            throw org.texboobcat.tessellate.region.EntityMainThreadRetry.foreign(x, z);
        }
        Ownership.audit(this.level, chunkPos, Ownership.Mode.READ, RegionTracker.violations());
        ChunkAccess chunk = tessellate$presentChunkForWorker(chunkPos, status);
        if (chunk != null) {
            return chunk;
        }

        // A requested load would block this worker on the main thread, which is waiting for it.
        if (load) {
            tessellate$refuseLoad(x, z, status);
        }
        return null;
    }

    // The chunk if it is present, from this worker's chunk cache when it can be.
    @Unique
    @Nullable
    private ChunkAccess tessellate$presentChunkForWorker(long chunkPos, ChunkStatus status) {
        org.texboobcat.tessellate.region.WorkerChunkCache<LevelChunk> cache =
            tessellate$chunkCache(status);
        long epoch = org.texboobcat.tessellate.region.RegionWorkers.barrierEpoch();
        LevelChunk cached = cache == null ? null : cache.get(this.level, chunkPos, epoch);
        if (cached != null) {
            return cached;
        }
        ChunkHolder holder = this.tessellate$getVisibleChunkIfPresent(chunkPos);
        ChunkAccess chunk = holder == null ? null : tessellate$chunkIfPresent(holder, status);
        if (cache != null && chunk instanceof LevelChunk levelChunk) {
            cache.put(this.level, chunkPos, levelChunk, epoch);
        }
        return chunk;
    }

    @Unique
    @Nullable
    private static ChunkAccess tessellate$chunkIfPresent(ChunkHolder holder, ChunkStatus status) {
        return holder.getFutureIfPresent(status).getNow(ChunkHolder.UNLOADED_CHUNK).left()
            .orElse(null);
    }

    // This worker's chunk cache, for full-chunk reads in barrier mode only.
    @Unique
    @Nullable
    private static org.texboobcat.tessellate.region.WorkerChunkCache<LevelChunk>
            tessellate$chunkCache(ChunkStatus status) {
        if (status != ChunkStatus.FULL || Config.asyncRegionLoops
            || !org.texboobcat.tessellate.region.WorkerChunkCache.ENABLED
            || !(Thread.currentThread()
                instanceof org.texboobcat.tessellate.region.RegionWorkers.WorkerThread worker)) {
            return null;
        }
        return worker.chunkCache();
    }

    @Unique
    private static void tessellate$refuseLoad(int x, int z, ChunkStatus status) {
        if (ParallelNaturalSpawner.active()) {
            throw new ParallelNaturalSpawner.UnloadedChunk(x, z, status);
        } else if (org.texboobcat.tessellate.region.EntityMainThreadRetry.handles()) {
            throw org.texboobcat.tessellate.region.EntityMainThreadRetry.miss(x, z, status);
        }
        RegionTracker.reportUnavailableChunk(x, z, status);
    }

    @Unique
    @Nullable
    private ChunkHolder tessellate$getVisibleChunkIfPresent(long chunkPos) {
        return ((ChunkMapInvoker) this.chunkMap).tessellate$getVisibleChunkIfPresent(chunkPos);
    }
}
