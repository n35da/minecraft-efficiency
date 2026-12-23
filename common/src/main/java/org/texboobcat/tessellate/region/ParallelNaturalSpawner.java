package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.PlatformHooks;
import org.texboobcat.tessellate.CompatibilityReporter;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongFunction;

// One level-wide natural-spawn snapshot plus atomic cap/potential reservations.
//
// A Session is bound only while vanilla's spawnForChunk runs. Mixins route SpawnState's three
// mutable callbacks here, leaving the rest of vanilla and NeoForge's spawn hooks unchanged.
public final class ParallelNaturalSpawner {

    public record Stats(long snapshots, long reserved, long committed, long rolledBack,
                        long rejected, long failures, int outstanding, int peakOutstanding,
                        long capViolations) {
    }

    private record PlayerSnapshot(double x, double z) {
    }

    private static final class Charge {
        private final BlockPos pos;
        private final double value;

        private Charge(BlockPos pos, double value) {
            this.pos = pos;
            this.value = value;
        }

        private double potentialAt(BlockPos other) {
            double distance = this.pos.distSqr(other);
            return distance == 0.0 ? Double.POSITIVE_INFINITY
                : this.value / Math.sqrt(distance);
        }
    }

    private record Candidate(EntityType<?> type, BlockPos pos, double charge,
                             double energyBudget) {
    }

    private static final class Pending implements AutoCloseable {
        private final State state;
        private final Mob mob;
        private final BlockPos pos;
        private final NaturalSpawnReservations.Reservation caps;
        private boolean committed;

        private Pending(State state, Mob mob, BlockPos pos,
                        NaturalSpawnReservations.Reservation caps) {
            this.state = state;
            this.mob = mob;
            this.pos = pos;
            this.caps = caps;
        }

        private void commit(Mob spawned) {
            if (spawned != this.mob) {
                throw new IllegalStateException(
                    "a natural-spawn hook replaced the reserved mob");
            }
            if (!spawned.blockPosition().equals(this.pos)) {
                // Vanilla has no rule against this, and the caps do not depend on where the mob
                // stands. The worst case is a slightly wrong local count for the rest of this
                // tick, so the spawn goes ahead (review-mt19 R2).
                movedAfterReservation(spawned, this.pos);
            }
            this.caps.commit();
            this.committed = true;
            COMMITTED.increment();
            OUTSTANDING.decrementAndGet();
            this.state.assertCaps();
        }

        @Override
        public void close() {
            if (this.committed) {
                return;
            }
            this.caps.close();
            ROLLED_BACK.increment();
            OUTSTANDING.decrementAndGet();
        }
    }

    public static final class State {
        private final LongFunction<LevelChunk> chunks;
        private final List<PlayerSnapshot> players;
        private final List<Charge> charges = new ArrayList<>();
        private final NaturalSpawnReservations caps;
        private final int[] globalLimits;
        private final int[] localLimits;
        private final int[] globalCeilings;

        private final ServerLevel level;

        public State(ServerLevel level, int spawnableChunkCount,
                     Object2IntMap<MobCategory> globalCounts, Iterable<Entity> entities,
                     LongFunction<LevelChunk> chunks) {
            this.level = level;
            this.chunks = chunks;
            this.players = level.players().stream()
                .filter(player -> !player.isSpectator())
                .map(player -> new PlayerSnapshot(player.getX(), player.getZ()))
                .toList();

            MobCategory[] categories = MobCategory.values();
            int[] initialGlobal = new int[categories.length];
            this.globalLimits = new int[categories.length];
            this.localLimits = new int[categories.length];
            int[][] initialLocal = new int[this.players.size()][categories.length];
            initializeLimits(categories, globalCounts, spawnableChunkCount, initialGlobal);
            collectEntitySnapshots(entities, initialLocal);
            this.globalCeilings = ceilings(initialGlobal, this.globalLimits);
            this.caps = new NaturalSpawnReservations(initialGlobal, this.globalLimits,
                initialLocal, this.localLimits);
            SNAPSHOTS.increment();
            assertCaps();
        }

