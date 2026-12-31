import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

// How much more work this machine does with 2, 3 and 4 threads that share nothing. No server can
// split its work better than this. Run with: java MachineScaling.java
public final class MachineScaling {

    private static volatile long sink;

    interface Work {
        long chunk(int[] data, long state);
    }

    public static void main(String[] args) throws Exception {
        System.out.println(Runtime.getRuntime().availableProcessors() + " processors");
        measure("arithmetic", 1 << 10, (data, state) -> {
            for (int i = 0; i < 100_000; i++) {
                state = state * 6364136223846793005L + 1442695040888963407L;
                state ^= state >>> 29;
            }
            return state;
        });
        // 48 MB for each thread, read in a random order: like walking many small objects.
        measure("memory", 12 << 20, (data, state) -> {
            int at = (int) state;
            for (int i = 0; i < 20_000; i++) {
                at = data[at];
            }
            return at;
        });
    }

    private static void measure(String name, int size, Work work) throws Exception {
        double one = 0;
        for (int threads : new int[] {1, 1, 2, 3, 4}) {
            double rate = rate(threads, size, work);
            if (threads == 1) {
                one = rate;
            }
            System.out.printf("%s: %d thread(s), %.2f times the work of one%n", name, threads,
                rate / one);
        }
    }

    private static double rate(int threads, int size, Work work) throws Exception {
        LongAdder done = new LongAdder();
        AtomicBoolean stop = new AtomicBoolean();
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        Thread[] all = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            int seed = t;
            all[t] = new Thread(() -> {
                int[] data = cycle(size, seed);
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                long state = 0;
                long count = 0;
                while (!stop.get()) {
                    state = work.chunk(data, state);
                    count++;
                }
                done.add(count);
                sink += state;
            });
            all[t].start();
        }
        ready.await();
        long start = System.nanoTime();
        go.countDown();
        Thread.sleep(2500);
        stop.set(true);
        for (Thread thread : all) {
            thread.join();
        }
        return done.sum() * 1e9 / (System.nanoTime() - start);
    }

    /** One cycle through every index, in a random order. */
    private static int[] cycle(int size, int seed) {
        java.util.Random random = new java.util.Random(seed);
        int[] next = new int[size];
        for (int i = 0; i < size; i++) {
            next[i] = i;
        }
        for (int i = size - 1; i > 0; i--) {
            int j = random.nextInt(i);
            int swap = next[i];
            next[i] = next[j];
            next[j] = swap;
        }
        return next;
    }
}
