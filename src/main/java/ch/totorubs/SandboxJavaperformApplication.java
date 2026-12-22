package ch.totorubs;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

@SpringBootApplication
public class SandboxJavaperformApplication {

    // --- Contention State ---
    private final Object globalLock = new Object();
    private long contendedCounter = 0;
    private final LongAdder lockFreeCounter = new LongAdder();

    // --- Memory Leak State ---
    private static final List<byte[]> UNBOUNDED_LEAK_LIST = Collections.synchronizedList(new ArrayList<>());
    private static final int MAX_ENTRIES = 20;
    private static final AtomicInteger CACHE_KEY_SEQ = new AtomicInteger(0);
    private static final Map<Integer, byte[]> BOUNDED_LRU_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<Integer, byte[]>(MAX_ENTRIES, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, byte[]> eldest) {
                    return size() > MAX_ENTRIES;
                }
            }
    );

    static void main(String[] args) {
        SpringApplication.run(SandboxJavaperformApplication.class, args);
    }

    // 1A. BROKEN: Coarse-grained lock serializes all HTTP worker threads
    @GetMapping("/contention/broken")
    public String contentionBroken() throws InterruptedException {
        synchronized (globalLock) {
            Thread.sleep(20); // Simulates slow DB/API call inside lock
            contendedCounter++;
            return "Broken count: " + contendedCounter;
        }
    }

    // 1B. FIXED: Work happens outside lock; LongAdder handles concurrent increments
    @GetMapping("/contention/fixed")
    public String contentionFixed() throws InterruptedException {
        Thread.sleep(20); // Runs in parallel across Tomcat worker threads
        lockFreeCounter.increment();
        return "Fixed count: " + lockFreeCounter.sum();
    }

    // 2A. BROKEN: Every request retains 512 KB permanently in heap until OOM
    @GetMapping("/memory/broken")
    public String memoryBroken() {
        UNBOUNDED_LEAK_LIST.add(new byte[512 * 1024]);
        return "Leaked entries: " + UNBOUNDED_LEAK_LIST.size() + " (" + (UNBOUNDED_LEAK_LIST.size() * 0.5) + " MB)";
    }

    // 2B. FIXED: Bounded LRU evicts oldest 512 KB blocks once 20 entries (10 MB) are reached
    @GetMapping("/memory/fixed")
    public String memoryFixed() {
        int key = CACHE_KEY_SEQ.incrementAndGet();
        BOUNDED_LRU_CACHE.put(key, new byte[512 * 1024]);
        return "Bounded cache size: " + BOUNDED_LRU_CACHE.size() + " entries";
    }
}
