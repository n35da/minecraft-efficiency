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
        assertTrue(RegionTracker.markSerial("first incident"));
        assertFalse(RegionTracker.markSerial("second incident"));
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
        DeferredMainThreadWork.deferTickRerun(() -> ran.add("rerun"));
        DeferredMainThreadWork.defer(writes, () -> {
            throw new StackOverflowError("endless neighbour updates");
        });
        org.texboobcat.tessellate.api.TessellateApi.executeOnMainThread(() -> ran.add("mod"));
        DeferredMainThreadWork.defer(writes, () -> ran.add("third"));
        RegionTracker.beginShutdown();
        DeferredMainThreadWork.drain();
        assertTrue(ran.equals(java.util.List.of("mod", "third")), ran.toString());
        assertTrue(DeferredMainThreadWork.failedAtShutdown() == 3);
        assertTrue(DeferredMainThreadWork.skippedAtShutdown() == 1);
        assertTrue(DeferredMainThreadWork.pendingCount() == 0);

        RegionTracker.serverStarting();
        assertFalse(RegionTracker.shuttingDown());
    }

    @Test
    void threeIncidentsAreRetriedAutomaticallyAndTheFourthIsNot() {
        long[] waits = {1_200L, 6_000L, 18_000L};
        long now = 100L;
        RegionTracker.onServerTick(now);
        for (long wait : waits) {
            assertTrue(RegionTracker.markSerial("incident"));
            assertNull(RegionTracker.onServerTick(now + wait - 1));
            assertFalse(RegionTracker.parallelAllowed());
            assertNotNull(RegionTracker.onServerTick(now + wait));
            assertTrue(RegionTracker.parallelAllowed());
            now += wait;
        }
        assertTrue(RegionTracker.markSerial("fourth incident"));
        assertTrue(RegionTracker.resumeAtTick() < 0);
        assertNull(RegionTracker.onServerTick(now + 1_000_000L));
        assertFalse(RegionTracker.parallelAllowed());
        assertTrue(RegionTracker.takeSerialNotice().contains("stays off"));
    }

    @Test
    void anOverrideDuringACooldownIsNotResumed() {
        RegionTracker.onServerTick(0L);
        assertTrue(RegionTracker.markSerial("incident"));
        RegionTracker.forceSerial("configured override");
        assertNull(RegionTracker.onServerTick(10_000L));
        assertFalse(RegionTracker.parallelAllowed());
    }
}
