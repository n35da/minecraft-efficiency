package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(value = 20, unit = TimeUnit.SECONDS)
class StoppingRequestsTest {

    @AfterEach
    void clear() {
        StoppingRequests.clear();
    }

    private static void answerUntilDone(CompletableFuture<?> asker) {
        while (!asker.isDone()) {
            if (!StoppingRequests.answerOne()) {
                Thread.onSpinWait();
            }
        }
    }

    @Test
    void answersOneRequestAfterAnotherOnTheServerThread() {
        Thread server = Thread.currentThread();
        CompletableFuture<Integer> asker = CompletableFuture.supplyAsync(() -> {
            int sum = 0;
            for (int i = 1; i <= 1000; i++) {
                int n = i;
                sum += StoppingRequests.ask(server, () -> {
                    assertSame(server, Thread.currentThread());
                    return n;
                });
            }
            return sum;
        });
        answerUntilDone(asker);
        assertEquals(500500, asker.join());
        assertFalse(StoppingRequests.answerOne());
    }

    @Test
    void aFailureGoesBackToTheAsker() {
        Thread server = Thread.currentThread();
        CompletableFuture<Object> asker = CompletableFuture.supplyAsync(() ->
            StoppingRequests.ask(server, () -> {
                throw new IllegalStateException("no such chunk");
            }));
        answerUntilDone(asker.handle((value, failure) -> null));
        CompletionException failure = assertThrows(CompletionException.class, asker::join);
        assertEquals("no such chunk", failure.getCause().getMessage());
    }

    @Test
    void anotherThreadsLoopLeavesRequestsAlone() {
        Thread server = Thread.currentThread();
        CompletableFuture<String> asker = CompletableFuture.supplyAsync(() ->
            StoppingRequests.ask(server, () -> "chunk"));
        for (int i = 0; i < 100; i++) {
            assertFalse(CompletableFuture.supplyAsync(StoppingRequests::answerOne).join());
        }
        answerUntilDone(asker);
        assertEquals("chunk", asker.join());
    }
}
