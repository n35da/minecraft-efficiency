package org.texboobcat.tessellate.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SlowTickSamplerTest {

    @Test
    void describesFramesInnermostFirstWithoutPackages() {
        StackTraceElement[] frames = {
            new StackTraceElement("a.b.Inner", "work", "Inner.java", 12),
            new StackTraceElement("Outer", "run", "Outer.java", 3),
            new StackTraceElement("c.Third", "go", "Third.java", 7),
        };
        assertEquals("Inner.work:12 < Outer.run:3 < ... 1 more",
            SlowTickSampler.describe(frames, 2));
        assertEquals("Inner.work:12 < Outer.run:3 < Third.go:7",
            SlowTickSampler.describe(frames, 5));
    }

    @Test
    void samplesASlowTickAFewTimesOnly() {
        SlowTickSampler sampler = new SlowTickSampler();
        long ms = 1_000_000L;
        long saved = SlowTickSampler.slowNanos;
        SlowTickSampler.slowNanos = 1_000L * ms;
        try {
            Thread self = Thread.currentThread();
            // Nothing below the threshold; then once per further second, four times at most.
            for (long t = 0; t <= 10_000; t += 250) {
                sampler.poll(self, 1L, 1L + t * ms);
            }
        } finally {
            SlowTickSampler.slowNanos = saved;
        }
        assertEquals(4, sampler.total());
        // A new tick starts counting again.
        sampler.poll(Thread.currentThread(), 2L, 2L + 1_500L * ms);
        assertEquals(5, sampler.total(), "a new tick of 1.5 s is sampled once");
    }
}
