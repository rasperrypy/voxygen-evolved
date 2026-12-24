package com.ethan.voxyworldgenv2.stats;

import java.util.concurrent.atomic.AtomicLong;

/** Lightweight timing for the Tellus -> Rust -> Voxy build stage. */
public final class NativeStats {
    private static final AtomicLong chunksBuilt = new AtomicLong(0);
    private static final AtomicLong totalNanos = new AtomicLong(0);

    private NativeStats() {}

    public static void record(long nanos) {
        if (nanos < 0) return;
        chunksBuilt.incrementAndGet();
        totalNanos.addAndGet(nanos);
    }

    public static long getChunksBuilt() {
        return chunksBuilt.get();
    }

    public static double getAverageMillis() {
        long count = chunksBuilt.get();
        return count == 0 ? 0.0 : (totalNanos.get() / (double) count) / 1_000_000.0;
    }

    public static void reset() {
        chunksBuilt.set(0);
        totalNanos.set(0);
    }
}