        /**
         * Builds the snapshot from vanilla's own, which the same tick has just computed (P1):
         * its charges and its per-player counts, instead of going through every entity again.
         * Vanilla uses the same rules (persistent mobs and MISC skipped, only mobs counted per
         * player, players within 128 blocks of the chunk centre).
         */
        public State(ServerLevel level, int spawnableChunkCount,
                     net.minecraft.world.level.NaturalSpawner.SpawnState vanilla,
                     LongFunction<LevelChunk> chunks) {
            this.level = level;
            this.chunks = chunks;
            List<net.minecraft.server.level.ServerPlayer> live = level.players().stream()
                .filter(player -> !player.isSpectator())
                .toList();
            this.players = live.stream()
                .map(player -> new PlayerSnapshot(player.getX(), player.getZ()))
                .toList();

            MobCategory[] categories = MobCategory.values();
            int[] initialGlobal = new int[categories.length];
            this.globalLimits = new int[categories.length];
            this.localLimits = new int[categories.length];
            int[][] initialLocal = new int[this.players.size()][categories.length];
            initializeLimits(categories, vanilla.getMobCategoryCounts(), spawnableChunkCount,
                initialGlobal);
            org.texboobcat.tessellate.mixin.accessor.SpawnStateAccessor state =
                (org.texboobcat.tessellate.mixin.accessor.SpawnStateAccessor) vanilla;
            copyCharges(state);
            copyLocalCounts(state, live, initialLocal);
            this.globalCeilings = ceilings(initialGlobal, this.globalLimits);
            this.caps = new NaturalSpawnReservations(initialGlobal, this.globalLimits,
                initialLocal, this.localLimits);
            SNAPSHOTS.increment();
            assertCaps();
        }

        private void copyCharges(org.texboobcat.tessellate.mixin.accessor.SpawnStateAccessor state) {
            for (Object point : ((org.texboobcat.tessellate.mixin.accessor.PotentialCalculatorAccessor)
                    state.tessellate$spawnPotential()).tessellate$charges()) {
                org.texboobcat.tessellate.mixin.accessor.PointChargeAccessor charge =
                    (org.texboobcat.tessellate.mixin.accessor.PointChargeAccessor) point;
                this.charges.add(new Charge(charge.tessellate$pos(), charge.tessellate$charge()));
            }
        }

        private static void copyLocalCounts(
                org.texboobcat.tessellate.mixin.accessor.SpawnStateAccessor state,
                List<net.minecraft.server.level.ServerPlayer> live, int[][] initialLocal) {
            java.util.Map<?, ?> perPlayer =
                ((org.texboobcat.tessellate.mixin.accessor.LocalMobCapCalculatorAccessor)
                    state.tessellate$localMobCaps()).tessellate$playerMobCounts();
            for (int i = 0; i < live.size(); i++) {
                Object counts = perPlayer.get(live.get(i));
                if (counts == null) {
                    continue;
                }
                for (Object2IntMap.Entry<MobCategory> entry
                        : ((org.texboobcat.tessellate.mixin.accessor.MobCountsAccessor) counts)
                            .tessellate$counts().object2IntEntrySet()) {
                    initialLocal[i][entry.getKey().ordinal()] = entry.getIntValue();
                }
            }
        }

        /** Global and per-player counts and the number of charges, for tests that compare two snapshots. */
        public String countsSummary(boolean perPlayer) {
            StringBuilder out = new StringBuilder("charges=").append(this.charges.size());
            for (MobCategory category : MobCategory.values()) {
                int ordinal = category.ordinal();
                out.append(' ').append(category.getName()).append('=')
                    .append(this.caps.globalCount(ordinal)).append('/');
                for (int player = 0; perPlayer && player < this.players.size(); player++) {
                    out.append(player == 0 ? "" : ",").append(this.caps.localCount(player, ordinal));
                }
            }
            return out.toString();
        }

        private void initializeLimits(MobCategory[] categories,
                Object2IntMap<MobCategory> globalCounts, int spawnableChunkCount,
                int[] initialGlobal) {
            for (MobCategory category : categories) {
                int ordinal = category.ordinal();
                initialGlobal[ordinal] = globalCounts.getInt(category);
                this.globalLimits[ordinal] = category.getMaxInstancesPerChunk()
                    * spawnableChunkCount / 289;
                this.localLimits[ordinal] = category.getMaxInstancesPerChunk();
            }
        }

        private void collectEntitySnapshots(Iterable<Entity> entities, int[][] initialLocal) {
            for (Entity entity : entities) {
                addEntitySnapshot(entity, initialLocal);
            }
        }

