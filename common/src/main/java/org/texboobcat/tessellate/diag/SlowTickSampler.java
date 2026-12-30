package org.texboobcat.tessellate.diag;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

// Logs where the server thread is during a slow tick, while the tick is still running.
//
// The PC's travel runs show one tick of 3 to 5 s soon after players start flying, on every build
// (q39 to q43), far below the stall watchdog's 30 s. Vanilla only says "Can't keep up" afterwards.
// The watchdog thread calls poll() every 250 ms; once a tick has run longer than the threshold it
// logs the server thread's top frames, again at each further multiple of it, a few times per tick
// and a bounded number of times per run, so a server that is merely slow does not flood its log.
final class SlowTickSampler {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int PER_TICK = 4;
    private static final int PER_RUN = 40;
    private static final int FRAMES = 18;

    static volatile long slowNanos = Long.getLong("tessellate.slowTickMillis", 1_000L)
        * 1_000_000L;

    private long sampledBeat;
    private int samplesThisTick;
    private int total;

    // Watchdog thread only.
    void poll(Thread server, long beat, long now) {
        if (server == null || beat == 0L || slowNanos <= 0L) {
            return;
        }
        if (beat != this.sampledBeat) {
            this.sampledBeat = beat;
            this.samplesThisTick = 0;
        }
        long elapsed = now - beat;
        if (this.samplesThisTick >= PER_TICK || this.total >= PER_RUN
                || elapsed < slowNanos * (this.samplesThisTick + 1)) {
            return;
        }
        this.samplesThisTick++;
        this.total++;
        LOGGER.warn("tessellate: slow tick, {} ms so far; server thread {}: {}",
            elapsed / 1_000_000L, server.getState(), describe(server.getStackTrace(), FRAMES));
    }

    int total() {
        return this.total;
    }

    // "Class.method:line < Caller.method:line < ...", innermost first, without packages.
    static String describe(StackTraceElement[] frames, int max) {
        StringBuilder out = new StringBuilder(max * 48);
        int shown = Math.min(frames.length, max);
        for (int i = 0; i < shown; i++) {
            if (i > 0) {
                out.append(" < ");
            }
            StackTraceElement frame = frames[i];
            String cls = frame.getClassName();
            out.append(cls, cls.lastIndexOf('.') + 1, cls.length()).append('.')
                .append(frame.getMethodName()).append(':').append(frame.getLineNumber());
        }
        if (frames.length > shown) {
            out.append(" < ... ").append(frames.length - shown).append(" more");
        }
        return out.toString();
    }
}
