package org.texboobcat.tessellate.guard;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionSectionPos;

import javax.annotation.Nullable;

// The thread-ownership assertion layer.
//
// Resolution order, from the design:
//
// - main thread -> allowed
// - current region owns the chunk -> allowed
// - read of a chunk the region does not own, in its own level -> allowed, because the
// separation buffer between regions is read-shared
// - anything else -> violation
public final class Ownership {

    public enum Mode {
        READ,
        WRITE
    }

    // What the world-access audit does when a region worker touches a chunk it should not.
    //
    // OFF skips the audit entirely. AUDIT only records and logs. DEMOTE, the default (S12 change
    // 2), also moves the entity or block-entity type that was ticking to the main-thread phase once
    // it has made three audited writes within ten minutes (into another region's chunk, another
    // level, or an unowned chunk more than one cell away), so its later ticks cannot race.
    // Reads never demote: one harmless write or read should not slow a mod down for the session. The access itself is never blocked: cancelling a write halfway through
    // a mod's tick would leave worse state behind than the race it prevents.
    public enum AuditMode {
        OFF,
        AUDIT,
        DEMOTE;

        public static AuditMode parse(@Nullable String value, AuditMode fallback) {
            if (value == null) {
                return fallback;
            }
            for (AuditMode mode : values()) {
                if (mode.name().equalsIgnoreCase(value.strip())) {
                    return mode;
                }
            }
            return fallback;
        }
    }

    // Lets the Minecraft-facing code name and demote a subject without this class depending on
    // Minecraft types, so the guard stays unit-testable on a plain JVM.
    public interface SubjectHooks {
        String describe(Object subject);

        void demote(Object subject, String reason);
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("tessellate");
    private static final int READ = 1;
    private static final int WRITE = 2;
    // Every violation is counted; only the first few per region tick, then one in SAMPLE_EVERY,
    // pay for a stack walk to find the call site.
    private static final int FULLY_SAMPLED = 32;
    private static final int SAMPLE_EVERY = 64;

    private static volatile AuditMode auditMode = AuditMode.AUDIT;

    // DEMOTE moves a type after this many audited writes into another region, counted per type.
    static final int DEMOTE_AFTER_WRITES = 3;
    // Writes further apart than this start the count again, so stray writes spread over a server
    // that stays up for weeks do not add up to a demotion (review-mt20 R7).
    static final long WRITE_WINDOW_NANOS = 600_000_000_000L;
    private static final java.util.concurrent.ConcurrentHashMap<String, WriteCount>
        WRITES_BY_SUBJECT = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile java.util.function.LongSupplier clock = System::nanoTime;

    private static final class WriteCount {
        private int count;
        private long first;
        private boolean demoted;

        // True on the write that should demote: the third within the window, once.
        synchronized boolean add(long now) {
            if (this.demoted) {
                return false;
            }
            if (this.count == 0 || now - this.first > WRITE_WINDOW_NANOS) {
                this.count = 0;
                this.first = now;
            }
            this.count++;
            if (this.count >= DEMOTE_AFTER_WRITES) {
                this.demoted = true;
                return true;
            }
            return false;
        }
    }

    static void useClockForTests(java.util.function.LongSupplier testClock) {
        clock = testClock == null ? System::nanoTime : testClock;
    }
    private static volatile SubjectHooks hooks = new SubjectHooks() {
        @Override
        public String describe(Object subject) {
            return String.valueOf(subject);
        }

        @Override
        public void demote(Object subject, String reason) {
        }
    };

    private Ownership() {
    }

    public static void configureAudit(AuditMode mode) {
        auditMode = mode == null ? AuditMode.AUDIT : mode;
    }

    public static AuditMode auditMode() {
        return auditMode;
    }

    public static void installSubjectHooks(SubjectHooks subjectHooks) {
        hooks = java.util.Objects.requireNonNull(subjectHooks, "subjectHooks");
    }

