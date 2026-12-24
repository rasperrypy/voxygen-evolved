package com.ethan.voxyworldgenv2.integration;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;

/**
 * Optional compatibility with C2ME (Concurrent Chunk Management Engine).
 *
 * C2ME stays an external mod; nothing from it is shaded or copied here. When it
 * is installed, C2ME's replacement chunk system parallelizes the vanilla chunk
 * generation pipeline that Voxygen requests through normal FULL chunk tickets.
 * Voxygen only reads C2ME's configured executor parallelism so its in-flight
 * chunk limit can keep that executor busy without changing vanilla worldgen.
 */
public final class C2meIntegration {
    public static final String MOD_ID = "c2me";
    private static final String BASE_MOD_ID = "c2me-base";

    // Benchmark-tuned ratio: C2ME pipelines several stages per chunk, so it needs
    // a deep queue per worldgen thread. Bounded to keep memory use reasonable.
    private static final int TASKS_PER_C2ME_THREAD = 12;
    private static final int MAX_AUTO_ACTIVE_TASKS = 128;

    private static volatile Boolean present;
    private static volatile String version;
    private static volatile boolean parallelismResolved;
    private static volatile int executorParallelism;

    private C2meIntegration() {}

    public static boolean isPresent() {
        Boolean cached = present;
        if (cached == null) {
            cached = detect();
            present = cached;
        }
        return cached;
    }

    private static boolean detect() {
        try {
            FabricLoader loader = FabricLoader.getInstance();
            return loader.isModLoaded(MOD_ID) || loader.isModLoaded(BASE_MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String getVersion() {
        if (!isPresent()) return "";
        String cached = version;
        if (cached == null) {
            try {
                cached = FabricLoader.getInstance().getModContainer(MOD_ID)
                        .map(container -> container.getMetadata().getVersion().getFriendlyString())
                        .orElse("unknown");
            } catch (Throwable ignored) {
                cached = "unknown";
            }
            version = cached;
        }
        return cached;
    }

    /** C2ME's configured global executor thread count, or 0 when unavailable. */
    public static int getExecutorParallelism() {
        if (!parallelismResolved) resolveExecutorParallelism();
        return executorParallelism;
    }

    private static synchronized void resolveExecutorParallelism() {
        if (parallelismResolved) return;
        int resolved = 0;
        if (isPresent()) {
            try {
                Class<?> entryPoint = Class.forName("com.ishland.c2me.base.ModuleEntryPoint");
                Field field = entryPoint.getField("globalExecutorParallelism");
                long configured = field.getLong(null);
                if (configured > 0) {
                    resolved = (int) Math.min(configured, 1024L);
                }
            } catch (Throwable t) {
                VoxyWorldGenV2.LOGGER.debug("could not read C2ME executor parallelism", t);
            }
        }
        executorParallelism = resolved;
        parallelismResolved = true;
    }

    /**
     * Computes the effective in-flight chunk limit. C2ME pipelines the stages of
     * each chunk on its own executor, so it needs several chunk requests queued
     * per worker thread. Without C2ME, auto-tuning disabled, or unknown
     * parallelism, the configured value is left untouched.
     */
    public static int computeEffectiveMaxActiveTasks(int configured, boolean autoTune,
                                                     boolean c2mePresent, int parallelism) {
        int base = Math.max(1, configured);
        if (!autoTune || !c2mePresent || parallelism <= 0) return base;
        int c2meTarget = Math.min(MAX_AUTO_ACTIVE_TASKS, parallelism * TASKS_PER_C2ME_THREAD);
        return Math.max(base, c2meTarget);
    }

    public static int effectiveMaxActiveTasks(int configured, boolean autoTune) {
        return computeEffectiveMaxActiveTasks(configured, autoTune, isPresent(), getExecutorParallelism());
    }

    public static void logStartupStatus(int effectiveMaxActiveTasks) {
        if (!isPresent()) {
            VoxyWorldGenV2.LOGGER.info("C2ME not detected; vanilla chunk generation uses Minecraft's scheduler");
            return;
        }
        int parallelism = getExecutorParallelism();
        VoxyWorldGenV2.LOGGER.info(
                "C2ME detected ({}); vanilla chunks are generated on C2ME's parallel chunk system "
                        + "(executor parallelism: {}, active task limit: {})",
                getVersion(), parallelism > 0 ? parallelism : "unknown", effectiveMaxActiveTasks);
    }
}
