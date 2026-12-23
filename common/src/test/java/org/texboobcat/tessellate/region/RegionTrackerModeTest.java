package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionTrackerModeTest {

    @AfterEach
    void reset() {
        RegionTracker.reset();
    }

    @Test
    void anIncidentCanBeResumedOnceAndIsReportedOnce() {
        RegionTracker.degradeToSerial("test_incident", "first incident");
        RegionTracker.degradeToSerial("test_incident", "second incident");
        assertFalse(RegionTracker.parallelAllowed());
        String notice = RegionTracker.takeSerialNotice();
        assertNotNull(notice);
        assertTrue(notice.contains("first incident"));
        assertNull(RegionTracker.takeSerialNotice());

        RegionTracker.keepSerialNotice(notice);
        assertNotNull(RegionTracker.takeSerialNotice());

        assertNull(RegionTracker.resumeParallel());
        assertTrue(RegionTracker.parallelAllowed());
        assertNotNull(RegionTracker.resumeParallel());
    }

    @Test
    void aCompatibilityOverrideIsNotResumed() {
        RegionTracker.forceSerial("configured override");
        assertNotNull(RegionTracker.resumeParallel());
        assertFalse(RegionTracker.parallelAllowed());
        assertTrue(RegionTracker.forcedSerial());
    }

    @Test
    void shutdownDrainSkipsFailingItemsAndWholeTickReruns() {
        java.util.List<String> ran = new java.util.ArrayList<>();
        var writes = MainThreadBoundaries.Boundary.CROSS_REGION_WRITES;
        DeferredMainThreadWork.defer(writes, () -> {
            throw new IllegalStateException("first fails");
        });
        DeferredMainThreadWork.defer(writes, () -> {
            throw new IllegalStateException("second fails");
        });
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
            () -> ran.add("rerun"));
        DeferredMainThreadWork.defer(writes, () -> ran.add("third"));
        RegionTracker.beginShutdown();
        DeferredMainThreadWork.drain();
        assertTrue(ran.equals(java.util.List.of("third")), ran.toString());
        assertTrue(DeferredMainThreadWork.failedAtShutdown() == 2);
        assertTrue(DeferredMainThreadWork.skippedAtShutdown() == 1);
        assertTrue(DeferredMainThreadWork.pendingCount() == 0);
    }
}
