package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoppedTickTest {

    // Other tests on this thread make stopped ticks as well.
    @BeforeEach
    @AfterEach
    void forget() {
        StoppedTick.clear();
    }

    @Test
    void aRealFailureIsThrownAtOnce() {
        IllegalStateException crash = new IllegalStateException("crash");
        assertSame(crash, assertThrows(IllegalStateException.class,
            () -> StoppedTick.holdBack(crash, true)));
        assertDoesNotThrow(StoppedTick::throwHeld);
    }

    @Test
    void aStoppedTickIsThrownLaterEvenWhenAnotherModWrappedIt() {
        EntityMainThreadRetry.Miss miss = EntityMainThreadRetry.miss(1, 2, "full");
        assertTrue(StoppedTick.pending());
        assertDoesNotThrow(() -> StoppedTick.holdBack(new RuntimeException("script", miss), false));
        assertSame(miss, assertThrows(EntityMainThreadRetry.Miss.class, StoppedTick::throwHeld));
        assertDoesNotThrow(StoppedTick::throwHeld);
        StoppedTick.clear();
        assertFalse(StoppedTick.pending());
    }

    @Test
    void scriptsRunOneAtATimeAndMayNest() throws InterruptedException {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 500; i++) {
                    ScriptEvents.call(() -> ScriptEvents.call(() -> {
                        most.accumulateAndGet(running.incrementAndGet(), Math::max);
                        Thread.yield();
                        return running.decrementAndGet();
                    }));
                }
            });
            threads[t].start();
        }
        start.countDown();
        for (Thread thread : threads) {
            thread.join(30_000);
        }
        assertEquals(1, most.get());
    }
}
