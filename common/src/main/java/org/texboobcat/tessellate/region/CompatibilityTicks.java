package org.texboobcat.tessellate.region;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import javax.annotation.Nullable;
import java.util.function.Consumer;

/** Internal routing for whole-tick compatibility fallbacks. */
public final class CompatibilityTicks {

    private static final Object ENTITY_TICK_LOCK = new Object();
    private static volatile boolean remoteEntitySerialization;

    private CompatibilityTicks() {
    }

    public static void tickEntity(Entity entity, Consumer<Entity> consumer) {
        EntityType<?> type = entity.getType();
        Runnable tick = () -> runEntityTick(() -> runAsSubject(type, () -> consumer.accept(entity),
            failure -> entityTickFailure(
                BuiltInRegistries.ENTITY_TYPE.getKey(type).toString(), failure)));
        if (deferEntity(type, tick) || deferPlayerOutsideLoadedChunks(entity, tick)) {
            return;
        }
        if (RegionWorkers.isWorkerThread() && EntityMainThreadRetry.isSticky(entity)) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, tick);
            return;
        }
        try {
            tick.run();
        } catch (EntityMainThreadRetry.Miss miss) {
            // The tick asked for an unloaded chunk; run it again where the chunk can load.
            EntityMainThreadRetry.record(entity, miss);
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
                () -> {
                    if (!entity.isRemoved()) {
                        tick.run();
                    }
                });
        }
    }

    // A player teleported or moved into chunks that are still loading would make its tick ask
    // for an unloaded chunk, which a worker cannot fetch; until now that moved every player to
    // the main thread for the rest of the session. Only this player's tick moves instead, and
    // only while the 3x3 chunks around it are not all loaded.
    static boolean deferPlayerOutsideLoadedChunks(Entity entity, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()
                || !(entity instanceof net.minecraft.server.level.ServerPlayer player)
                || !(player.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return false;
        }
        var chunkMap = (org.texboobcat.tessellate.mixin.ChunkMapInvoker)
            level.getChunkSource().chunkMap;
        int cx = net.minecraft.core.SectionPos.blockToSectionCoord(player.getBlockX());
        int cz = net.minecraft.core.SectionPos.blockToSectionCoord(player.getBlockZ());
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var holder = chunkMap.tessellate$getVisibleChunkIfPresent(
                    net.minecraft.world.level.ChunkPos.pack(cx + dx, cz + dz));
                if (holder == null || holder.getChunkIfPresent(
                        net.minecraft.world.level.chunk.status.ChunkStatus.FULL) == null) {
                    PLAYERS_DEFERRED.increment();
                    DeferredMainThreadWork.deferGlobal(
                        MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, tick);
                    return true;
                }
            }
        }
        return false;
    }

    private static final java.util.concurrent.atomic.LongAdder PLAYERS_DEFERRED =
        new java.util.concurrent.atomic.LongAdder();

    public static long playerTicksDeferredForLoading() {
        return PLAYERS_DEFERRED.sum();
    }

    static void resetCounters() {
        PLAYERS_DEFERRED.reset();
    }

    // Runs one tick with the ticking type recorded on the region binding, so the ownership audit
    // can name it. On a worker, a failure first tries to move just that type to the main thread:
    // the failing entity's tick for this server tick is lost, as it would be if the server had
    // crashed, but later ticks of the type run on the main thread and the rest of the region keeps
    // ticking. Otherwise the failure is wrapped with the type id, as before.
    private static void runAsSubject(Object subject, Runnable tick,
                                     java.util.function.Function<Throwable, RuntimeException> wrap) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        Object previous = binding == null ? null : binding.enterSubject(subject);
        try {
            tick.run();
        } catch (RuntimeException | Error failure) {
            onTickFailure(subject, failure, wrap);
        } finally {
            if (binding != null) {
                binding.exitSubject(previous);
            }
        }
    }

    private static void onTickFailure(Object subject, Throwable failure,
                                      java.util.function.Function<Throwable, RuntimeException> wrap) {
        if (!RegionWorkers.isWorkerThread()) {
            throwUnchecked(failure);
        }
        rethrowEntityChunkMiss(subject, failure);
        // A failure inside a shared collection is a data race, not a fault of this type. Moving
        // the type to the main thread would replay its tick against the corrupted collection, so
        // stop parallel ticking instead and let the failure reach the region tick's handler.
        String race = SharedStateHandoff.describeRace(failure);
        if (race != null) {
            SharedStateHandoff.recordRace(race);
            RegionTracker.degradeToSerial("a region worker hit a likely data race on shared "
                + "state (" + race + "); the rest of this session ticks serially", failure);
            throw wrap.apply(failure);
        }
        if (failure instanceof RuntimeException && TypeFallback.demoteSubject(subject,
                "tick threw " + failure.getClass().getSimpleName(), failure)) {
            return;
        }
        throw wrap.apply(failure);
    }

    // An entity tick that asked for an unloaded chunk is run again on the main thread by
    // tickEntity; pass the miss up to it unwrapped (vanilla's guard may have wrapped it).
    private static void rethrowEntityChunkMiss(Object subject, Throwable failure) {
        if (subject instanceof net.minecraft.world.entity.EntityType<?>
                || subject instanceof BlockEntityType<?>) {
            EntityMainThreadRetry.Miss miss = EntityMainThreadRetry.find(failure);
            if (miss != null) {
                throw miss;
            }
        }
    }

    private static void throwUnchecked(Throwable failure) {
        if (failure instanceof Error error) {
            throw error;
        }
        throw (RuntimeException) failure;
    }

    static RuntimeException entityTickFailure(String entityTypeId, Throwable failure) {
        return new TickFailure(entityTypeId, null, failure);
    }

    static RuntimeException blockEntityTickFailure(String blockEntityTypeId, Throwable failure) {
        return new TickFailure(null, blockEntityTypeId, failure);
    }

    @Nullable
    public static String failedEntityTypeId(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TickFailure tickFailure) {
                return tickFailure.entityTypeId;
            }
        }
        return null;
    }

    @Nullable
    public static String failedBlockEntityTypeId(@Nullable Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof TickFailure tickFailure) {
                return tickFailure.blockEntityTypeId;
            }
        }
        return null;
    }

    public static void configureRemoteEntitySerialization(boolean enabled) {
        remoteEntitySerialization = enabled;
    }

    static void runEntityTick(Runnable tick) {
        if (!Config.serializeEntityTicks && !remoteEntitySerialization) {
            tick.run();
            return;
        }
        // A single lock is intentionally global because compatibility state may be shared by
        // unrelated entity types and regions.
        synchronized (ENTITY_TICK_LOCK) {
            tick.run();
        }
    }

    static boolean deferEntity(EntityType<?> type, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()
            || !(TypeFallback.isDemoted(type) || TessellateApi.requiresMainThreadEntityTick(type))) {
            return false;
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, tick);
        return true;
    }

    public static boolean deferBlockEntity(BlockEntityType<?> type, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()
            || !(TypeFallback.isDemoted(type)
                || TessellateApi.requiresMainThreadBlockEntityTick(type))) {
            return false;
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, tick);
        return true;
    }

    // retry runs this block entity's tick again on the main thread; it checks that the block
    // entity is still there and still due to tick.
    public static void tickBlockEntity(BlockEntityType<?> type, Runnable tick, Runnable retry) {
        try {
            runAsSubject(type, tick, failure -> blockEntityTickFailure(
                BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).toString(), failure));
        } catch (EntityMainThreadRetry.Miss miss) {
            // The tick asked for an unloaded or foreign chunk; run it where that is safe.
            EntityMainThreadRetry.recordBlockEntity(type, miss);
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
                retry);
        }
    }

    private static final class TickFailure extends RuntimeException {

        @Nullable private final String entityTypeId;
        @Nullable private final String blockEntityTypeId;

        private TickFailure(@Nullable String entityTypeId, @Nullable String blockEntityTypeId,
                            Throwable cause) {
            super("tick failed for " + (entityTypeId == null ? blockEntityTypeId : entityTypeId),
                cause);
            this.entityTypeId = entityTypeId;
            this.blockEntityTypeId = blockEntityTypeId;
        }
    }
}
