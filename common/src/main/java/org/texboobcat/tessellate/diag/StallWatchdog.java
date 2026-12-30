package org.texboobcat.tessellate.diag;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.io.IOException;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.MonitorInfo;
import java.lang.management.ThreadInfo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

// Writes a thread dump when the server thread stops calling tickServer.
//
// Vanilla calls tickServer every 50 ms, also while the server is paused because it is empty,
// so a long gap means the server thread is stuck inside something. External tools cannot always
// attach (jstack fails on some Windows setups), so the dump is taken from inside the JVM and
// written to a file first, before anything goes to the console, in case the console is what is
// blocked.
public final class StallWatchdog {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static volatile long stallNanos = Long.getLong("tessellate.stallSeconds", 30L)
        * 1_000_000_000L;
    private static volatile long pollMillis = 250L;
    private static final SlowTickSampler SLOW_TICKS = new SlowTickSampler();

    private static volatile long lastBeat;
    // When the oldest console command that has not run yet was typed, or 0 when none waits.
    private static volatile long consoleWaitingSince;
    private static volatile Thread serverThread;
    private static volatile Thread watcher;
    private static volatile boolean reported;
    private static volatile boolean stopped;
    private static volatile Path dumpDir = Path.of("logs").toAbsolutePath();

    private StallWatchdog() {
    }

    // Called from the server thread at the start of every tickServer, also while paused.
    public static void heartbeat() {
        lastBeat = System.nanoTime();
        if (serverThread == null) {
            serverThread = Thread.currentThread();
        }
        if (watcher == null && !stopped) {
            // Do not depend on a lifecycle event having fired: the first tick starts it.
            start(Path.of("").toAbsolutePath());
        }
        if (reported && consoleWaitingSince == 0L) {
            reported = false;
            LOGGER.info("tessellate: server thread is ticking again");
        }
    }

    // Console thread: a command line was queued for the server thread.
    public static void consoleQueued() {
        if (consoleWaitingSince == 0L) {
            consoleWaitingSince = System.nanoTime();
        }
    }

    // Server thread: the queued console commands have all run.
    public static void consoleDrained() {
        consoleWaitingSince = 0L;
    }

    public static synchronized void start(Path gameDir) {
        if (stallNanos <= 0 || watcher != null) {
            return;
        }
        stopped = false;
        dumpDir = gameDir.resolve("logs");
        reported = false;
        Thread t = new Thread(StallWatchdog::run, "tessellate-stall-watchdog");
        t.setDaemon(true);
        watcher = t;
        t.start();
        LOGGER.info("tessellate: stall watchdog on; a thread dump goes to {} if the server thread "
            + "stops ticking or a console command waits for {} s", dumpDir,
            stallNanos / 1_000_000_000L);
    }

    public static synchronized void stop() {
        stopped = true;
        Thread t = watcher;
        watcher = null;
        if (t != null) {
            t.interrupt();
        }
        serverThread = null;
        lastBeat = 0L;
        consoleWaitingSince = 0L;
    }

    // For tests.
    static synchronized void configureForTest(long stallMillis, long pollEveryMillis) {
        stallNanos = stallMillis * 1_000_000L;
        pollMillis = pollEveryMillis;
        stopped = false;
    }

    static boolean running() {
        return watcher != null;
    }

    private static void run() {
        while (watcher == Thread.currentThread()) {
            try {
                Thread.sleep(pollMillis);
            } catch (InterruptedException e) {
                return;
            }
            requestedDump();
            SLOW_TICKS.poll(serverThread, lastBeat, System.nanoTime());
            if (reported) {
                continue;
            }
            long now = System.nanoTime();
            long beat = lastBeat;
            long waiting = consoleWaitingSince;
            if (beat != 0L && now - beat >= stallNanos) {
                reported = true;
                report("the server thread has not started a tick for "
                    + (now - beat) / 1_000_000_000L + " s");
            } else if (waiting != 0L && now - waiting >= stallNanos) {
                reported = true;
                report("a console command has waited " + (now - waiting) / 1_000_000_000L
                    + " s for the server thread while it kept ticking");
            }
        }
    }

