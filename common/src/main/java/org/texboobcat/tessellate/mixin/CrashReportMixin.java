package org.texboobcat.tessellate.mixin;

import net.minecraft.CrashReport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;
import org.texboobcat.tessellate.region.RegionWorkers;

// An entity or block entity that asks a worker for an unloaded or foreign chunk throws a Miss so
// its tick reruns on the main thread. Vanilla's tick guards (Level.guardEntityTick,
// BoundTickingBlockEntity.tick) catch it and build a crash report before our handler takes the
// Miss out again, and the report's system section asks the operating system for hardware and
// process details: about 60 to 90 ms each on Windows (q30, the cause of the travel spikes). The
// Miss leaves before any report is built; real failures still get theirs. The same goes for
// a main-thread rerun that stops to wait for a chunk (ChunkWait).
@Mixin(CrashReport.class)
public abstract class CrashReportMixin {

    @Inject(method = "forThrowable", at = @At("HEAD"))
    private static void tessellate$noReportForAChunkMiss(Throwable failure, String title,
                                                        CallbackInfoReturnable<CrashReport> cir) {
        if (org.texboobcat.tessellate.region.ChunkWait.active()
                && !RegionWorkers.isWorkerThread()) {
            org.texboobcat.tessellate.region.ChunkWait.Waiting waiting =
                org.texboobcat.tessellate.region.ChunkWait.find(failure);
            if (waiting != null) {
                throw waiting;
            }
        }
        if (RegionWorkers.isWorkerThread() && EntityMainThreadRetry.handles()) {
            EntityMainThreadRetry.Miss miss = EntityMainThreadRetry.find(failure);
            if (miss != null) {
                throw miss;
            }
        }
    }
}