        private void addEntitySnapshot(Entity entity, int[][] initialLocal) {
            if (isPersistentMob(entity)) {
                return;
            }
            MobCategory category = PlatformHooks.getClassification(entity, true);
            if (category == MobCategory.MISC) {
                return;
            }
            BlockPos pos = entity.blockPosition();
            LevelChunk chunk = this.chunks.apply(ChunkPos.pack(pos));
            if (chunk == null) {
                return;
            }
            addCharge(entity, pos, chunk);
            if (entity instanceof Mob) {
                addLocalMob(category, pos, initialLocal);
            }
        }

        private static boolean isPersistentMob(Entity entity) {
            return entity instanceof Mob mob
                && (mob.isPersistenceRequired() || mob.requiresCustomPersistence());
        }

        private void addCharge(Entity entity, BlockPos pos, LevelChunk chunk) {
            MobSpawnSettings.MobSpawnCost cost = cost(entity.getType(), pos, chunk);
            if (cost != null && cost.charge() != 0.0) {
                this.charges.add(new Charge(pos.immutable(), cost.charge()));
            }
        }

        private void addLocalMob(MobCategory category, BlockPos pos, int[][] initialLocal) {
            for (int player : playersNear(ChunkPos.containing(pos))) {
                initialLocal[player][category.ordinal()]++;
            }
        }

        private static int[] ceilings(int[] initial, int[] limits) {
            int[] ceilings = new int[initial.length];
            for (int category = 0; category < initial.length; category++) {
                ceilings[category] = Math.max(initial[category], limits[category]);
            }
            return ceilings;
        }

        private boolean canSpawnForCategory(MobCategory category, ChunkPos chunk) {
            return this.caps.canReserve(category.ordinal(), playersNear(chunk));
        }

        private boolean canSpawn(EntityType<?> type, BlockPos pos, ChunkAccess chunk) {
            MobSpawnSettings.MobSpawnCost cost = cost(type, pos, chunk);
            Session session = session();
            session.candidate = new Candidate(type, pos.immutable(),
                cost == null ? 0.0 : cost.charge(),
                cost == null ? Double.POSITIVE_INFINITY : cost.energyBudget());
            synchronized (this.caps) {
                return potentialAllows(session.candidate);
            }
        }

        private boolean reserve(Mob mob) {
            Session session = session();
            Candidate candidate = session.candidate;
            BlockPos pos = mob.blockPosition();
            if (candidate == null || candidate.type() != mob.getType()
                || !candidate.pos().equals(pos)) {
                LevelChunk chunk = this.chunks.apply(ChunkPos.pack(pos));
                if (chunk == null) {
                    throw new IllegalStateException("natural spawn moved into an unloaded chunk");
                }
                MobSpawnSettings.MobSpawnCost cost = cost(mob.getType(), pos, chunk);
                candidate = new Candidate(mob.getType(), pos.immutable(),
                    cost == null ? 0.0 : cost.charge(),
                    cost == null ? Double.POSITIVE_INFINITY : cost.energyBudget());
            }

            int category = mob.getType().getCategory().ordinal();
            int[] nearby = playersNear(ChunkPos.containing(pos));
            Candidate admitted = candidate;
            Charge charge = new Charge(pos.immutable(), candidate.charge());
            NaturalSpawnReservations.Reservation reservation = this.caps.tryReserve(
                category, nearby, () -> potentialAllows(admitted),
                () -> {
                    if (charge.value != 0.0) {
                        this.charges.add(charge);
                    }
                },
                () -> this.charges.remove(charge));
            if (reservation == null) {
                REJECTED.increment();
                return false;
            }
            session.pending = new Pending(this, mob, pos.immutable(), reservation);
            session.candidate = null;
            RESERVED.increment();
            int outstanding = OUTSTANDING.incrementAndGet();
            PEAK_OUTSTANDING.accumulateAndGet(outstanding, Math::max);
            assertCaps();
            return true;
        }

        private boolean potentialAllows(Candidate candidate) {
            if (candidate.charge() == 0.0) {
                return true;
            }
            double potential = 0.0;
            for (Charge charge : this.charges) {
                potential += charge.potentialAt(candidate.pos());
            }
            return potential * candidate.charge() <= candidate.energyBudget();
        }

