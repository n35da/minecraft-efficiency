package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.thread.BlockableEventLoop;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.StoppingRequests;

import java.util.concurrent.atomic.AtomicBoolean;

// The server's event loops all run on the main thread. In the default barrier mode that thread is
// waiting for the region workers, so a worker that waits for one of these loops (executeBlocking)
// would hang the server until the watchdog kills it. Inside an entity, block-entity or block
// tick, that tick reruns on the main thread, where vanilla runs the task directly. Anywhere else
// the task is queued for the main thread and the caller goes on without waiting; the first such
// caller is logged.
@Mixin(BlockableEventLoop.class)
public abstract class BlockableEventLoopMixin {

    @Unique
    private static final Logger TESSELLATE$LOGGER = LogUtils.getLogger();
    @Unique
    private static final AtomicBoolean TESSELLATE$WARNED = new AtomicBoolean();

    // Every event loop of the server thread, the server's own and each level's chunk loop, answers
    // what other threads ask while the server stops (StoppingRequests).
    @Inject(method = "pollTask", at = @At("HEAD"), cancellable = true)
    private void tessellate$answerWhileStopping(CallbackInfoReturnable<Boolean> cir) {
        if (RegionTracker.shuttingDown() && StoppingRequests.answerOne()) {
            cir.setReturnValue(true);
        }
    }

    // A mod asks the server whether it is on the server's thread to tell the server's side from the
    // client's. A region worker is on the server's side: told otherwise, Sophisticated Backpacks
    // put what a hopper brought into the client's throwaway copy of a backpack, and Open Parties
    // and Claims let everything pass in a claim.
    @ModifyReturnValue(method = "isSameThread", at = @At("RETURN"))
    private boolean tessellate$aWorkerIsTheServer(boolean original) {
        return original
            || RegionWorkers.isWorkerThread() && (Object) this instanceof MinecraftServer;
    }

    // A task that a worker gives the server still waits for the main thread.
    @WrapOperation(method = "scheduleExecutables", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/util/thread/BlockableEventLoop;isSameThread()Z"))
    private boolean tessellate$tasksWaitForTheMainThread(BlockableEventLoop<?> loop,
                                                         Operation<Boolean> original) {
        return !RegionWorkers.isWorkerThread() && original.call(loop);
    }

    @Inject(method = "executeBlocking", at = @At("HEAD"), cancellable = true)
    private void tessellate$neverWaitOnAWorker(Runnable runnable, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread() || Config.asyncRegionLoops) {
            return;
        }
        if (EntityMainThreadRetry.handles()) {
            throw EntityMainThreadRetry.mainThreadOnly(0, 0, "a main-thread task it waited for,");
        }
        if (TESSELLATE$WARNED.compareAndSet(false, true)) {
            TESSELLATE$LOGGER.warn("tessellate: a region worker asked to wait for a main-thread "
                + "task; it was queued instead, because the main thread is waiting for the "
                + "workers", new Throwable("caller"));
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            runnable);
        ci.cancel();
    }
}
