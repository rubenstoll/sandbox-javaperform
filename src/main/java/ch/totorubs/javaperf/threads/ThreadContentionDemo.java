package ch.totorubs.javaperf.threads;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ThreadContentionDemo {

    // Single shared lock object that bottlenecks all threads
    private static final Object GLOBAL_LOCK = new Object();
    private static long sharedCounter = 0;

    public static void main(String[] args) throws InterruptedException {
        int threadCount = 20;
        int iterationsPerThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(threadCount);

        System.out.println("Starting " + threadCount + " threads competing for a single lock...");
        long startTime = System.currentTimeMillis();

        for (int i = 0; i < threadCount; i++) {
            pool.submit(() -> {
                try {
                    for (int j = 0; j < iterationsPerThread; j++) {
                        doContendedWork();
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await();
        long elapsed = System.currentTimeMillis() - startTime;
        pool.shutdown();

        System.out.println("Final counter: " + sharedCounter);
        System.out.println("Total time: " + elapsed + " ms (Expected ~" + (threadCount * iterationsPerThread * 10) + " ms due to serialization)");
    }

    private static void doContendedWork() {
        // BAD: Holding a coarse lock across slow I/O or heavy computation
        synchronized (GLOBAL_LOCK) {
            try {
                // Simulates a 10ms database/network call inside the critical section
                Thread.sleep(10);
                sharedCounter++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