        private int[] playersNear(ChunkPos chunk) {
            double centerX = chunk.getMinBlockX() + 8.0;
            double centerZ = chunk.getMinBlockZ() + 8.0;
            int[] scratch = new int[this.players.size()];
            int count = 0;
            for (int i = 0; i < this.players.size(); i++) {
                PlayerSnapshot player = this.players.get(i);
                double dx = centerX - player.x();
                double dz = centerZ - player.z();
                if (dx * dx + dz * dz < 16384.0) {
                    scratch[count++] = i;
                }
            }
            return java.util.Arrays.copyOf(scratch, count);
        }

        @Nullable
        private MobSpawnSettings.MobSpawnCost cost(EntityType<?> type, BlockPos pos,
                                                           ChunkAccess chunk) {
            return this.level.environmentAttributes().getValue(
                net.minecraft.world.attribute.EnvironmentAttributes.NATURAL_MOB_SPAWNS, pos)
                .getMobSpawnCost(type);
        }

        private void assertCaps() {
            for (MobCategory category : MobCategory.values()) {
                int ordinal = category.ordinal();
                if (this.caps.globalCount(ordinal) > this.globalCeilings[ordinal]) {
                    CAP_VIOLATIONS.increment();
                    throw new IllegalStateException("global natural-spawn cap exceeded for "
                        + category);
                }
            }
        }
    }

    private static final class Session implements AutoCloseable {
        private final State state;
        private final List<Runnable> entityAdds = new ArrayList<>();
        @Nullable
        private Candidate candidate;
        @Nullable
        private Pending pending;

        private Session(State state) {
            this.state = state;
        }

        private void captureEntityAdd(Runnable add) {
            if (this.pending == null) {
                throw new IllegalStateException(
                    "natural spawning tried to add an entity without a cap reservation");
            }
            this.entityAdds.add(add);
        }

        private void afterSpawn(Mob mob, Runnable vanillaStateUpdate) {
            if (this.pending == null) {
                throw new IllegalStateException("natural spawn completed without a reservation");
            }
            this.pending.commit(mob);
            this.pending = null;
            for (Runnable add : this.entityAdds) {
                DeferredMainThreadWork.defer(
                    MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE, add);
            }
            DeferredMainThreadWork.defer(
                MainThreadBoundaries.Boundary.NATURAL_SPAWN_COMMITS, vanillaStateUpdate);
            this.entityAdds.clear();
        }

        @Override
        public void close() {
            if (this.pending != null) {
                this.pending.close();
                this.pending = null;
            }
            this.entityAdds.clear();
        }
    }

    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<>();
    private static final LongAdder SNAPSHOTS = new LongAdder();
    private static final LongAdder RESERVED = new LongAdder();
    private static final LongAdder COMMITTED = new LongAdder();
    private static final java.util.concurrent.atomic.AtomicBoolean MOVE_LOGGED =
        new java.util.concurrent.atomic.AtomicBoolean();
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** For tests that trigger the move on purpose, so a real case still gets its log line. */
    public static void resetMoveLog() {
        MOVE_LOGGED.set(false);
    }

