# Java Performance Troubleshooting & Hands-On Lab Tutorial

## Table of Contents
1. [Overview of Top Java Performance Issues](#1-overview-of-top-java-performance-issues)
2. [Standalone Lab 1: Concurrency & Thread Contention](#2-standalone-lab-1-concurrency--thread-contention)
   - [Broken Implementation (`ThreadContentionDemo.java`)](#broken-implementation-threadcontentiondemojava)
   - [Fixed Implementation (`ThreadContentionFixed.java`)](#fixed-implementation-threadcontentionfixedjava)
3. [Standalone Lab 2: Memory Leaks & `OutOfMemoryError`](#3-standalone-lab-2-memory-leaks--outofmemoryerror)
   - [Broken Implementation (`MemoryLeakDemo.java`)](#broken-implementation-memoryleakdemojava)
   - [Fixed Implementation (`MemoryLeakFixed.java`)](#fixed-implementation-memoryleakfixedjava)
4. [Spring Boot REST Load-Testing Lab](#4-spring-boot-rest-load-testing-lab)
   - [REST Controller (`PerfLabController.java`)](#rest-controller-perflabcontrollerjava)
   - [Running and Benchmarking with `wrk` and `curl`](#running-and-benchmarking-with-wrk-and-curl)
5. [Quick Diagnostic Cheat Sheet](#5-quick-diagnostic-cheat-sheet)

---

## 1. Overview of Top Java Performance Issues

Most JVM performance degradations fall into six core categories. Profiling real workloads (such as capturing a Java Flight Recorder recording) is far more effective than guessing at JVM flags.

* **Memory Leaks & `OutOfMemoryError`**: Unbounded caches, static collections, or unclosed resources keep objects reachable until heap pressure spikes or the OS kills the process. Capture heap dumps, use `try-with-resources`, and cap collection lifecycles.
* **Garbage Collection Pauses & Thrashing**: Frequent minor/full GCs or humongous allocations freeze application threads and drive CPU usage toward 100%. Inspect GC logs before tuning heap or generation sizing.
* **Concurrency & Thread Contention**: Deadlocks, oversized thread pools, and coarse `synchronized` blocks serialize parallel work and stall throughput. Prefer executor pools, narrow critical sections, and lock-free primitives.
* **Hot-Path Code & Allocation Churn**: String concatenation (`+=`) in loops, autoboxing (`Long`/`Integer`), recreating regex patterns or formatters inside loops, and `List.contains()` lookups where a `Set` fits create heavy allocation pressure at scale.
* **Database & I/O Bottlenecks**: N+1 query patterns, unbuffered streams, and poorly sized connection pools often appear as application slowdowns. Enable SQL logging, batch queries, and cache hot reads.
* **Startup & Warmup Lag**: Classloading, JIT compilation (C1/C2 tiered compilation), and initial heap expansion make cold requests slower than steady-state traffic.

---

## 2. Standalone Lab 1: Concurrency & Thread Contention

### Broken Implementation (`ThreadContentionDemo.java`)

This application spawns 20 worker threads that compete for a single shared `synchronized` lock while holding it across a simulated 10 ms slow operation. Because the lock wraps the slow operation, parallel execution collapses into sequential execution.

```java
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
```

#### How to Compile, Run & Observe
```bash
javac ThreadContentionDemo.java
java ThreadContentionDemo
```
* **Diagnostic Check**: Run `jstack <pid>` in another terminal while it executes. You will see 19 worker threads stuck in the `BLOCKED` state (`waiting to lock <0x...>`) while only 1 thread runs inside `doContendedWork`.
* **Expected Runtime**: ~10,000 ms (20 threads × 50 iterations × 10 ms serialized).

---

### Fixed Implementation (`ThreadContentionFixed.java`)

To resolve lock contention:
1. Move slow I/O or computation outside any lock so all threads run concurrently.
2. Replace the `synchronized` counter with `LongAdder`, which stripes updates across multiple internal cells to eliminate cache-line contention under high concurrency.

```java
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
```

#### How to Compile & Run
```bash
javac ThreadContentionFixed.java
java ThreadContentionFixed
```
* **Expected Runtime**: ~500 ms (nearly 20x faster than the contended version).

---

## 3. Standalone Lab 2: Memory Leaks & `OutOfMemoryError`

### Broken Implementation (`MemoryLeakDemo.java`)

This application simulates an unbounded `static` cache where 1 MB byte arrays are continuously added and never evicted, preventing the Garbage Collector from reclaiming memory until the JVM throws `OutOfMemoryError`.

```java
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
            System.err.println("
CRASHED with OutOfMemoryError at iteration: " + iteration);
            throw oom;
        }
    }
}
```

#### How to Compile, Run & Capture a Heap Dump
Cap the heap at 64 MB so the failure reproduces quickly and writes an `.hprof` heap dump upon crashing:
```bash
javac MemoryLeakDemo.java
java -Xmx64m -XX:+HeapDumpOnOutOfMemoryError MemoryLeakDemo
```
* **Result**: Around iteration 50–60, Full GC pauses spike and the process crashes with `java.lang.OutOfMemoryError: Java heap space`, generating a `java_pid<pid>.hprof` file in your current directory.

---

### Fixed Implementation (`MemoryLeakFixed.java`)

To prevent unbounded heap growth without external dependencies, replace the unbounded list with a **size-bounded LRU (Least Recently Used) cache** built on `LinkedHashMap` wrapped in `Collections.synchronizedMap`. *(Note: For high-concurrency production workloads, libraries like **Caffeine** are recommended for non-blocking reads and time-based expiration).*

```java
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
```

#### How to Compile & Run
```bash
javac MemoryLeakFixed.java
java -Xmx64m MemoryLeakFixed
```
* **Result**: Heap usage plateaus around ~25–35 MB as minor GCs reclaim evicted byte arrays, completing all 200 iterations without errors.

---

## 4. Spring Boot REST Load-Testing Lab

### REST Controller (`PerfLabController.java`)

Add this controller to any Spring Boot 3 (`spring-boot-starter-web`, Java 17+) application to benchmark both anti-patterns and their fixes over HTTP.

```java
package com.example.perflab;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

@RestController
@RequestMapping("/api/perf")
public class PerfLabController {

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
```

### Running and Benchmarking with `wrk` and `curl`

Start the Spring Boot JAR with a 128 MB heap cap and heap dump capture enabled:
```bash
java -Xmx128m -XX:+HeapDumpOnOutOfMemoryError -jar target/perflab-0.0.1-SNAPSHOT.jar
```

#### Test 1: Thread Contention (`wrk`)
Run 10 seconds of load using 4 threads and 50 concurrent connections:
```bash
# Broken: Maxes out at ~50 req/sec due to 20ms serialized lock; p99 latency ~1,000ms
wrk -t4 -c50 -d10s http://localhost:8080/api/perf/contention/broken

# Fixed: Scales to ~2,000+ req/sec; p99 latency stays near ~25ms
wrk -t4 -c50 -d10s http://localhost:8080/api/perf/contention/fixed
```

#### Test 2: Memory Leak (`curl` loop)
Send 300 sequential requests to observe heap exhaustion vs. steady-state garbage collection:
```bash
# Fixed: Completes all 300 requests cleanly
for i in {1..300}; do curl -s http://localhost:8080/api/perf/memory/fixed > /dev/null; done && echo "Done!"

# Broken: Crashes around request ~200 with OutOfMemoryError and writes java_pid<pid>.hprof
for i in {1..300}; do curl -s http://localhost:8080/api/perf/memory/broken || break; done
```

---

## 5. Quick Diagnostic Cheat Sheet

| Symptom | Primary Diagnostic Tool / Flag | What to Look For |
| :--- | :--- | :--- |
| **High Latency / Low CPU** | `jstack <pid>` or JFR Lock Instances | Threads stuck in `BLOCKED` state waiting on the same monitor address |
| **Rising Heap / OOM Crash** | `-XX:+HeapDumpOnOutOfMemoryError` + Eclipse MAT | Largest Dominator Tree objects or GC roots holding unbounded collections |
| **High CPU / Stop-the-World Spikes** | `-Xlog:gc*:file=gc.log` | Frequent Full GCs or high allocation rates (`MB/sec`) |
| **Hot-Path CPU Bottlenecks** | `jcmd <pid> JFR.start` + JDK Mission Control | Top method samples and excessive object allocations in tight loops |
