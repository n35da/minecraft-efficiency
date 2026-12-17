package org.texboobcat.tessellate.diag;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StallWatchdogTest {

    @AfterEach
    void stop() {
        StallWatchdog.stop();
    }

    private static List<Path> dumps(Path dir) throws Exception {
        Path logs = dir.resolve("logs");
        if (!Files.isDirectory(logs)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(logs)) {
            return files.filter(p -> p.getFileName().toString().startsWith("tessellate-stall-"))
                .toList();
        }
    }

    private static List<Path> waitForDump(Path dir, long millis) throws Exception {
        long end = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < end) {
            List<Path> found = dumps(dir);
            if (!found.isEmpty()) {
                return found;
            }
            Thread.sleep(50);
        }
        return dumps(dir);
    }

    @Test
    void writesDumpWhenTheServerThreadStopsTicking(@TempDir Path dir) throws Exception {
        StallWatchdog.configureForTest(300, 50);
        StallWatchdog.start(dir);
        CountDownLatch release = new CountDownLatch(1);
        Thread server = new Thread(() -> {
            StallWatchdog.heartbeat();
            try {
                release.await();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "Server thread");
        server.start();
        try {
            List<Path> found = waitForDump(dir, 5_000);
            assertEquals(1, found.size(), "expected one stall dump");
            String text = Files.readString(found.get(0));
            assertTrue(text.contains("has not started a tick"), text);
            assertTrue(text.startsWith("Tessellate stall report") && text.contains("\"Server thread\""),
                "the server thread should be in the dump");
        } finally {
            release.countDown();
            server.join();
        }
    }

    @Test
    void writesDumpWhenAConsoleCommandWaitsWhileTicking(@TempDir Path dir) throws Exception {
        StallWatchdog.configureForTest(300, 50);
        StallWatchdog.start(dir);
        StallWatchdog.consoleQueued();
        long end = System.currentTimeMillis() + 5_000;
        List<Path> found = List.of();
        while (found.isEmpty() && System.currentTimeMillis() < end) {
            StallWatchdog.heartbeat();
            Thread.sleep(20);
            found = dumps(dir);
        }
        assertEquals(1, found.size(), "expected one dump for the waiting command");
        assertTrue(Files.readString(found.get(0)).contains("console command has waited"));
    }

    @Test
    void staysQuietWhileTickingAndCommandsRun(@TempDir Path dir) throws Exception {
        StallWatchdog.configureForTest(300, 50);
        StallWatchdog.start(dir);
        long end = System.currentTimeMillis() + 1_000;
        while (System.currentTimeMillis() < end) {
            StallWatchdog.heartbeat();
            StallWatchdog.consoleQueued();
            StallWatchdog.consoleDrained();
            Thread.sleep(20);
        }
        assertTrue(dumps(dir).isEmpty(), "no dump expected while the server ticks");
    }

    @Test
    void firstHeartbeatStartsTheWatchdog() {
        StallWatchdog.configureForTest(30_000, 2_000);
        assertTrue(!StallWatchdog.running());
        StallWatchdog.heartbeat();
        assertTrue(StallWatchdog.running(), "heartbeat should start the watchdog");
    }
}
