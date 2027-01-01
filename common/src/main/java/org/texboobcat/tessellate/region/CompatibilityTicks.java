package org.texboobcat.tessellate.region;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.PerThreadFields;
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
        if (RegionWorkers.isWorkerThread()
                && (mainThreadOnly(entity) || passengerNeedsMainThread(entity))) {
            DeferredMainThreadWork.deferTickRerun(() -> {
                    if (!entity.isRemoved()) {
                        tick.run();
                    }
                });
            return;
        }
        if (RegionWorkers.isWorkerThread() && EntityMainThreadRetry.isSticky(entity)) {
            deferRerunThatMayWait(entity, tick);
            return;
        }
        try {
            tick.run();
        } catch (EntityMainThreadRetry.Miss miss) {
            PerThreadFields.forget();
            // The tick asked for an unloaded chunk; run it again where the chunk can load.
            EntityMainThreadRetry.record(entity, miss);
            deferRerunThatMayWait(entity, tick);
        }
    }

    // An entity at the edge of the loaded area reruns on the main thread; there it may wait for a
    // chunk that is still loading rather than block the server (ChunkWait).
    private static void deferRerunThatMayWait(Entity entity, Runnable tick) {
        DeferredMainThreadWork.deferTickRerun(() -> {
                if (!entity.isRemoved()) {
                    ChunkWait.run(entity, tick);
                }
            });
    }

    // Entities whose tick always runs on the main thread, whatever the configuration says.
    //
    // An ender pearl that lands teleports its owner. Vanilla's ServerPlayer.teleport moves the
    // player straight through its connection and, across dimensions, removes the player from one
    // level and adds it to another; it also spawns an endermite and damages the owner where the
    // owner stands, which may be in another region or level. None of that is safe on a worker,
    // and deferring only the teleport would make onHit treat it as failed. Pearls are few, so
    // ticking every pearl on the main thread costs nothing measurable. instanceof also covers
    // modded pearls that extend the vanilla class.
    static boolean mainThreadOnly(Entity entity) {
        return entity instanceof net.minecraft.world.entity.projectile.ThrownEnderpearl;
    }

    // A vehicle and its riders tick together in the vehicle's tick, so they have to stay on one
    // thread. If any rider has to tick on the main thread, the whole stack does.
    static boolean passengerNeedsMainThread(Entity root) {
        if (!root.isVehicle()) {
            return false;
        }
        for (Entity passenger : root.getIndirectPassengers()) {
            EntityType<?> type = passenger.getType();
            if (TypeFallback.isDemoted(type) || TessellateApi.requiresMainThreadEntityTick(type)
                    || mainThreadOnly(passenger) || EntityMainThreadRetry.isSticky(passenger)
                    || playerOutsideLoadedChunks(passenger)) {
                return true;
            }
        }
        return false;
    }

    // A rider's tick runs inside its vehicle's tick. Recording the rider's type as the subject
    // means an ordinary failure in the rider demotes the rider's type, not the vehicle's. A Miss
    // still passes up to the root entity, because the stack is rerun together.
    public static void tickPassenger(Entity passenger, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()) {
            tick.run();
            return;
        }
        EntityType<?> type = passenger.getType();
        runAsSubject(type, tick, failure -> entityTickFailure(
            BuiltInRegistries.ENTITY_TYPE.getKey(type).toString(), failure));
    }

    // A player teleported or moved into chunks that are still loading would make its tick ask
    // for an unloaded chunk, which a worker cannot fetch; until now that moved every player to
    // the main thread for the rest of the session. Only this player's tick moves instead, and
    // only while the 3x3 chunks around it are not all loaded.
    static boolean deferPlayerOutsideLoadedChunks(Entity entity, Runnable tick) {
        if (!RegionWorkers.isWorkerThread() || !playerOutsideLoadedChunks(entity)) {
            return false;
        }
        PLAYERS_DEFERRED.increment();
        DeferredMainThreadWork.deferTickRerun(tick);
        return true;
    }

    static boolean playerOutsideLoadedChunks(Entity entity) {
        if (!(entity instanceof net.minecraft.server.level.ServerPlayer player)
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
                    net.minecraft.world.level.ChunkPos.asLong(cx + dx, cz + dz));
                if (holder == null || holder.getFullChunkFuture().getNow(
                        net.minecraft.server.level.ChunkHolder.UNLOADED_LEVEL_CHUNK)
                        .left().isEmpty()) {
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
        StoppedTick.clear();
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
        rethrowFatal(failure);
        rethrowEntityChunkMiss(subject, failure);
        if (isRace(subject, failure)) {
            throw wrap.apply(failure);
        }
        if (failure instanceof RuntimeException && TypeFallback.demoteSubject(subject,
                "tick threw " + failure.getClass().getSimpleName(), failure)) {
            return;
        }
        throw wrap.apply(failure);
    }

    // Vanilla's tick guards wrap every Throwable, out-of-memory included, in a RuntimeException.
    // Such an error is never the ticking type's fault: pass it on so the server stops, as
    // vanilla would.
    private static void rethrowFatal(Throwable failure) {
        VirtualMachineError fatal = RegionWorkers.fatalError(failure);
        if (fatal != null) {
            throw fatal;
        }
    }

    // A failure that is almost certainly a data race is not a fault of this type. Moving the
    // type to the main thread would replay its tick against the corrupted collection, so parallel
    // ticking stops instead and the failure reaches the region tick's handler. A failure that
    // only might be a race (an ordinary bug throws the same errors) moves this type to the main
    // thread, unless a second type has already failed at the same place.
    private static boolean isRace(Object subject, Throwable failure) {
        SharedStateHandoff.Race race = SharedStateHandoff.classifyRace(failure);
        if (race == null || !race.strong()
                && !SharedStateHandoff.weakRaceRepeats(race.caller(), subject)) {
            return false;
        }
        SharedStateHandoff.recordRace(race.description());
        RegionTracker.degradeToSerial("a region worker hit a likely data race on shared "
            + "state (" + race.description() + ")", failure);
        return true;
    }

    // An entity tick that asked for an unloaded chunk is run again on the main thread by
    // tickEntity; pass the miss up to it unwrapped (vanilla's guard may have wrapped it).
    private static void rethrowEntityChunkMiss(Object subject, Throwable failure) {
        if (subject instanceof net.minecraft.world.entity.EntityType<?>
                || subject instanceof BlockEntityType<?>
                || subject instanceof EntityMainThreadRetry.BlockSubject) {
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
        DeferredMainThreadWork.deferTickRerun(tick);
        return true;
    }

    public static boolean deferBlockEntity(BlockEntityType<?> type, Runnable tick) {
        if (!RegionWorkers.isWorkerThread()
            || !(TypeFallback.isDemoted(type)
                || TessellateApi.requiresMainThreadBlockEntityTick(type))) {
            return false;
        }
        DeferredMainThreadWork.deferTickRerun(tick);
        return true;
    }

    // Also defers a machine built on Create's classes, and a block entity that recently had to
    // rerun on the main thread (S7).
    public static boolean deferBlockEntity(net.minecraft.world.level.block.entity.BlockEntity entity,
                                           Object level, net.minecraft.core.BlockPos pos,
                                           Runnable tick) {
        if (deferBlockEntity(entity.getType(), tick)) {
            return true;
        }
        if (RegionWorkers.isWorkerThread() && (EntityMainThreadRetry.isSticky(level, pos)
                || org.texboobcat.tessellate.compat.CreateClasses.onMainThread(entity))) {
            DeferredMainThreadWork.deferTickRerun(tick);
            return true;
        }
        return false;
    }

    public static void tickBlockEntity(BlockEntityType<?> type, Object level,
                                       net.minecraft.core.BlockPos pos, Runnable tick,
                                       Runnable retry) {
        try {
            runAsSubject(type, tick, failure -> blockEntityTickFailure(
                BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).toString(), failure));
        } catch (EntityMainThreadRetry.Miss miss) {
            PerThreadFields.forget();
            EntityMainThreadRetry.recordBlockEntity(type, level, pos, miss);
            DeferredMainThreadWork.deferTickRerun(retry);
        }
    }

    // A scheduled block or fluid tick, a random tick or a block event. On a worker, a Miss (the
    // work asked for an unloaded chunk or one another region is ticking) reruns it on the main
    // thread instead of stopping parallel ticking. retry must check again that the block is
    // still the one the work was for. Other failures go on as before.
    public static void runBlockWork(String kind, Object type, Runnable work, Runnable retry) {
        if (!RegionWorkers.isWorkerThread()) {
            work.run();
            return;
        }
        EntityMainThreadRetry.BlockSubject subject = new EntityMainThreadRetry.BlockSubject(kind,
            type);
        try {
            runAsSubject(subject, work, CompatibilityTicks::asRuntime);
        } catch (EntityMainThreadRetry.Miss miss) {
            PerThreadFields.forget();
            EntityMainThreadRetry.recordBlock(subject, miss);
            DeferredMainThreadWork.deferTickRerun(retry);
        }
    }

    private static RuntimeException asRuntime(Throwable failure) {
        return failure instanceof RuntimeException runtime ? runtime
            : new IllegalStateException(failure);
    }

    // retry runs this block entity's tick again on the main thread; it checks that the block
    // entity is still there and still due to tick.
    public static void tickBlockEntity(BlockEntityType<?> type, Runnable tick, Runnable retry) {
        try {
            runAsSubject(type, tick, failure -> blockEntityTickFailure(
                BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type).toString(), failure));
        } catch (EntityMainThreadRetry.Miss miss) {
            PerThreadFields.forget();
            // The tick asked for an unloaded or foreign chunk; run it where that is safe.
            EntityMainThreadRetry.recordBlockEntity(type, miss);
            DeferredMainThreadWork.deferTickRerun(retry);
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
