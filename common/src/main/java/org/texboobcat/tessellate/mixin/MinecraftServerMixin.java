package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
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
            MinecraftServer server = (MinecraftServer) (Object) this;
            org.texboobcat.tessellate.command.TessellateCommand.notifyOperators(server);
            if (server.getTickCount() % 200 == 0) {
                org.texboobcat.tessellate.region.EntityMainThreadRetry.pruneExpired();
                org.texboobcat.tessellate.region.ChunkWait.prune();
            }
        }
    }

    // The server's profiler is stack-based and mob AI reaches it without asking the level, so
    // workers get the one that records nothing here as well (LevelMixin does the same).
    @Inject(method = "getProfiler", at = @At("HEAD"), cancellable = true)
    private void tessellate$workerProfiler(
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<
                net.minecraft.util.profiling.ProfilerFiller> cir) {
        if (RegionWorkers.isWorkerThread()) {
            cir.setReturnValue(net.minecraft.util.profiling.InactiveProfiler.INSTANCE);
        }
    }

    @WrapMethod(method = "saveAllChunks")
    private boolean tessellate$runSaveBoundary(boolean suppressLogs, boolean flush, boolean force,
                                            Operation<Boolean> original) {
        if (Config.regionsEnabled && !RegionWorkers.isWorkerThread()) {
            return MainThreadBoundaries.call(MainThreadBoundaries.Boundary.SAVE_BARRIER,
                "global/main", () -> {
                    if (RegionTracker.shuttingDown()) {
                        tessellate$drainWhileStopping();
                    } else {
                        RegionTracker.quiesceAndDrain();
                    }
                    return original.call(suppressLogs, flush, force);
                });
        }
        return original.call(suppressLogs, flush, force);
    }

    // Vanilla's save must still run, whatever the drain throws, out-of-memory included: it is
    // what keeps players and chunks. Vanilla also tries to save after such an error.
    @Unique
    private static void tessellate$drainWhileStopping() {
        try {
            RegionTracker.quiesceAndDrain();
        } catch (Throwable failure) {
            TESSELLATE$LOGGER.error("tessellate: draining queued work failed while stopping; "
                + "saving anyway", failure);
        }
    }

    @WrapMethod(method = "stopServer")
    private void tessellate$runShutdownBoundary(Operation<Void> original) {
        if (Config.regionsEnabled && !RegionWorkers.isWorkerThread()) {
            RegionTracker.beginShutdown();
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.SHUTDOWN_BARRIER,
                "global/main", () -> {
                    tessellate$drainWhileStopping();
                    try {
                        original.call();
                    } catch (Throwable failure) {
                        tessellate$saveAfterFailedStop(failure);
                        throw failure;
                    }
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

    @Shadow
    private PlayerList playerList;

    @Shadow
    public abstract boolean saveAllChunks(boolean suppressLogs, boolean flush, boolean force);

    // A mod that throws when it hears of the stop ends it before vanilla has saved anything.
    @Unique
    private void tessellate$saveAfterFailedStop(Throwable failure) {
        if (this.tessellate$levelsClosing || this.playerList == null) {
            return;
        }
        TESSELLATE$LOGGER.error("tessellate: stopping the server failed before it was done; "
            + "saving players and worlds", failure);
        try {
            this.playerList.saveAll();
            this.saveAllChunks(false, true, false);
        } catch (Throwable second) {
            TESSELLATE$LOGGER.error("tessellate: that save failed too", second);
        }
    }

    @Shadow
    public abstract Iterable<ServerLevel> getAllLevels();

    // The server thread, once it begins to close the levels: their chunk systems are gone then.
    @Unique
    private boolean tessellate$levelsClosing;

    @Shadow
    protected long nextTickTime;

    @Unique
    private static final long TESSELLATE$STUCK_MILLIS = 5000L;
    @Unique
    private static final long TESSELLATE$SERVE_MILLIS = 100L;

    // When the next round of serving chunks may begin, and when the current one ends (0: none).
    @Unique
    private long tessellate$nextServe;
    @Unique
    private long tessellate$serveUntil;

    // Adrenaline waits, when the server stops, for the terrain jobs still running. A job of the
    // Villages & Pillages mod asks the server for a chunk, which only the server thread can hand
    // out, and vanilla does not serve such asks outside a tick's own time: both wait for ever and
    // nothing is saved. StoppingRequests answers what is asked during the stop. For what was asked
    // before it, a server that has waited five seconds serves the chunk systems for a moment, and
    // again every five seconds. Not sooner and not all the time: serving also starts new terrain
    // jobs, so the wait for them would go on until all terrain is made (a minute and more).
    @ModifyReturnValue(method = "pollTaskInternal", at = @At("RETURN"))
    private boolean tessellate$serveChunksWhileStopping(boolean ranOne) {
        if (ranOne || this.tessellate$levelsClosing || !RegionTracker.shuttingDown()) {
            return ranOne;
        }
        long now = Util.getMillis();
        if (now - this.nextTickTime < TESSELLATE$STUCK_MILLIS || now < this.tessellate$nextServe) {
            return false;
        }
        if (this.tessellate$serveUntil == 0L) {
            this.tessellate$serveUntil = now + TESSELLATE$SERVE_MILLIS;
        }
        if (now < this.tessellate$serveUntil) {
            return tessellate$serveOneChunkTask();
        }
        this.tessellate$serveUntil = 0L;
        this.tessellate$nextServe = now + TESSELLATE$STUCK_MILLIS;
        return false;
    }

    @Unique
    private boolean tessellate$serveOneChunkTask() {
        for (ServerLevel level : getAllLevels()) {
            if (level.getChunkSource().pollTask()) {
                return true;
            }
        }
        return false;
    }

    @Inject(method = "stopServer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;close()V"))
    private void tessellate$noteLevelsClosing(CallbackInfo ci) {
        this.tessellate$levelsClosing = true;
    }
}