    // A test harness asks for a dump by creating this file in the server folder, which works
    // even when the console is stuck and no external tool can attach to the JVM.
    private static void requestedDump() {
        Path parent = dumpDir.getParent();
        if (parent == null) {
            return;
        }
        Path request = parent.resolve("tessellate-dump-request");
        if (!Files.exists(request)) {
            return;
        }
        try {
            Files.deleteIfExists(request);
        } catch (IOException | RuntimeException ignored) {
            // Report anyway; the next poll will try to delete it again.
        }
        report("a dump was requested with the tessellate-dump-request file");
    }

    private static String state() {
        long now = System.nanoTime();
        long beat = lastBeat;
        long waiting = consoleWaitingSince;
        return "server thread last started a tick "
            + (beat == 0L ? "never" : (now - beat) / 1_000_000L + " ms ago")
            + "; oldest queued console command "
            + (waiting == 0L ? "none" : "waiting " + (now - waiting) / 1_000_000L + " ms");
    }

    static void report(String reason) {
        reason = reason + " (" + state() + ")";
        String dump = dump(reason);
        Path file = null;
        try {
            Files.createDirectories(dumpDir);
            file = dumpDir.resolve("tessellate-stall-" + LocalDateTime.now().format(
                DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt");
            Files.writeString(file, dump, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            file = null;
        }
        LOGGER.warn("tessellate: {}; thread dump written to {}\n{}", reason,
            file == null ? "(could not write file)" : file, dump);
    }

    public static String dump(String reason) {
        StringBuilder out = new StringBuilder(32_768);
        out.append("Tessellate stall report: ").append(reason).append("\n\n");
        Thread server = serverThread;
        ThreadInfo[] infos;
        try {
            infos = ManagementFactory.getThreadMXBean().dumpAllThreads(true, true);
        } catch (RuntimeException | Error e) {
            infos = null;
        }
        if (infos == null) {
            Thread.getAllStackTraces().forEach((thread, frames) -> {
                out.append('"').append(thread.getName()).append("\" ").append(thread.getState())
                    .append('\n');
                for (StackTraceElement frame : frames) {
                    out.append("\tat ").append(frame).append('\n');
                }
                out.append('\n');
            });
            return out.toString();
        }
        // Server thread first, then the region workers, then everything else.
        java.util.Arrays.sort(infos, java.util.Comparator.comparingInt(info -> rank(info, server)));
        for (ThreadInfo info : infos) {
            appendThread(out, info);
        }
        long[] deadlocked = ManagementFactory.getThreadMXBean().findDeadlockedThreads();
        if (deadlocked != null) {
            out.append("JVM-detected deadlock between thread ids: ")
                .append(java.util.Arrays.toString(deadlocked)).append('\n');
        }
        return out.toString();
    }

    private static int rank(ThreadInfo info, Thread server) {
        if (server != null && info.getThreadId() == server.threadId()) {
            return 0;
        }
        return info.getThreadName().startsWith("tessellate-") ? 1 : 2;
    }

    private static void appendThread(StringBuilder out, ThreadInfo info) {
        out.append('"').append(info.getThreadName()).append("\" id=").append(info.getThreadId())
            .append(' ').append(info.getThreadState());
        if (info.getLockName() != null) {
            out.append(" on ").append(info.getLockName());
        }
        if (info.getLockOwnerName() != null) {
            out.append(" owned by \"").append(info.getLockOwnerName()).append("\" id=")
                .append(info.getLockOwnerId());
        }
        out.append('\n');
        StackTraceElement[] frames = info.getStackTrace();
        MonitorInfo[] monitors = info.getLockedMonitors();
        for (int i = 0; i < frames.length; i++) {
            out.append("\tat ").append(frames[i]).append('\n');
            for (MonitorInfo monitor : monitors) {
                if (monitor.getLockedStackDepth() == i) {
                    out.append("\t- locked ").append(monitor).append('\n');
                }
            }
        }
        LockInfo[] synchronizers = info.getLockedSynchronizers();
        if (synchronizers.length > 0) {
            out.append("\tLocked synchronizers:\n");
            for (LockInfo lock : synchronizers) {
                out.append("\t- ").append(lock).append('\n');
            }
        }
        out.append('\n');
    }
}
