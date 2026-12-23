package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.SharedStateHandoff;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

// Feeds entity-ticking status changes to the regionizer as they happen.
//
// Replaces the full rescan, which was O(loaded chunks) every tick. That measured 0.22 ms at
// 137 ticking chunks and 0.55 ms at 361, about 1.5 us per loaded chunk. A real server with
// 5,000 to 10,000 loaded chunks would have paid 7 to 15 ms per tick just to notice that nothing
// had changed.
//
// onFullChunkStatusChange is called for both promotion and demotion, in each case with
// the status the chunk is moving to, and both paths run on the main thread
// (ChunkHolder.updateFutures is driven by ChunkMap.mainThreadExecutor). The
// regionizer only queues here; the queue is applied in LevelRegionIndex.tick.
//
// A periodic full rescan still runs as a self-heal and cross-checks this path, so a missed
// transition surfaces as a logged discrepancy rather than as a silently wrong region map.
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {

    @Shadow
    @Final
    ServerLevel level;

    @Shadow
    @Final
    private it.unimi.dsi.fastutil.longs.LongSet chunksToEagerlySave;

    // Chunks that region workers marked unsaved, waiting for the main thread to record them.
    @Unique
    private final Queue<ChunkPos> tessellate$workerUnsaved = new ConcurrentLinkedQueue<>();

    // LevelChunk.markUnsaved calls this the first time a chunk becomes unsaved, which happens
    // whenever a block or block entity changes. Vanilla adds the chunk to a plain
    // LongLinkedOpenHashSet. Two region workers adding at the same moment corrupt that set, and
    // the next add or the next eager save then throws ArrayIndexOutOfBoundsException. Workers
    // queue the chunk here instead, and the main thread copies the queue into the set before it
    // reads the set.
    @Inject(method = "setChunkUnsaved", at = @At("HEAD"), cancellable = true)
    private void tessellate$queueWorkerUnsaved(ChunkPos pos, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        this.tessellate$workerUnsaved.add(pos);
        SharedStateHandoff.recordQueuedUnsavedChunk();
        ci.cancel();
    }

    @Inject(method = "saveChunksEagerly", at = @At("HEAD"))
    private void tessellate$drainWorkerUnsaved(java.util.function.BooleanSupplier hasMoreTime,
                                             CallbackInfo ci) {
        ChunkPos pos;
        while ((pos = this.tessellate$workerUnsaved.poll()) != null) {
            this.chunksToEagerlySave.add(pos.pack());
        }
    }

    @Inject(method = "onFullChunkStatusChange", at = @At("HEAD"))
    private void tessellate$trackEntityTicking(ChunkPos chunkPos, FullChunkStatus status, CallbackInfo ci) {
        boolean ticking = status.isOrAfter(FullChunkStatus.ENTITY_TICKING);
        long pos = chunkPos.pack();
        if (RegionWorkers.isWorkerThread()) {
            // The region map only changes on the main thread. Vanilla never sends a status change
            // from a worker; if a mod does, the map is updated after the region phase.
            if (TESSELLATE$STATUS_WARNED.compareAndSet(false, true)) {
                org.slf4j.LoggerFactory.getLogger(ChunkMapMixin.class).warn(
                    "tessellate: a chunk status change arrived on a region worker; the region "
                        + "map is updated after the region phase", new Throwable("caller"));
            }
            net.minecraft.server.level.ServerLevel level = this.level;
            org.texboobcat.tessellate.region.DeferredMainThreadWork.deferGlobal(
                org.texboobcat.tessellate.region.MainThreadBoundaries.Boundary.CHUNK_TICKETS,
                () -> RegionTracker.onChunkStatusChange(level, pos, ticking));
            return;
        }
        RegionTracker.onChunkStatusChange(this.level, pos, ticking);
    }

    @org.spongepowered.asm.mixin.Unique
    private static final java.util.concurrent.atomic.AtomicBoolean TESSELLATE$STATUS_WARNED =
        new java.util.concurrent.atomic.AtomicBoolean();

    // Autosave is opportunistic. If the candidate's region is still finishing an asynchronous
    // tick, retry it later instead of turning autosave into a main-thread wait.
    @Inject(method = "saveChunkIfNeeded", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferBusyAutosave(ChunkHolder holder, long now,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !RegionWorkers.anyTaskInFlight()) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(this.level);
        if (index != null && !index.chunkIdle(holder.getPos().pack())) {
            RegionTracker.recordDeferredAutosave();
            cir.setReturnValue(false);
        }
    }

    // Direct saves include vanilla unload and compatibility fallbacks. Lease only the owning
    // region; ordinary autosave reaches here only after the non-blocking idle check above.
    @Inject(method = "save", at = @At("HEAD"))
    private void tessellate$leaseChunkSave(ChunkAccess chunk,
                                         CallbackInfoReturnable<Boolean> cir) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(this.level);
        if (index != null) {
            index.leaseChunk(chunk.getPos().pack());
        }
    }
}
