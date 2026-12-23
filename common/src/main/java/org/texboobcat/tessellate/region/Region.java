package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;

// A connected component of entity-ticking sections.
//
// A region records its sections, tick state, timing, and latest worker thread.
//
// Contains no Minecraft types.
public final class Region {

    private final int id;
    private final int sectionShift;
    private final LongSet sections = new LongOpenHashSet();
    private final LongSet sectionsView = LongSets.unmodifiable(this.sections);

    private volatile long lastTickNanos;
    private volatile long lastBlockEntityNanos;
    private volatile int lastWorkerIndex = -1;
    private volatile String lastThreadName = "not run";

    // Tick every divisor-th server tick. 1 means every tick.
    //
    // This is the isolation mechanism. A region whose work does not fit in the server's budget
    // is ticked less often rather than being allowed to push the whole tick over 50 ms, so it runs
    // in slow motion while every other region keeps its full rate. Set by RegionThrottle
    // from measured cost, once per level tick, before any subsystem runs.
    private volatile int tickDivisor = 1;

    // Offset within the divisor cycle, so throttled regions do not all land on the same tick.
    //
    // Without it, several regions throttled to 1/4 would every fourth tick all fire together
    // and reproduce the very spike the throttle exists to remove.
    private volatile int phase;

    private long exemptThisTick;
    private volatile long lastExemptNanos;

    // Throttle notices (ThrottleNotices). Main thread only.
    private long throttleStateSince;
    private boolean throttleStateThrottled;
    private boolean throttleNoticeSent;

    // Cost estimate: scheduled/chunk/entity work plus block-entity work for one full tick.
    private volatile long costNanos;

    public Region(int id, int sectionShift) {
        this.id = id;
        this.sectionShift = sectionShift;
    }

    public int id() {
        return this.id;
    }

    public int sectionShift() {
        return this.sectionShift;
    }

    public int sectionCount() {
        return this.sections.size();
    }

    // Live, read-only view. The regionizer owns mutation.
    public LongSet sections() {
        return this.sectionsView;
    }

    void addSection(long section) {
        this.sections.add(section);
    }

    void removeSection(long section) {
        this.sections.remove(section);
    }

    void addAllSections(LongSet other) {
        this.sections.addAll(other);
    }

    public boolean ownsSection(long section) {
        return this.sections.contains(section);
    }

