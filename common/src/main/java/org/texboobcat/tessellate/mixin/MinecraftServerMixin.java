package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

// Save snapshots are rare global boundaries and must not observe a half-ticked region.
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {

    @Unique
    private static final Logger TESSELLATE$LOGGER = LogUtils.getLogger();

    // Vanilla calls tickServer every 50 ms, paused or not; the stall watchdog watches for gaps.
    @Inject(method = "tickServer", at = @At("HEAD"))
    private void tessellate$heartbeat(java.util.function.BooleanSupplier haveTime,
                                      CallbackInfo ci) {
        org.texboobcat.tessellate.diag.StallWatchdog.heartbeat();
        if (Config.regionsEnabled) {
            org.texboobcat.tessellate.command.TessellateCommand.notifyOperators(
                (MinecraftServer) (Object) this);
        }
    }

    @WrapMethod(method = "saveAllChunks")
    private boolean tessellate$runSaveBoundary(boolean suppressLogs, boolean flush, boolean force,
                                            Operation<Boolean> original) {
        if (Config.regionsEnabled && !RegionWorkers.isWorkerThread()) {
            return MainThreadBoundaries.call(MainThreadBoundaries.Boundary.SAVE_BARRIER,
                "global/main", () -> {
                    try {
                        RegionTracker.quiesceAndDrain();
                    } catch (RuntimeException failure) {
                        if (!RegionTracker.shuttingDown()) {
                            throw failure;
                        }
                        TESSELLATE$LOGGER.error("tessellate: draining queued work failed while "
                            + "stopping; saving anyway", failure);
                    }
                    return original.call(suppressLogs, flush, force);
                });
        }
        return original.call(suppressLogs, flush, force);
    }

    @WrapMethod(method = "stopServer")
    private void tessellate$runShutdownBoundary(Operation<Void> original) {
        if (Config.regionsEnabled && !RegionWorkers.isWorkerThread()) {
            RegionTracker.beginShutdown();
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.SHUTDOWN_BARRIER,
                "global/main", () -> {
                    try {
                        RegionTracker.quiesceAndDrain();
                    } catch (RuntimeException failure) {
                        // Vanilla's save must still run; it is what keeps players and chunks.
                        TESSELLATE$LOGGER.error("tessellate: draining queued work failed while "
                            + "stopping; saving anyway", failure);
                    }
                    original.call();
                });
            MainThreadBoundaries.Snapshot shutdown = MainThreadBoundaries.snapshot(
                MainThreadBoundaries.Boundary.SHUTDOWN_BARRIER);
            TESSELLATE$LOGGER.info("tessellate: shutdown boundary complete; calls={}, main={} ms, "
                    + "deferred pending={}", shutdown.directCalls(),
                shutdown.mainNanos() / 1_000_000.0,
                org.texboobcat.tessellate.region.DeferredMainThreadWork.pendingCount());
            return;
        }
        original.call();
    }
}
