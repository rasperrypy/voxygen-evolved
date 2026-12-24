package com.ethan.voxyworldgenv2.bench;

import com.ethan.voxyworldgenv2.integration.tellus.TellusSampler;
import com.ethan.voxyworldgenv2.nativebridge.RustChunkBridge;
import com.yucareux.tellus.worldgen.EarthChunkGenerator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Offline comparison of the old and new Tellus chunk pipelines using the
 * synthetic Tellus stubs in src/test/java/com/yucareux/tellus.
 *
 * Measured per chunk:
 *   legacy = old generic-reflection sampler + old ring/shoreline pass
 *            + LegacyJavaBuilder
 *   evolved = new exact-handle grid sampler + cached-ring shoreline pass
 *            + Rust builder via JNI
 *
 * Both paths stop before biome sampling, tree-candidate sampling and Voxy
 * insertion. The stub data access is deliberately cheap and identical for both
 * paths, so this isolates the reflection/sampling and chunk-building savings;
 * it is not a measurement of real Tellus tile I/O or an in-game test.
 */
public final class FullPathBenchmark {
    private static final int WARMUP = 300;
    private static final int MEASURED = 2500;
    private static final int PARALLEL_CHUNKS = 1800;

    public static void main(String[] args) throws Exception {
        if (!RustChunkBridge.isAvailable()) {
            System.err.println("Native core unavailable: " + RustChunkBridge.getStatus());
            System.exit(1);
        }
        if (!TellusSampler.isTellusPresent()) {
            System.err.println("Tellus test stubs were not detected by TellusSampler");
            System.exit(1);
        }

        System.out.println("== Voxygen Evolved full path benchmark (synthetic Tellus stubs) ==");
        System.out.println("native: " + RustChunkBridge.getStatus());
        System.out.println("cores: " + Runtime.getRuntime().availableProcessors());

        EarthChunkGenerator generator = new EarthChunkGenerator();
        int[][] positions = new int[MEASURED][2];
        for (int i = 0; i < positions.length; i++) {
            positions[i][0] = i % 128 - 64;
            positions[i][1] = (i * 37) % 128 - 64;
        }
        ChunkFixture[] fixtures = new ChunkFixture[48];
        for (int i = 0; i < fixtures.length; i++) fixtures[i] = ChunkFixture.create(i % 12, i / 12);

        TellusSampler.WorkBuffers buffers = new TellusSampler.WorkBuffers();
        GenerationBenchmark.NativeScratch scratch = new GenerationBenchmark.NativeScratch(fixtures[0].sectionCount);

        // Warm both paths and both JIT compilations.
        for (int i = 0; i < WARMUP; i++) {
            int[] p = positions[i % positions.length];
            LegacyTellusSampler.sampleFull(generator, p[0], p[1]);
            TellusSampler.sampleBatchAt(generator, p[0], p[1], buffers);
            LegacyJavaBuilder.build(fixtures[i % fixtures.length]);
            GenerationBenchmark.runNative(fixtures[i % fixtures.length], scratch);
        }

        double[] sampleOld = new double[5];
        double[] sampleNew = new double[5];
        double[] buildOld = new double[5];
        double[] buildNew = new double[5];
        for (int round = 0; round < 5; round++) {
            long t0 = System.nanoTime();
            for (int[] p : positions) LegacyTellusSampler.sampleFull(generator, p[0], p[1]);
            sampleOld[round] = (System.nanoTime() - t0) / 1e6 / positions.length;

            t0 = System.nanoTime();
            for (int[] p : positions) TellusSampler.sampleBatchAt(generator, p[0], p[1], buffers);
            sampleNew[round] = (System.nanoTime() - t0) / 1e6 / positions.length;

            t0 = System.nanoTime();
            long sink = 0;
            for (int i = 0; i < 600; i++) sink += GenerationBenchmark.runLegacy(fixtures[i % fixtures.length]);
            buildOld[round] = (System.nanoTime() - t0) / 1e6 / 600;
            if (sink == 42) System.out.print("");

            t0 = System.nanoTime();
            sink = 0;
            for (int i = 0; i < 600; i++) sink += GenerationBenchmark.runNative(fixtures[i % fixtures.length], scratch);
            buildNew[round] = (System.nanoTime() - t0) / 1e6 / 600;
            if (sink == 42) System.out.print("");
        }

        double so = median(sampleOld), sn = median(sampleNew);
        double bo = median(buildOld), bn = median(buildNew);
        System.out.printf("sampling single-thread: legacy=%.3f ms/chunk  evolved=%.3f ms/chunk  (%.2fx)%n",
                so, sn, so / sn);
        System.out.printf("builder  single-thread: legacy=%.3f ms/chunk  evolved=%.3f ms/chunk  (%.2fx)%n",
                bo, bn, bo / bn);
        double oldSingle = so + bo;
        double newSingle = sn + bn;
        System.out.printf("pipeline single-thread: legacy=%.3f ms/chunk  evolved=%.3f ms/chunk  (%.2fx)%n",
                oldSingle, newSingle, oldSingle / newSingle);

        int cores = Runtime.getRuntime().availableProcessors();
        int oldWorkers = Math.max(1, cores / 2);
        int newWorkers = Math.max(1, Math.min(Math.max(1, cores - 1), 32));
        double oldTp = parallelThroughput(generator, fixtures, oldWorkers, false);
        double newTp = parallelThroughput(generator, fixtures, newWorkers, true);
        System.out.printf("throughput (%d workers legacy vs %d workers evolved) on %d cores: legacy=%.0f chunks/s  evolved=%.0f chunks/s  (%.2fx)%n",
                oldWorkers, newWorkers, cores, oldTp, newTp, newTp / oldTp);
    }

    private static double parallelThroughput(EarthChunkGenerator generator, ChunkFixture[] fixtures,
                                             int workers, boolean evolved) throws Exception {
        // Warm the pool before the measured batch.
        runBatch(generator, fixtures, workers, evolved, workers * 8);
        double[] rates = new double[3];
        for (int r = 0; r < rates.length; r++) {
            long t0 = System.nanoTime();
            runBatch(generator, fixtures, workers, evolved, PARALLEL_CHUNKS);
            rates[r] = PARALLEL_CHUNKS / ((System.nanoTime() - t0) / 1e9);
        }
        return median(rates);
    }

    private static void runBatch(EarthChunkGenerator generator, ChunkFixture[] fixtures,
                                 int workers, boolean evolved, int chunks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        AtomicInteger next = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int w = 0; w < workers; w++) {
                futures.add(pool.submit(() -> {
                    TellusSampler.WorkBuffers buffers = new TellusSampler.WorkBuffers();
                    GenerationBenchmark.NativeScratch scratch =
                            new GenerationBenchmark.NativeScratch(fixtures[0].sectionCount);
                    int n;
                    while ((n = next.getAndIncrement()) < chunks) {
                        int cx = n % 128 - 64;
                        int cz = (n * 37) % 128 - 64;
                        if (evolved) {
                            TellusSampler.sampleBatchAt(generator, cx, cz, buffers);
                            GenerationBenchmark.runNative(fixtures[n % fixtures.length], scratch);
                        } else {
                            LegacyTellusSampler.sampleFull(generator, cx, cz);
                            GenerationBenchmark.runLegacy(fixtures[n % fixtures.length]);
                        }
                    }
                }));
            }
            for (Future<?> f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }
    }

    private static double median(double[] values) {
        double[] copy = values.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }
}
