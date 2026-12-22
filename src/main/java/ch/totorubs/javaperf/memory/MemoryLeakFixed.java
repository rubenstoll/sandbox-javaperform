package ch.totorubs.javaperf.memory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class MemoryLeakFixed {

    private static final int MAX_CACHE_ENTRIES = 20;

    // GOOD: Bounded LRU cache automatically evicts the oldest entry when max capacity is reached
    private static final Map<Integer, byte[]> BOUNDED_CACHE = Collections.synchronizedMap(
        new LinkedHashMap<Integer, byte[]>(MAX_CACHE_ENTRIES, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, byte[]> eldest) {
                return size() > MAX_CACHE_ENTRIES;
            }
        }
    );

    public static void main(String[] args) throws InterruptedException {
        System.out.println("Starting bounded cache simulation (max " + MAX_CACHE_ENTRIES + " MB retained)...");

        for (int iteration = 1; iteration <= 200; iteration++) {
            // Allocate 1 MB per iteration; older entries beyond 20 are eligible for GC
            byte[] payload = new byte[1024 * 1024];
            BOUNDED_CACHE.put(iteration, payload);

            if (iteration % 20 == 0) {
                long usedMB = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
                System.out.println("Processed " + iteration + " MB total | Cache Size: " + BOUNDED_CACHE.size() + " | Heap Used: " + usedMB + " MB");
            }

            Thread.sleep(25);
        }

        System.out.println("Completed 200 iterations smoothly on a 64 MB heap with zero OOM!");
    }
}