    // The cell or one of its eight neighbours belongs to this region. Cells of different regions
    // are at least three apart, so no other region can be writing such a cell.
    public boolean ownsSectionOrNeighbour(int sectionX, int sectionZ) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (ownsSection(RegionSectionPos.pack(sectionX + dx, sectionZ + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean ownsChunk(int chunkX, int chunkZ) {
        return this.sections.contains(RegionSectionPos.fromChunk(chunkX, chunkZ, this.sectionShift));
    }

    public boolean ownsChunkLong(long chunkPos) {
        return this.sections.contains(RegionSectionPos.fromChunkLong(chunkPos, this.sectionShift));
    }

    public void recordTick(long nanos) {
        this.lastTickNanos = nanos;
        this.lastExemptNanos = Math.min(this.exemptThisTick, nanos);
        this.exemptThisTick = 0L;
    }

    // Time spent this tick on entities that tick on every tick even when the region is sliced
    // (players and what carries them; ThrottleSlices). Written by the worker ticking this region.
    void addExemptNanos(long nanos) {
        this.exemptThisTick += nanos;
    }

    // A whole-region estimate of the last tick. Only the sliced part ran a 1/divisor share, so
    // only that part is scaled up; exempt entities already ran in full (review-mt20 R1).
    public long scaledTickNanos() {
        long exempt = this.lastExemptNanos;
        return exempt + (this.lastTickNanos - exempt) * Math.max(1, this.tickDivisor);
    }

    public long lastTickNanos() {
        return this.lastTickNanos;
    }

    // Kept separate from the entity figure so the two costs stay distinguishable.
    public void recordBlockEntityTick(long nanos) {
        this.lastBlockEntityNanos = nanos;
    }

    public long lastBlockEntityNanos() {
        return this.lastBlockEntityNanos;
    }

    public void recordExecutionThread(String threadName, int workerIndex) {
        this.lastThreadName = threadName;
        this.lastWorkerIndex = workerIndex;
    }

    public String lastThreadName() {
        return this.lastThreadName;
    }

    public int lastWorkerIndex() {
        return this.lastWorkerIndex;
    }

    // ---- throttling ---------------------------------------------------------------------------

    public int tickDivisor() {
        return this.tickDivisor;
    }

    public void setTickDivisor(int divisor) {
        if (divisor != this.tickDivisor) {
            this.tickDivisor = divisor;
            // Re-derive the phase from the id so regions with the same divisor spread across the
            // cycle deterministically, rather than all firing on the same tick.
            this.phase = divisor <= 1 ? 0 : Math.floorMod(this.id * 2654435761L, divisor);
        }
    }

    // Which slice of this region's work runs on this tick.
    //
    // A throttled region ticks a 1/divisor share of its members every tick rather than
    // all of them every divisor-th tick. Each member still advances at exactly
    // 20/divisor TPS at the same slow rate, but the cost is spread evenly instead of
    // arriving as one spike.
    //
    // Returns the slice index, or -1 when the region is unthrottled and everything runs
    public int sliceOn(long serverTick) {
        return this.tickDivisor <= 1 ? -1 : Math.floorMod(serverTick + this.phase, this.tickDivisor);
    }

    // Whether a member with this stable key belongs to the slice running on this tick.
    public boolean memberInSlice(int memberKey, int slice) {
        return slice < 0 || Math.floorMod(memberKey, this.tickDivisor) == slice;
    }

    // Whether this region has been slowed, or back at full speed after being reported slowed,
    // for holdNanos, and operators have not been told yet.
    boolean throttleNoticeDue(long nowNanos, long holdNanos) {
        boolean throttled = this.tickDivisor > 1;
        if (throttled != this.throttleStateThrottled || this.throttleStateSince == 0L) {
            this.throttleStateThrottled = throttled;
            this.throttleStateSince = nowNanos;
            return false;
        }
        return nowNanos - this.throttleStateSince >= holdNanos
            && throttled != this.throttleNoticeSent;
    }

    // Marks the notice told and returns its text.
    String takeThrottleNotice(String levelKey) {
        boolean throttled = this.tickDivisor > 1;
        this.throttleNoticeSent = throttled;
        String where = "the area around " + describeCentre() + " in " + levelKey;
        return throttled
            ? "Tessellate is ticking " + where + " at " + ThrottleNotices.speed(this.tickDivisor)
                + " normal speed to keep the server at 20 ticks per second. Players and what "
                + "they ride are not slowed."
            : "Tessellate is ticking " + where + " at normal speed again.";
    }

    private String describeCentre() {
        if (this.sections.isEmpty()) {
            return "an empty region";
        }
        long section = this.sections.iterator().nextLong();
        int size = 16 << this.sectionShift;
        return "x " + (RegionSectionPos.x(section) * size + size / 2)
            + ", z " + (RegionSectionPos.z(section) * size + size / 2);
    }

    public int phase() {
        return this.phase;
    }

    // Measured cost of one full tick of this region, used to choose the divisor.
    public long costNanos() {
        return this.costNanos;
    }

    // Tests set an estimate directly, without the per-sample limit.
    void seedCostForTests(long nanos) {
        this.costNanos = nanos;
    }

    // Below this, a sample is never cut down: tiny regions need room to grow from nothing.
    private static final long MIN_SAMPLE_CAP_NANOS = 1_000_000L;

    // floorNanos: the throttle's minimum region cost (minThrottleMillis).
    public void updateCost(long entityNanos, long blockEntityNanos, long floorNanos) {
        // One sample counts at most four times the current estimate (and, for a new region, at
        // most the floor). Cost is wall time, so a garbage collection pause or a worker losing
        // its CPU would otherwise read as an expensive region and throttle it for several ticks
        // after the stall was over (review-mt21 T1). A region that really is expensive still
        // reaches its true cost within a few ticks: the estimate can grow 1.75 times a tick.
        long cap = Math.max(Math.max(4 * this.costNanos, floorNanos), MIN_SAMPLE_CAP_NANOS);
        long observed = Math.min(entityNanos + blockEntityNanos, cap);
        // Exponential moving average: a single expensive tick should nudge the divisor, not swing
        // it, or the throttle oscillates and the region visibly stutters.
        this.costNanos = this.costNanos == 0 ? observed : (this.costNanos * 3 + observed) / 4;
    }

    @Override
    public String toString() {
        return "Region#" + this.id + "{sections=" + this.sections.size() + "}";
    }
}
