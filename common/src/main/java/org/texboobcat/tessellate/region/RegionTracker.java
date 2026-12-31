package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.CompatibilityReporter;
import org.slf4j.Logger;
import org.texboobcat.tessellate.guard.ViolationLog;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Server-wide registry of per-level region indexes, plus the shared violation log.
public final class RegionTracker {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final Map<ResourceKey<Level>, LevelRegionIndex> INDEXES = new ConcurrentHashMap<>();
    private static final ViolationLog VIOLATIONS = new ViolationLog();

    private RegionTracker() {
    }

    private static volatile long serverTickNanos;

    // The server's own smoothed tick time, and what regions cost inside it.
    //
    // Summed across levels rather than taken per level: the throttle is deciding how to share
    // one server tick, and a level that looks at its own work alone would treat every other level's
    // cost as headroom it could spend.
    public static long serverTickNanos() {
        return serverTickNanos;
    }

    public static void recordServerTickNanos(long nanos) {
        serverTickNanos = nanos;
    }

    // Wall time of each level's region phase in its latest tick; see RegionPhaseClock.
    private static final Map<LevelRegionIndex, Long> REGION_PHASE_NANOS =
        new java.util.IdentityHashMap<>();

    // Throttle notices for operators; dropped when no operator is online to read them.
    private static final java.util.Queue<String> THROTTLE_NOTICES =
        new java.util.concurrent.ConcurrentLinkedQueue<>();

    // Region ticks that ran throttled (divisor above 1), since the server started. Shown by
    // /tessellate regions so a slow hopper chain or farm can be traced to the throttle.
    private static final java.util.concurrent.atomic.AtomicLong THROTTLED_REGION_TICKS =
        new java.util.concurrent.atomic.AtomicLong();

    static void countThrottled(long regions) {
        if (regions > 0) {
            THROTTLED_REGION_TICKS.addAndGet(regions);
        }
    }

    public static long throttledRegionTicks() {
        return THROTTLED_REGION_TICKS.get();
    }

    static void queueThrottleNotice(String notice) {
        if (THROTTLE_NOTICES.size() < 32) {
            THROTTLE_NOTICES.add(notice);
        }
    }

    @javax.annotation.Nullable
    public static String takeThrottleNotice() {
        return THROTTLE_NOTICES.poll();
    }

    public static void recordRegionPhase(LevelRegionIndex index, long wallNanos) {
        REGION_PHASE_NANOS.put(index, wallNanos);
    }

    public static long regionWorkNanos() {
        return RegionPhaseClock.total(REGION_PHASE_NANOS, INDEXES.values(),
            RegionTracker::summedRegionCost);
    }

    private static long summedRegionCost(LevelRegionIndex index) {
        long total = 0L;
        for (Region region : index.regionizer().regions()) {
            total += region.lastTickNanos() + region.lastBlockEntityNanos();
        }
        return total;
    }

    public static ViolationLog violations() {
        return VIOLATIONS;
    }

    public static void onLevelLoad(ServerLevel level) {
        if (!Config.regionsEnabled) {
            return;
        }
        ModLevelState.makeConcurrent(level, Config.concurrentLevelFields);
        LevelRegionIndex index = new LevelRegionIndex(level);
        INDEXES.put(level.dimension(), index);

        // The sharded storage is built inside the entity manager's constructor, which knows
        // nothing about its level. Binding it here is what lets a storage write ask whether the
        // region owning that cell is currently ticking.
        RegionShardedEntityStorage<?> sharded =
            EntityStorageBinding.shardedStorageOf(level);
        if (sharded != null) {
            sharded.bindIndex(index);
        }
    }

