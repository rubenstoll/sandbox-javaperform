package ch.totorubs.javaperf.memory;

import java.util.ArrayList;
import java.util.List;

public class MemoryLeakDemo {

    // BAD: Static collection lives for the entire lifecycle of the JVM
    private static final List<byte[]> UNBOUNDED_CACHE = new ArrayList<>();

    public static void main(String[] args) throws InterruptedException {
        System.out.println("Starting memory leak simulation...");
        int iteration = 0;

        try {
            while (true) {
                // Allocate 1 MB per iteration and keep a strong reference in the static list
                byte[] payload = new byte[1024 * 1024];
                UNBOUNDED_CACHE.add(payload);

                iteration++;
                if (iteration % 10 == 0) {
                    long usedMB = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
                    System.out.println("Allocated " + iteration + " MB | Heap Used: " + usedMB + " MB");
                }

                // Slight pause so you can watch GC struggle before the crash
                Thread.sleep(50);
            }
        } catch (OutOfMemoryError oom) {
            System.err.println("\nCRASHED with OutOfMemoryError at iteration: " + iteration);
            throw oom;
        }
    }
}
