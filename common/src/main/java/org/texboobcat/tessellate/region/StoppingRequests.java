package org.texboobcat.tessellate.region;

import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

// What other threads ask of the server thread while the server stops: chunks, that is. The server
// thread answers them whenever one of its event loops looks for work, before anything else. In
// vanilla they wait in the chunk system's own queue, among the steps that make new terrain, which
// a stopping server leaves alone; if it waits for the asker, both wait for ever.
public final class StoppingRequests {

    private record Request<T>(Thread server, Supplier<T> work, CompletableFuture<T> answer) {
        private void run() {
            try {
                this.answer.complete(this.work.get());
            } catch (Throwable failure) {
                this.answer.completeExceptionally(failure);
            }
        }
    }

    private static final Queue<Request<?>> WAITING = new ConcurrentLinkedQueue<>();

    private StoppingRequests() {
    }

    // Any thread but the server's: waits until the server thread has done the work.
    public static <T> T ask(Thread server, Supplier<T> work) {
        Request<T> request = new Request<>(server, work, new CompletableFuture<>());
        WAITING.add(request);
        return request.answer.join();
    }

    // Answers one request that is meant for this thread. False if there is none.
    public static boolean answerOne() {
        Request<?> request = WAITING.peek();
        if (request == null || request.server != Thread.currentThread()) {
            return false;
        }
        // Only the server thread takes requests out, so this is the one seen above.
        WAITING.poll();
        request.run();
        return true;
    }

    // A new server is starting in the same game; nobody will answer what is left.
    public static void clear() {
        WAITING.clear();
    }
}
