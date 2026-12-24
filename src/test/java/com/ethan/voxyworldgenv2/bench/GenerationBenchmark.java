package com.ethan.voxyworldgenv2.bench;

import com.ethan.voxyworldgenv2.nativebridge.RustChunkBridge;

import java.util.Arrays;

/**
 * A/B benchmark of the chunk build stage:
 *   legacy: Java pass2 + boxed BlockPos-style props map + Java feature loops + Java Mipper
 *   rust:   the native builder called through JNI into reusable Voxy section arrays
 *
 * The Tellus API sampling is not included here (see FullPathBenchmark); this
 * measures everything after sampling, which is the stage moved to Rust.
 */
public final class GenerationBenchmark {
    private static final int SECTION_LONGS = 4681;

    public static void main(String[] args) {
        if (!RustChunkBridge.isAvailable()) {
            System.err.println("Native core unavailable: " + RustChunkBridge.getStatus());
            System.exit(1);
        }

        System.out.println("== Voxygen Evolved chunk builder benchmark ==");
        System.out.println("native: " + RustChunkBridge.getStatus());
        System.out.println("jvm: " + System.getProperty("java.version")
                + " / cores=" + Runtime.getRuntime().availableProcessors());

        final int fixtureCount = 48;
        ChunkFixture[] fixtures = new ChunkFixture[fixtureCount];
        for (int i = 0; i < fixtureCount; i++) {
            fixtures[i] = ChunkFixture.create(i % 12, i / 12);
        }

        final int rounds = 5;
        final int chunksPerRound = 600;
        final int warmup = 400;

        long sink = 0;
        for (int i = 0; i < warmup; i++) {
            sink += runLegacy(fixtures[i % fixtureCount]);
        }
        NativeScratch scratch = new NativeScratch(fixtures[0].sectionCount);
        for (int i = 0; i < warmup; i++) {
            sink += runNative(fixtures[i % fixtureCount], scratch);
        }

        System.out.println("workload: " + fixtureCount + " chunk fixtures, "
                + chunksPerRound + " chunks/round, " + rounds + " rounds");

        double[] legacyMs = new double[rounds];
        double[] rustMs = new double[rounds];
        for (int round = 0; round < rounds; round++) {
            long rt = 0;
            for (int i = 0; i < chunksPerRound; i++) {
                rt += runNative(fixtures[(i + round * 7) % fixtureCount], scratch);
            }
            sink += rt;

            long lt = 0;
            for (int i = 0; i < chunksPerRound; i++) {
                lt += runLegacy(fixtures[(i + round * 7) % fixtureCount]);
            }
            sink += lt;

            long start = System.nanoTime();
            for (int i = 0; i < chunksPerRound; i++) {
                sink += runLegacy(fixtures[(i + round * 7) % fixtureCount]);
            }
            legacyMs[round] = (System.nanoTime() - start) / 1_000_000.0;

            start = System.nanoTime();
            for (int i = 0; i < chunksPerRound; i++) {
                sink += runNative(fixtures[(i + round * 7) % fixtureCount], scratch);
            }
            rustMs[round] = (System.nanoTime() - start) / 1_000_000.0;
        }

        double legacyPerChunk = median(legacyMs) / chunksPerRound;
        double rustPerChunk = median(rustMs) / chunksPerRound;
        double speedup = legacyPerChunk / rustPerChunk;

        System.out.printf("legacy Java builder: %8.3f ms/chunk  (%.0f chunks/s)%n",
                legacyPerChunk, 1000.0 / legacyPerChunk);
        System.out.printf("Rust native builder: %8.3f ms/chunk  (%.0f chunks/s)%n",
                rustPerChunk, 1000.0 / rustPerChunk);
        System.out.printf("speedup (build stage, single thread): %.2fx%n", speedup);
        runNative(fixtures[0], scratch);
        System.out.printf("sections filled/chunk: legacy=%d rust=%d%n",
                LegacyJavaBuilder.build(fixtures[0]).filledCount, scratch.lastRustSections);
        System.out.printf("checksum=%d (keeps outputs observable)%n", sink & 0xFFFF);
    }

    private static double median(double[] values) {
        double[] copy = values.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    static long runLegacy(ChunkFixture f) {
        LegacyJavaBuilder.Result r = LegacyJavaBuilder.build(f);
        long checksum = r.filledCount;
        for (int sy = 0; sy < f.sectionCount; sy++) {
            if (r.filled[sy]) checksum += r.sections[sy][0] + r.sections[sy][4096] + r.nonAir[sy];
        }
        return checksum;
    }

    static long runNative(ChunkFixture f, NativeScratch s) {
        int filled = RustChunkBridge.buildChunk(
                f.minX, f.minZ, f.minSectionY, f.sectionCount, f.posLong,
                f.heights, f.cover, f.slopes, f.hasWater, f.waterHeads,
                f.colBiomeSlot, f.biomeVoxyIds, f.biomeFlags,
                f.blockIds, f.blockOpacities,
                f.treeCount, f.treeX, f.treeY, f.treeZ, f.treeBiomeSlot, f.treeSeeds,
                s.sections, s.nonAir, s.filled);
        if (filled < 0) throw new IllegalStateException("native build failed");
        s.lastRustSections = filled;
        long checksum = filled;
        for (int sy = 0; sy < f.sectionCount; sy++) {
            if (s.filled[sy] != 0) checksum += s.sections[sy][0] + s.sections[sy][4096] + s.nonAir[sy];
        }
        return checksum;
    }

    static final class NativeScratch {
        final long[][] sections;
        final int[] nonAir;
        final byte[] filled;
        int lastRustSections;

        NativeScratch(int sectionCount) {
            sections = new long[sectionCount][SECTION_LONGS];
            nonAir = new int[sectionCount];
            filled = new byte[sectionCount];
        }
    }
}