    static void movedAfterReservation(Mob mob, BlockPos reserved) {
        if (MOVE_LOGGED.compareAndSet(false, true)) {
            LOGGER.warn("tessellate: a naturally spawned {} moved from {} to {} before it was "
                    + "added (vehicle: {}); it was kept. Further cases are not logged.",
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()),
                reserved.toShortString(), mob.blockPosition().toShortString(),
                mob.getVehicle() == null ? "none" : net.minecraft.core.registries.BuiltInRegistries
                    .ENTITY_TYPE.getKey(mob.getVehicle().getType()));
        }
    }
    private static final LongAdder ROLLED_BACK = new LongAdder();
    private static final LongAdder REJECTED = new LongAdder();
    private static final LongAdder FAILURES = new LongAdder();
    private static final LongAdder CAP_VIOLATIONS = new LongAdder();
    private static final AtomicInteger OUTSTANDING = new AtomicInteger();
    private static final AtomicInteger PEAK_OUTSTANDING = new AtomicInteger();
    private static volatile boolean parallelAllowed = true;
    @Nullable
    private static volatile String degradeReason;
    private static volatile boolean forcedSerial;

    private ParallelNaturalSpawner() {
    }

    // Thrown on a natural-spawn worker that needs a chunk that is not loaded (for example a
    // structure start next to the spawn position). It ends only this chunk's spawn attempt for
    // this tick: the session rolls back an uncommitted reservation, nothing half-spawned is
    // added, and the next tick tries again. Vanilla would have loaded the chunk on the main
    // thread; skipping one attempt is cheaper than spawning serially for the rest of the session.
    public static final class UnloadedChunk extends RuntimeException {
        public UnloadedChunk(int x, int z, Object status) {
            super("natural spawning needed unloaded chunk [" + x + ", " + z + "] at status "
                + status, null, false, false);
        }
    }

    private static final LongAdder SKIPPED_UNLOADED = new LongAdder();

    public static void recordSkippedChunk() {
        SKIPPED_UNLOADED.increment();
    }

    public static long skippedUnloadedChunks() {
        return SKIPPED_UNLOADED.sum();
    }

    public static void run(State state, Runnable spawn) {
        if (CURRENT.get() != null) {
            throw new IllegalStateException("nested natural-spawn session");
        }
        try (Session ignored = new Session(state)) {
            CURRENT.set(ignored);
            spawn.run();
        } finally {
            CURRENT.remove();
        }
    }

    public static boolean active() {
        return CURRENT.get() != null;
    }

    public static boolean canSpawnForCategory(MobCategory category, ChunkPos chunk) {
        return session().state.canSpawnForCategory(category, chunk);
    }

    public static boolean canSpawn(EntityType<?> type, BlockPos pos, ChunkAccess chunk) {
        return session().state.canSpawn(type, pos, chunk);
    }

    public static boolean reserve(Mob mob) {
        return session().state.reserve(mob);
    }

    public static void afterSpawn(Mob mob, Runnable vanillaStateUpdate) {
        session().afterSpawn(mob, vanillaStateUpdate);
    }

    public static boolean captureEntityAdd(Runnable add) {
        Session session = CURRENT.get();
        if (session == null) {
            return false;
        }
        session.captureEntityAdd(add);
        return true;
    }

    public static void failed() {
        FAILURES.increment();
    }

    public static boolean parallelAllowed() {
        return parallelAllowed;
    }

    @Nullable
    public static String degradeReason() {
        return degradeReason;
    }

    public static void degradeToSerial(String reason) {
        degradeToSerial("unknown_safety_check", reason, null);
    }

    public static void degradeToSerial(String reason, @Nullable Throwable failure) {
        degradeToSerial(failure == null ? "unknown_safety_check" : "worker_exception",
            reason, failure);
    }

    public static void degradeToSerial(String reasonCode, String reason) {
        degradeToSerial(reasonCode, reason, null);
    }

    private static void degradeToSerial(String reasonCode, String reason,
                                        @Nullable Throwable failure) {
        if (parallelAllowed) {
            parallelAllowed = false;
            degradeReason = reason;
            CompatibilityReporter.report("natural-spawning", "serial-fallback",
                "falling back to serial natural spawning for this session: " + reason, failure,
                reasonCode);
        }
    }

    public static void forceSerial(String reason) {
        if (parallelAllowed) {
            parallelAllowed = false;
            degradeReason = reason;
            forcedSerial = true;
        }
    }

    // /tessellate parallel resume: try parallel spawning again after an incident. A
    // compatibility override stays. Returns true if spawning is parallel afterwards.
    public static boolean resumeParallel() {
        if (!parallelAllowed && !forcedSerial) {
            parallelAllowed = true;
            degradeReason = null;
        }
        return parallelAllowed;
    }

    public static Stats stats() {
        return new Stats(SNAPSHOTS.sum(), RESERVED.sum(), COMMITTED.sum(),
            ROLLED_BACK.sum(), REJECTED.sum(), FAILURES.sum(), OUTSTANDING.get(),
            PEAK_OUTSTANDING.get(), CAP_VIOLATIONS.sum());
    }

    public static void reset() {
        SKIPPED_UNLOADED.reset();
        SNAPSHOTS.reset();
        RESERVED.reset();
        COMMITTED.reset();
        ROLLED_BACK.reset();
        REJECTED.reset();
        FAILURES.reset();
        CAP_VIOLATIONS.reset();
        OUTSTANDING.set(0);
        PEAK_OUTSTANDING.set(0);
        parallelAllowed = true;
        degradeReason = null;
        forcedSerial = false;
        CURRENT.remove();
    }

    private static Session session() {
        Session session = CURRENT.get();
        if (session == null) {
            throw new IllegalStateException("no natural-spawn session is active");
        }
        return session;
    }
}