    // True when a worker would read a chunk that another region owns in its own level, without
    // recording anything. Lets an entity tick move to the main thread before the read happens.
    public static boolean ownedByAnotherRegion(Object level, long chunkPos) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null || auditMode == AuditMode.OFF || binding.cachedAllows(chunkPos, READ)) {
            return false;
        }
        Object boundLevel = binding.level();
        if (boundLevel != null && boundLevel != level) {
            return false;
        }
        Region owner = binding.ownerOf(chunkPos);
        return owner != null && owner != binding.region();
    }

    // The world-access audit. Called from the chunk, block and block-entity chokepoints on every
    // access a region worker makes; returns immediately on the main thread.
    //
    // Rules, for a worker bound to region R in level L:
    //
    // - chunk owned by R -> allowed
    // - chunk owned by another region -> violation, read or write. Every region is ticking at the
    //   same time, so even a read sees a half-updated chunk.
    // - chunk owned by no region (the buffer between regions) -> reads allowed; writes allowed
    //   one cell beyond R, the spill an entity can make in one tick, and a violation further out
    // - another level -> reads allowed, because levels tick one after another; writes are a
    //   violation
    //
    // Returns true if the access was within the rules.
    public static boolean audit(Object level, long chunkPos, Mode mode, ViolationLog log) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null) {
            return true;
        }
        AuditMode current = auditMode;
        if (current == AuditMode.OFF) {
            return true;
        }
        int grant = mode == Mode.WRITE ? WRITE : READ;
        if (binding.cachedAllows(chunkPos, grant)) {
            return true;
        }

        String problem = classify(binding, level, chunkPos, mode);
        if (problem == null) {
            binding.cache(chunkPos, grant);
            return true;
        }
        recordAudit(binding, chunkPos, mode, problem, log, current);
        return false;
    }

    @Nullable
    private static String classify(RegionThreadContext.Binding binding, Object level, long chunkPos,
                                   Mode mode) {
        Region region = binding.region();
        Object boundLevel = binding.level();
        if (boundLevel != null && boundLevel != level) {
            return mode == Mode.WRITE ? "wrote a chunk in another level" : null;
        }
        Region owner = binding.ownerOf(chunkPos);
        if (owner == region) {
            return null;
        }
        if (owner != null) {
            return (mode == Mode.WRITE ? "wrote" : "read") + " a chunk owned by region#" + owner.id();
        }
        if (mode == Mode.READ) {
            return null;
        }
        long cell = RegionSectionPos.fromChunkLong(chunkPos, region.sectionShift());
        return ownsNeighbourOf(region, cell) ? null : "wrote an unowned chunk more than one cell away";
    }

    private static void recordAudit(RegionThreadContext.Binding binding, long chunkPos, Mode mode,
                                    String problem, ViolationLog log, AuditMode current) {
        int count = binding.countViolation();
        Object subject = binding.subject();
        if (count > FULLY_SAMPLED && count % SAMPLE_EVERY != 0) {
            log.recordUnsampled();
            demoteIfAsked(subject, problem, current, mode);
            return;
        }
        int chunkX = (int) chunkPos;
        int chunkZ = (int) (chunkPos >> 32);
        String site = callSite();
        String subjectName = subject == null ? "unknown" : describe(subject);
        boolean first = log.record(binding.region().id(), binding.levelKey(), chunkX, chunkZ, mode,
            site, subjectName);
        if (first) {
            LOGGER.warn("tessellate audit: region#{} ({}) {} [{}, {}] while ticking {}, at {}",
                binding.region().id(), binding.levelKey(), problem, chunkX, chunkZ, subjectName,
                site);
        }
        demoteIfAsked(subject, problem, current, mode);
    }

    public static void resetWriteCounts() {
        WRITES_BY_SUBJECT.clear();
    }

    private static void demoteIfAsked(@Nullable Object subject, String problem, AuditMode current,
                                      Mode mode) {
        if (current != AuditMode.DEMOTE || subject == null || mode != Mode.WRITE) {
            return;
        }
        if (WRITES_BY_SUBJECT.computeIfAbsent(describe(subject), key -> new WriteCount())
                .add(clock.getAsLong())) {
            try {
                hooks.demote(subject, "ownership audit: " + problem);
            } catch (RuntimeException failure) {
                LOGGER.warn("tessellate audit: could not demote {}", describe(subject), failure);
            }
        }
    }

    private static String describe(Object subject) {
        try {
            return hooks.describe(subject);
        } catch (RuntimeException failure) {
            return String.valueOf(subject);
        }
    }

    // Returns true if the access is permitted. In degrade mode a violation returns false but does
    // not throw, because aborting mid-operation would leave partially applied state.
    public static boolean check(String levelKey, long chunkPos, Mode mode, ViolationLog log, boolean strict) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null) {
            return true;
        }

        Region region = binding.region();
        boolean sameLevel = binding.levelKey().equals(levelKey);
        if (sameLevel && region.ownsChunkLong(chunkPos)) {
            return true;
        }
        if (sameLevel && mode == Mode.READ) {
            return true;
        }

        int chunkX = (int) chunkPos;
        int chunkZ = (int) (chunkPos >> 32);
        String site = callSite();

        String message = "region#" + region.id() + " (" + binding.levelKey() + ") performed a "
            + mode + " on " + levelKey + " chunk [" + chunkX + ", " + chunkZ
            + "] it does not own, at " + site;

        if (strict) {
            throw new RegionViolationException(message);
        }
        log.record(region.id(), levelKey, chunkX, chunkZ, mode, site);
        return false;
    }

    // Whether the current thread may write to the entity-storage shard for cell.
    //
    // Sharding gives a region exclusive ownership of its cells, but a worker legitimately writes
    // one cell beyond them: an entity it ticks can step across a cell boundary, and the write lands
    // in the neighboring shard. Two regions cannot both reach the same
    // neighbor because the merge radius keeps distinct regions at least three cells apart while
    // a tick's movement spills at most one. That is a bounded argument rather than an
    // unconditional one, so it is checked rather than trusted.
    //
    // Reads are not checked. The buffer between regions is read-shared by design, and the read
    // path is the hottest in the game.
    //
    // Returns true if the access is permitted
    public static boolean checkRegionCell(long cell, ViolationLog log, boolean strict) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null) {
            return true;
        }

        Region region = binding.region();
        if (region.ownsSection(cell) || ownsNeighbourOf(region, cell)) {
            return true;
        }

        int cellX = RegionSectionPos.x(cell);
        int cellZ = RegionSectionPos.z(cell);
        String site = callSite();
        String message = "region#" + region.id() + " (" + binding.levelKey()
            + ") wrote entity storage for cell " + RegionSectionPos.toString(cell)
            + ", which is neither its own nor adjacent to it, at " + site;

        if (strict) {
            throw new RegionViolationException(message);
        }
        log.record(region.id(), binding.levelKey(), cellX, cellZ, Mode.WRITE, site);
        return false;
    }

    private static boolean ownsNeighbourOf(Region region, long cell) {
        int cellX = RegionSectionPos.x(cell);
        int cellZ = RegionSectionPos.z(cell);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx != 0 || dz != 0)
                    && region.ownsSection(RegionSectionPos.pack(cellX + dx, cellZ + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    // Reports the main thread touching state a region worker is currently using.
    //
    // The mirror image of checkRegionCell, and the one that matters for enabling
    // parallel ticking. With independent region loops there is no phase in which no worker is
    // running, so every main-thread code path that touches region-owned state has to lease the
    // region first. Enumerating those paths by reading the server is hopeless; this makes the
    // server enumerate them, the same way the entity-section diagnostic found the original blocker.
    public static void reportMainThreadRace(String levelKey, int regionId, long cell,
                                            ViolationLog log, boolean strict) {
        String site = callSite();
        String message = "main thread touched cell " + RegionSectionPos.toString(cell)
            + " while region#" + regionId + " (" + levelKey + ") was still ticking it, at " + site;

        if (strict) {
            throw new RegionViolationException(message);
        }
        log.record(regionId, levelKey, RegionSectionPos.x(cell), RegionSectionPos.z(cell),
            Mode.WRITE, site);
    }

    private static final String SELF = Ownership.class.getName();

    // First stack frame outside this class, which is the code that actually made the access.
    //
    // Filtered on this class rather than on a package prefix: a prefix filter would also skip
    // legitimate callers that happen to live in the same package.
    private static String callSite() {
        return StackWalker.getInstance()
            .walk(frames -> frames
                .filter(f -> !f.getClassName().equals(SELF))
                .findFirst()
                .map(f -> f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber())
                .orElse("unknown"));
    }
}
