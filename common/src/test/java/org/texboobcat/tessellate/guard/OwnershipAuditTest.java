package org.texboobcat.tessellate.guard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.Regionizer;
import org.texboobcat.tessellate.region.RegionizerListener;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnershipAuditTest {

    private static final Object LEVEL = new Object();
    private static final Object OTHER_LEVEL = new Object();

    private ViolationLog log;
    private Regionizer regionizer;
    private Region near;
    private Region far;
    private final List<String> demoted = new ArrayList<>();

    @BeforeEach
    void setUp() {
        log = new ViolationLog();
        RegionThreadContext.clear();
        Ownership.configureAudit(Ownership.AuditMode.AUDIT);
        Ownership.resetWriteCounts();
        demoted.clear();
        Ownership.installSubjectHooks(new Ownership.SubjectHooks() {
            @Override
            public String describe(Object subject) {
                return String.valueOf(subject);
            }

            @Override
            public void demote(Object subject, String reason) {
                demoted.add(subject + ": " + reason);
            }
        });

        regionizer = new Regionizer(2, 2, RegionizerListener.NOOP);
        regionizer.queueAddChunk(0, 0);
        regionizer.queueAddChunk(200, 200);
        regionizer.update();
        near = regionizer.regionForChunk(0, 0);
        far = regionizer.regionForChunk(200, 200);
        assertNotNull(near);
        assertNotNull(far);
        assertNotSame(near, far);
    }

    @AfterEach
    void tearDown() {
        RegionThreadContext.clear();
        Ownership.configureAudit(Ownership.AuditMode.AUDIT);
    }

    private static long chunk(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
    }

    private void bindNear() {
        RegionThreadContext.enter(near, "overworld", LEVEL, regionizer::regionForChunkLong);
    }

    @Test
    void mainThreadIsNeverAudited() {
        assertTrue(Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log));
        assertEquals(0, log.total());
    }

    @Test
    void ownChunksAreAllowed() {
        bindNear();
        assertTrue(Ownership.audit(LEVEL, chunk(0, 0), Ownership.Mode.WRITE, log));
        assertTrue(Ownership.audit(LEVEL, chunk(0, 0), Ownership.Mode.READ, log));
        assertEquals(0, log.total());
    }

    @Test
    void readingAnotherRegionsChunkIsLogged() {
        bindNear();
        assertFalse(Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.READ, log));
        assertEquals(1, log.total());
    }

    @Test
    void writingAnotherRegionsChunkIsLogged() {
        bindNear();
        assertFalse(Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log));
        assertEquals(1, log.total());
    }

    @Test
    void readingUnownedChunksIsAllowedButFarWritesAreNot() {
        bindNear();
        assertTrue(Ownership.audit(LEVEL, chunk(100, 100), Ownership.Mode.READ, log));
        assertFalse(Ownership.audit(LEVEL, chunk(100, 100), Ownership.Mode.WRITE, log));
        assertEquals(1, log.total());
    }

    @Test
    void otherLevelsOnlyFlagWrites() {
        bindNear();
        assertTrue(Ownership.audit(OTHER_LEVEL, chunk(0, 0), Ownership.Mode.READ, log));
        assertFalse(Ownership.audit(OTHER_LEVEL, chunk(0, 0), Ownership.Mode.WRITE, log));
        assertEquals(1, log.total());
    }

    @Test
    void offModeRecordsNothing() {
        Ownership.configureAudit(Ownership.AuditMode.OFF);
        bindNear();
        assertTrue(Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log));
        assertEquals(0, log.total());
    }

    @Test
    void auditModeDoesNotDemote() {
        bindNear();
        Object previous = RegionThreadContext.currentBinding().enterSubject("test:mob");
        Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        RegionThreadContext.currentBinding().exitSubject(previous);
        assertTrue(demoted.isEmpty());
        assertEquals("test:mob", log.entries().get(0).subject());
    }

    @Test
    void demoteModeDemotesTheTickingTypeOnItsThirdWrite() {
        Ownership.configureAudit(Ownership.AuditMode.DEMOTE);
        bindNear();
        Object previous = RegionThreadContext.currentBinding().enterSubject("test:mob");
        Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        assertTrue(demoted.isEmpty(), "demoted before the third write: " + demoted);
        Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        RegionThreadContext.currentBinding().exitSubject(previous);
        assertEquals(1, demoted.size());
        assertTrue(demoted.get(0).startsWith("test:mob"));
    }

    @Test
    void writesFurtherApartThanTenMinutesStartTheCountAgain() {
        long[] now = {0L};
        Ownership.useClockForTests(() -> now[0]);
        try {
            Ownership.configureAudit(Ownership.AuditMode.DEMOTE);
            bindNear();
            Object previous = RegionThreadContext.currentBinding().enterSubject("test:slow");
            for (int i = 0; i < 6; i++) {
                Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
                now[0] += 301_000_000_000L;
            }
            RegionThreadContext.currentBinding().exitSubject(previous);
            assertTrue(demoted.isEmpty(), "writes five minutes apart demoted: " + demoted);
        } finally {
            Ownership.useClockForTests(null);
        }
    }

    @Test
    void resettingTheCountsLetsATypeBeDemotedAgainInTheNextWorld() {
        Ownership.configureAudit(Ownership.AuditMode.DEMOTE);
        bindNear();
        Object previous = RegionThreadContext.currentBinding().enterSubject("test:mob");
        for (int i = 0; i < 3; i++) {
            Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        }
        // What a server stop runs.
        org.texboobcat.tessellate.region.RegionTracker.reset();
        Ownership.configureAudit(Ownership.AuditMode.DEMOTE);
        for (int i = 0; i < 3; i++) {
            Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.WRITE, log);
        }
        RegionThreadContext.currentBinding().exitSubject(previous);
        assertEquals(2, demoted.size());
    }

    @Test
    void demoteModeNeverDemotesForReads() {
        Ownership.configureAudit(Ownership.AuditMode.DEMOTE);
        bindNear();
        Object previous = RegionThreadContext.currentBinding().enterSubject("test:reader");
        for (int i = 0; i < 5; i++) {
            Ownership.audit(LEVEL, chunk(200, 200), Ownership.Mode.READ, log);
        }
        RegionThreadContext.currentBinding().exitSubject(previous);
        assertTrue(demoted.isEmpty(), "reads demoted a type: " + demoted);
    }

    @Test
    void heavyViolationsAreSampled() {
        bindNear();
        for (int i = 0; i < 1000; i++) {
            Ownership.audit(LEVEL, chunk(200 + (i % 2), 200), Ownership.Mode.WRITE, log);
        }
        assertEquals(1000, log.total());
        assertTrue(log.unsampled() > 900);
    }

    @Test
    void auditModeNamesParse() {
        assertEquals(Ownership.AuditMode.DEMOTE,
            Ownership.AuditMode.parse(" Demote ", Ownership.AuditMode.AUDIT));
        assertEquals(Ownership.AuditMode.AUDIT,
            Ownership.AuditMode.parse("nonsense", Ownership.AuditMode.AUDIT));
    }
}
