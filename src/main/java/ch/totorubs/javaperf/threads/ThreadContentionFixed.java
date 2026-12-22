package ch.totorubs.javaperf.threads;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.LongAdder;

public class ThreadContentionFixed {

    // GOOD: LongAdder distributes updates across multiple internal variables
    // to eliminate contention when many threads increment concurrently
    private static final LongAdder sharedCounter = new LongAdder();

    public static void main(String[] args) throws InterruptedException {
        int threadCount = 20;
        int iterationsPerThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        System.out.println("Starting " + threadCount + " threads with lock-free parallel execution...");
        long startTime = System.currentTimeMillis();

        for (int i = 0; i < threadCount; i++) {
            pool.submit(() -> {
                try {
                    for (int j = 0; j < iterationsPerThread; j++) {
                        doParallelWork();
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        long elapsed = System.currentTimeMillis() - startTime;
        pool.shutdown();

        System.out.println("Final counter: " + sharedCounter.sum());
        System.out.println("Total time: " + elapsed + " ms (Expected ~" + (iterationsPerThread * 10) + " ms—nearly 20x faster)");
    }

    private static void doParallelWork() {
        try {
            // GOOD: Slow I/O or computation executes outside any lock
            Thread.sleep(10);

            // Lock-free, low-contention increment
            sharedCounter.increment();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
