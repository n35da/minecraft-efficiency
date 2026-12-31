package org.texboobcat.tessellate.guard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.region.Region;

class RegionThreadContextTest {

    private static final class Bound extends RegionThreadContext.BoundThread {
        private Bound(Runnable target) {
            super(target, "bound");
        }
    }

    @Test
    void everyThreadSeesOnlyItsOwnBinding() throws InterruptedException {
        CyclicBarrier together = new CyclicBarrier(4);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            Region region = new Region(t, 2);
            Runnable work = () -> {
                try {
                    check(region, together);
                } catch (Throwable wrong) {
                    failure.set(wrong);
                    together.reset();
                }
            };
            // Region workers carry their binding, other threads have it in a ThreadLocal.
            threads.add(t % 2 == 0 ? new Bound(work) : new Thread(work));
        }
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }
        assertNull(failure.get(), () -> String.valueOf(failure.get()));
        assertTrue(RegionThreadContext.onMainThread());
    }

    private static void check(Region region, CyclicBarrier together) throws Exception {
        assertNull(RegionThreadContext.currentBinding());
        assertNull(RegionThreadContext.currentSubject());
        assertTrue(RegionThreadContext.onMainThread());
        for (int round = 0; round < 50; round++) {
            RegionThreadContext.enter(region, "level");
            RegionThreadContext.currentBinding().enterSubject(region);
            together.await();
            assertSame(region, RegionThreadContext.current());
            assertSame(region, RegionThreadContext.currentSubject());
            assertEquals("level", RegionThreadContext.currentBinding().levelKey());
            together.await();
            RegionThreadContext.exit();
            assertNull(RegionThreadContext.currentBinding());
            assertTrue(RegionThreadContext.onMainThread());
        }
    }
}
