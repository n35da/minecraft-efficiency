package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertThrows;

class RegionWorkersTest {

    @Test
    void awaitIdleCannotPassALiveRegionTask() throws Exception {
        RegionWorkers.TaskTracker tasks = new RegionWorkers.TaskTracker();
        tasks.started();
        CompletableFuture<Void> idle = CompletableFuture.runAsync(tasks::awaitIdle);
        assertThrows(TimeoutException.class, () -> idle.get(50, TimeUnit.MILLISECONDS));

        tasks.finished();
        idle.get(1, TimeUnit.SECONDS);
    }

    @Test
    void outOfMemoryIsFoundThroughWrappersButStackOverflowIsNot() {
        OutOfMemoryError oom = new OutOfMemoryError("test");
        RuntimeException wrapped = new IllegalStateException("region tick failed",
            new RuntimeException("tick failed for minecraft:pig", oom));
        org.junit.jupiter.api.Assertions.assertSame(oom, RegionWorkers.fatalError(wrapped));

        RuntimeException suppressedHolder = new IllegalStateException("first");
        suppressedHolder.addSuppressed(new RuntimeException(new InternalError("test")));
        org.junit.jupiter.api.Assertions.assertTrue(
            RegionWorkers.fatalError(suppressedHolder) instanceof InternalError);

        RuntimeException overflow = new IllegalStateException(new StackOverflowError());
        org.junit.jupiter.api.Assertions.assertNull(RegionWorkers.fatalError(overflow));
        org.junit.jupiter.api.Assertions.assertNull(
            RegionWorkers.fatalError(new IllegalStateException("plain")));
    }
}