    public static void onLevelUnload(ServerLevel level) {
        LevelRegionIndex index = INDEXES.get(level.dimension());
        if (index != null) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.TOPOLOGY_BARRIER,
                MainThreadBoundaries.globalSource(index.levelKey()),
                RegionTracker::quiesceAndDrain);
        }
        LevelRegionIndex removed = INDEXES.remove(level.dimension());
        REGION_PHASE_NANOS.remove(removed);
    }

    // A chunk crossed the entity-ticking threshold. Main thread, from ChunkMapMixin.
    //
    // This fires during level load too, before onLevelLoad has created the index, so
    // a missing index is normal rather than an error. The periodic verify rescan reconciles
    // anything that arrived in that window.
    public static void onChunkStatusChange(ServerLevel level, long chunkPos, boolean entityTicking) {
        if (!Config.regionsEnabled) {
            return;
        }
        LevelRegionIndex index = INDEXES.get(level.dimension());
        if (index != null) {
            index.onChunkStatusChange(chunkPos, entityTicking);
        }
    }

    public static void onLevelTick(ServerLevel level) {
        if (!Config.regionsEnabled) {
            return;
        }
        LevelRegionIndex index = INDEXES.get(level.dimension());
        if (index != null) {
            index.tick();
            long rehomeStart = PhaseStats.begin(PhaseStats.Phase.REHOME_CONTAINERS);
            try {
                if (level.getBlockTicks() instanceof RegionalLevelTicks<?> blockTicks) {
                    blockTicks.reconcile(index);
                }
                if (level.getFluidTicks() instanceof RegionalLevelTicks<?> fluidTicks) {
                    fluidTicks.reconcile(index);
                }
            } finally {
                PhaseStats.end(PhaseStats.Phase.REHOME_CONTAINERS, rehomeStart);
            }
        }
    }

    @Nullable
    public static LevelRegionIndex index(ServerLevel level) {
        return INDEXES.get(level.dimension());
    }

    public static Collection<LevelRegionIndex> indexes() {
        return INDEXES.values();
    }

    // Set once the server starts stopping. Queued work is then drained one item at a time and a
    // failing item is logged and skipped, so one bad item cannot stop the world from saving.
    private static volatile boolean shuttingDown;

    public static boolean shuttingDown() {
        return shuttingDown;
    }

    private static final java.util.concurrent.atomic.AtomicBoolean STATUS_WARNED =
        new java.util.concurrent.atomic.AtomicBoolean();

    // Vanilla never sends a chunk status change from a worker; if a mod does, say so once.
    public static void warnStatusChangeOnWorker() {
        if (STATUS_WARNED.compareAndSet(false, true)) {
            LOGGER.warn("tessellate: a chunk status change arrived on a region worker; the region "
                + "map is updated after the region phase", new Throwable("caller"));
        }
    }

    public static void beginShutdown() {
        shuttingDown = true;
    }

    // A new server is starting in the same game (single-player): a stop that threw before the
    // stopped event must not leave the flag set, or every rerun would be dropped.
    public static void serverStarting() {
        shuttingDown = false;
        StoppingRequests.clear();
    }

    // Commands, saves and shutdown all need the same consistent-world boundary.
    public static void quiesceAndDrain() {
        if (RegionWorkers.anyTaskInFlight()) {
            RegionWorkers.awaitIdle();
        }
        for (LevelRegionIndex index : java.util.List.copyOf(INDEXES.values())) {
            index.awaitAllRegions();
            index.drainDeferredCallbacks();
        }
        DeferredMainThreadWork.drain();
    }

    // Used by deferred handoffs to avoid replaying into a region that still owns its tick.
    public static boolean regionIdle(String levelKey, int regionId) {
        for (LevelRegionIndex index : INDEXES.values()) {
            if (index.levelKey().equals(levelKey)) {
                return index.regionIdle(regionId);
            }
        }
        return true;
    }

    // Whether parallel region ticking is still permitted this session.
    //
    // Set false permanently by degradeToSerial. Volatile because worker threads set it
    // and the main thread reads it at the start of every tick.
    private static volatile boolean parallelAllowed = true;
    private static volatile String degradeReason;
    private static volatile boolean forcedSerial;
    private static final Object MODE_LOCK = new Object();
    private static final java.util.concurrent.atomic.AtomicReference<String> SERIAL_NOTICE =
        new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicLong UNAVAILABLE_CHUNKS =
        new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong DEFERRED_AUTOSAVES =
        new java.util.concurrent.atomic.AtomicLong();

    public static boolean parallelAllowed() {
        return parallelAllowed;
    }

    @Nullable
    public static String degradeReason() {
        return degradeReason;
    }

    public static long unavailableChunks() {
        return UNAVAILABLE_CHUNKS.get();
    }

    public static void recordDeferredAutosave() {
        DEFERRED_AUTOSAVES.incrementAndGet();
    }

    public static long deferredAutosaves() {
        return DEFERRED_AUTOSAVES.get();
    }

    // Stops parallel ticking. It is tried again automatically after the first three incidents
    // (see markSerial), and an operator can resume it with /tessellate parallel resume. Operators
    // are told in chat at the start of the next server tick.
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

    // Several workers can fail in the same tick; only the first one switches and reports.
    private static void degradeToSerial(String reasonCode, String reason,
                                        @Nullable Throwable failure) {
        if (markSerial(reason)) {
            CompatibilityReporter.report("region-ticking", "serial-fallback",
                "falling back to serial region ticking: " + reason, failure, reasonCode);
        }
    }

    // Switches to serial ticking; true only for the call that made the switch.
    //
    // The first three incidents in a session are followed by an automatic retry after 1, 5 and
    // 15 minutes; the fourth keeps serial ticking until an operator resumes it. A collection
    // that a race damaged stays damaged, so a retry can fail again; the limit bounds that.
    static boolean markSerial(String reason) {
        synchronized (MODE_LOCK) {
            if (!parallelAllowed) {
                return false;
            }
            parallelAllowed = false;
            degradeReason = reason;
            // A day without an incident starts the count again, so a server that runs for weeks
            // is not left serial by incidents far apart.
            if (serverTick - lastIncidentTick > INCIDENT_MEMORY_TICKS) {
                incidents = 0;
            }
            lastIncidentTick = serverTick;
            int incident = ++incidents;
            if (incident <= RETRY_TICKS.length) {
                long wait = RETRY_TICKS[incident - 1];
                resumeAtTick = serverTick + wait;
                SERIAL_NOTICE.set("Tessellate switched to single-threaded ticking: " + reason
                    + ". It will try multithreaded ticking again in " + wait / 1200
                    + " minute(s) (retry " + incident + " of " + RETRY_TICKS.length + "), or now "
                    + "with /tessellate parallel resume.");
            } else {
                resumeAtTick = -1L;
                SERIAL_NOTICE.set("Tessellate switched to single-threaded ticking again: " + reason
                    + ". After " + RETRY_TICKS.length + " automatic retries it stays off; use "
                    + "/tessellate parallel resume to try again.");
            }
            return true;
        }
    }

    private static final long[] RETRY_TICKS = {1_200L, 6_000L, 18_000L};
    private static int incidents;
    private static final long INCIDENT_MEMORY_TICKS = 24L * 60 * 60 * 20;
    private static long lastIncidentTick;
    private static volatile long resumeAtTick = -1L;
    private static volatile long serverTick;

    // Main thread, at the start of every server tick: resume after an incident's cooldown.
    // Returns the operator message when it resumed, otherwise null.
    @Nullable
    public static String onServerTick(long tick) {
        serverTick = tick;
        if (resumeAtTick < 0 || tick < resumeAtTick) {
            return null;
        }
        synchronized (MODE_LOCK) {
            if (parallelAllowed || forcedSerial || resumeAtTick < 0 || tick < resumeAtTick) {
                return null;
            }
            String previous = degradeReason;
            parallelAllowed = true;
            degradeReason = null;
            resumeAtTick = -1L;
            // A notice nobody has read yet is out of date now.
            SERIAL_NOTICE.set(null);
            ParallelNaturalSpawner.resumeParallel();
            LOGGER.warn("tessellate: resumed multithreaded ticking automatically after: {}",
                previous);
            return "Tessellate resumed multithreaded ticking (retry " + incidents + " of "
                + RETRY_TICKS.length + ") after: " + previous + ".";
        }
    }

    // Main thread: when parallel ticking will be tried again, in server ticks, or -1.
    public static long resumeAtTick() {
        return resumeAtTick;
    }

    public static void forceSerial(String reason) {
        synchronized (MODE_LOCK) {
            // An override also ends any cooldown: it is an incompatibility, not an incident.
            forcedSerial = true;
            resumeAtTick = -1L;
            if (parallelAllowed) {
                parallelAllowed = false;
                degradeReason = reason;
                LOGGER.warn("tessellate: using serial region ticking: {}", reason);
            }
        }
    }

    // The operator asked to try parallel ticking again after an incident. Main thread, between
    // ticks. Returns null on success, or why it cannot resume. A configured or remote
    // compatibility override is not an incident, so it is not resumed.
    @Nullable
    public static String resumeParallel() {
        synchronized (MODE_LOCK) {
            if (parallelAllowed) {
                return "multithreaded ticking is already on";
            }
            if (forcedSerial) {
                return "single-threaded ticking was set by a compatibility override ("
                    + degradeReason + ")";
            }
            String previous = degradeReason;
            parallelAllowed = true;
            degradeReason = null;
            resumeAtTick = -1L;
            SERIAL_NOTICE.set(null);
            LOGGER.warn("tessellate: an operator resumed multithreaded ticking after: {}",
                previous);
            return null;
        }
    }

    public static boolean forcedSerial() {
        return forcedSerial;
    }

    // The message for operators about the latest switch to serial ticking, once. Main thread.
    @Nullable
    public static String takeSerialNotice() {
        return SERIAL_NOTICE.getAndSet(null);
    }

    // No operator was online to read it: keep it for the next one who is.
    public static void keepSerialNotice(String notice) {
        SERIAL_NOTICE.compareAndSet(null, notice);
    }

    // A worker asked for a chunk that was not already loaded.
    //
    // It cannot fetch one without blocking on the main thread, which is waiting for it, so the
    // only safe response is to stop ticking in parallel.
    public static void reportUnavailableChunk(int chunkX, int chunkZ, Object status) {
        UNAVAILABLE_CHUNKS.incrementAndGet();
        Object subject = org.texboobcat.tessellate.guard.RegionThreadContext.currentSubject();
        if (subject != null && TypeFallback.demoteSubject(subject,
                "needed unloaded chunk [" + chunkX + ", " + chunkZ + "] at status " + status,
                null)) {
            return;
        }
        degradeToSerial("unloaded_chunk", "a region worker needed chunk [" + chunkX + ", "
            + chunkZ + "] at status " + status + ", which was not loaded. Fetching it would "
            + "have required the main thread.");
    }

    public static void reset() {
        INDEXES.clear();
        THROTTLED_REGION_TICKS.set(0L);
        REGION_PHASE_NANOS.clear();
        VIOLATIONS.clear();
        parallelAllowed = true;
        degradeReason = null;
        forcedSerial = false;
        shuttingDown = false;
        incidents = 0;
        lastIncidentTick = 0L;
        resumeAtTick = -1L;
        serverTick = 0L;
        SERIAL_NOTICE.set(null);
        UNAVAILABLE_CHUNKS.set(0);
        DeferredMainThreadWork.reset();
        PhaseStats.reset();
        MainThreadBoundaries.reset();
        ParallelNaturalSpawner.reset();
        TypeFallback.reset();
        org.texboobcat.tessellate.guard.Ownership.resetWriteCounts();
        EntityMainThreadRetry.reset();
        NavigationUpdates.reset();
        CompatibilityTicks.resetCounters();
        SharedStateHandoff.reset();
    }
}
