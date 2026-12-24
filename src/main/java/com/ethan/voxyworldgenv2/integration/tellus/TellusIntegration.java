package com.ethan.voxyworldgenv2.integration.tellus;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import com.ethan.voxyworldgenv2.nativebridge.RustChunkBridge;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;

import java.util.IdentityHashMap;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tellus -> Voxy generation hub.
 *
 * Java performs the Tellus API queries (the data lives behind Tellus' tile
 * caches), biome sampling and flag classification, tree-candidate selection
 * and the shoreline water-column height pass (TellusSampler.applyWaterPass).
 * The Rust core handles surface rules, tree geometry, vegetation, props,
 * section packing and all four Voxy mip levels, writing directly into reused
 * Voxy section arrays. The resulting sections are inserted with the
 * unmodified Voxy jar's WorldUpdater.insertUpdate handle.
 */
public final class TellusIntegration {
    private static boolean initialized = false;
    private static ExecutorService workerPool;
    private static final AtomicInteger threadCounter = new AtomicInteger();
    private static final Set<BuildKey> buildingChunks = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<WorkerScratch> SCRATCH = ThreadLocal.withInitial(WorkerScratch::new);

    private static final int MAX_TREES = 256;
    private static final int BIOME_TABLE_SIZE = 512;
    private static final int MAX_SECTIONS = 512;

    // biome flag bits, kept in sync with native/voxygen_core/src/terrain.rs
    private static final int FLAG_OCEAN_OR_RIVER = 1 << 0;
    private static final int FLAG_DESERT = 1 << 1;
    private static final int FLAG_BEACH = 1 << 2;
    private static final int FLAG_BADLANDS = 1 << 3;
    private static final int FLAG_MANGROVE_SWAMP = 1 << 4;
    private static final int FLAG_SNOWY_PLAINS_TAIGA = 1 << 5;
    private static final int FLAG_SPRUCE = 1 << 6;
    private static final int FLAG_JUNGLE = 1 << 7;
    private static final int FLAG_BIRCH = 1 << 8;
    private static final int FLAG_DARK_FOREST = 1 << 9;

    private record BuildKey(ResourceKey<Level> dimension, long chunkPos) {}

    private TellusIntegration() {}

    public static synchronized void shutdown() {
        if (workerPool != null) {
            workerPool.shutdownNow();
            try {
                workerPool.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            workerPool = null;
        }
        buildingChunks.clear();
        initialized = false;
        VoxyWorldGenV2.LOGGER.info("tellus integration shutdown");
    }

    private static synchronized void initialize() {
        if (initialized) return;
        initialized = true;

        TellusSampler.initialize();
        VoxyIngester.initialize();

        int cores = Runtime.getRuntime().availableProcessors();
        // The legacy pool used only half of the available cores. Chunks are
        // now much cheaper to build, so use nearly all cores while leaving one
        // for the integrated server thread.
        int threadCount = Math.max(1, Math.min(Math.max(1, cores - 1), 32));
        AtomicInteger ids = new AtomicInteger();
        workerPool = new ThreadPoolExecutor(threadCount, threadCount, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(10000),
                r -> {
                    Thread t = new Thread(r, "voxygen-evolved-worker-" + ids.getAndIncrement());
                    t.setDaemon(true);
                    t.setPriority(Thread.NORM_PRIORITY - 1);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy());

        VoxyWorldGenV2.LOGGER.info("tellus integration hub initialized ({} workers, native: {})",
                threadCount, RustChunkBridge.isAvailable() ? "rust" : "unavailable");
        if (RustChunkBridge.isAvailable()) {
            VoxyWorldGenV2.LOGGER.info("tellus fast path: Rust core active ({})", RustChunkBridge.getStatus());
        } else {
            VoxyWorldGenV2.LOGGER.warn("tellus fast path unavailable ({}); Tellus worlds will use the vanilla Voxy path",
                    RustChunkBridge.getStatus());
        }
    }

    public static boolean isTellusWorld(ServerLevel level) {
        if (!initialized) initialize();
        if (!TellusSampler.isTellusPresent()) return false;
        Object generator = level.getChunkSource().getGenerator();
        return generator != null && generator.getClass().getName().contains("EarthChunkGenerator");
    }

    /** True only when the fast Tellus -> Rust -> Voxy path can run. */
    public static boolean isFastPathAvailable() {
        if (!initialized) initialize();
        return workerPool != null
                && TellusSampler.isTellusPresent()
                && VoxyIngester.isAvailable()
                && RustChunkBridge.isAvailable();
    }

    public static void enqueueGenerate(ServerLevel level, ChunkPos pos, Runnable onComplete) {
        if (workerPool == null || !isFastPathAvailable()) {
            if (onComplete != null) onComplete.run();
            return;
        }
        BuildKey key = new BuildKey(level.dimension(), pos.toLong());
        if (!buildingChunks.add(key)) {
            if (onComplete != null) onComplete.run();
            return;
        }
        try {
            workerPool.execute(() -> {
                try {
                    TellusSampler.prefetch(level, pos);
                    WorkerScratch scratch = SCRATCH.get();
                    long t0 = System.nanoTime();
                    TellusSampler.Context ctx = TellusSampler.sampleBatch(level, pos, scratch.sampler);
                    if (ctx != null) {
                        buildAndIngest(level, pos, ctx, scratch);
                    }
                    long elapsed = System.nanoTime() - t0;
                    com.ethan.voxyworldgenv2.stats.NativeStats.record(elapsed);
                } catch (Throwable t) {
                    VoxyWorldGenV2.LOGGER.error("tellus-voxy build failed for {}", pos, t);
                } finally {
                    buildingChunks.remove(key);
                    if (onComplete != null) onComplete.run();
                }
            });
        } catch (Throwable t) {
            buildingChunks.remove(key);
            if (onComplete != null) onComplete.run();
        }
    }

    public static long seedFromCoords(int x, int y, int z) {
        long seed = (long) (x * 3129871) ^ (long) z * 116129781L ^ (long) y;
        seed = seed * seed * 42317861L + seed * 11L;
        return seed >> 16;
    }

    private static void buildAndIngest(ServerLevel level, ChunkPos pos,
                                       TellusSampler.Context ctx, WorkerScratch scratch) {
        if (!VoxyIngester.isAvailable() || !RustChunkBridge.isAvailable()) return;
        Object voxy = VoxyIngester.getVoxyInstance();
        if (voxy == null) return;
        Object engine = VoxyIngester.getWorldEngine(voxy, level);
        if (engine == null) return;
        Object mapper = VoxyIngester.getMapper(engine);
        if (mapper == null) return;
        VoxyIngester.Palette palette = VoxyIngester.getPalette(mapper);
        if (palette == null) return;

        BiomeSource biomeSource = level.getChunkSource().getGenerator().getBiomeSource();
        Climate.Sampler sampler = level.getChunkSource().randomState().sampler();

        int minX = pos.getMinBlockX();
        int minZ = pos.getMinBlockZ();
        scratch.beginChunk();

        int[] heights = scratch.sampler.heights;
        for (int i = 0; i < 256; i++) {
            int wx = minX + (i & 15);
            int wz = minZ + (i >> 4);
            int h = heights[i];
            Holder<Biome> biome = biomeSource.getNoiseBiome(
                    QuartPos.fromBlock(wx), QuartPos.fromBlock(h), QuartPos.fromBlock(wz), sampler);
            scratch.colBiomeSlot[i] = scratch.biomeSlot(palette, biome);
        }

        collectTreeCandidates(level, pos, ctx, scratch, palette, biomeSource, sampler, minX, minZ);

        System.arraycopy(palette.blockIds, 0, scratch.blockIds, 0, RustChunkBridge.BLOCK_COUNT);
        System.arraycopy(palette.blockOpacities, 0, scratch.blockOpacities, 0, RustChunkBridge.BLOCK_COUNT);

        int sectionCount = level.getSectionsCount();
        int minSectionY = level.getMinSectionY();
        if (sectionCount <= 0 || sectionCount > MAX_SECTIONS) {
            VoxyWorldGenV2.LOGGER.warn("unsupported section count {} in {}", sectionCount, level.dimension());
            return;
        }
        scratch.ensureSections(sectionCount);

        int filled;
        try {
            filled = RustChunkBridge.buildChunk(
                    minX, minZ, minSectionY, sectionCount, pos.toLong(),
                    heights,
                    scratch.sampler.coverClasses,
                    scratch.sampler.slopes,
                    scratch.sampler.hasWater,
                    scratch.sampler.waterSurfaces,
                    scratch.colBiomeSlot,
                    scratch.biomeVoxyIds,
                    scratch.biomeFlags,
                    scratch.blockIds,
                    scratch.blockOpacities,
                    scratch.treeCount,
                    scratch.treeX,
                    scratch.treeY,
                    scratch.treeZ,
                    scratch.treeBiomeSlot,
                    scratch.treeSeeds,
                    scratch.sectionArrays,
                    scratch.outNonAir,
                    scratch.outFilled
            );
        } catch (Throwable t) {
            VoxyWorldGenV2.LOGGER.error("native chunk build failed for {}", pos, t);
            return;
        }
        if (filled <= 0) return;

        for (int sy = 0; sy < sectionCount; sy++) {
            if (scratch.outFilled[sy] == 0) continue;
            Object vs = scratch.sections[sy];
            if (vs == null) continue;
            VoxyIngester.setPosition(vs, pos.x, minSectionY + sy, pos.z);
            VoxyIngester.setNonAirCount(vs, scratch.outNonAir[sy]);
            // Rust already computed the four Voxy mip levels; insertUpdate is
            // the same Voxy jar method the legacy builder called after mipSection.
            VoxyIngester.insertUpdate(engine, vs);
        }
    }

    private static void collectTreeCandidates(ServerLevel level, ChunkPos pos,
                                              TellusSampler.Context ctx, WorkerScratch scratch,
                                              VoxyIngester.Palette palette,
                                              BiomeSource biomeSource, Climate.Sampler sampler,
                                              int minX, int minZ) {
        int cellMinX = Math.floorDiv(minX - 8, 5);
        int cellMaxX = Math.floorDiv(minX + 23, 5);
        int cellMinZ = Math.floorDiv(minZ - 8, 5);
        int cellMaxZ = Math.floorDiv(minZ + 23, 5);

        // Only trees whose canopy can reach into this chunk matter. The
        // largest canopy radius in the builder is 5 blocks (jungle/dark oak).
        int trunkMinX = minX - 5;
        int trunkMaxX = minX + 20;
        int trunkMinZ = minZ - 5;
        int trunkMaxZ = minZ + 20;
        int loopMinX = Math.max(cellMinX, Math.floorDiv(trunkMinX, 5));
        int loopMaxX = Math.min(cellMaxX, Math.floorDiv(trunkMaxX, 5));
        int loopMinZ = Math.max(cellMinZ, Math.floorDiv(trunkMinZ, 5));
        int loopMaxZ = Math.min(cellMaxZ, Math.floorDiv(trunkMaxZ, 5));

        long seedBase = level.getSeed();
        TellusSampler.WorkBuffers sample = scratch.sampler;

        for (int cx = loopMinX; cx <= loopMaxX; cx++) {
            for (int cz = loopMinZ; cz <= loopMaxZ; cz++) {
                long cellSeed = seedFromCoords(cx, 0, cz) ^ seedBase;
                Random random = new Random(cellSeed);
                int wx = cx * 5 + random.nextInt(5);
                int wz = cz * 5 + random.nextInt(5);

                if (wx < trunkMinX || wx > trunkMaxX || wz < trunkMinZ || wz > trunkMaxZ) {
                    continue;
                }

                int dx = wx - minX;
                int dz = wz - minZ;
                boolean gridHit = dx >= -4 && dx < 20 && dz >= -4 && dz < 20;
                int gridIdx = (dz + 4) * 24 + (dx + 4);
                int cover = gridHit ? (sample.coverGrid[gridIdx] & 0xFF) : ctx.sampleCoverClass(wx, wz);
                if (cover != 10 && cover != 95) continue;

                int surface;
                if (gridHit) {
                    if (sample.heightReady[gridIdx] == 0) {
                        sample.heightGrid[gridIdx] = ctx.sampleHeightWithCover(wx, wz, cover);
                        sample.heightReady[gridIdx] = 1;
                    }
                    surface = sample.heightGrid[gridIdx];
                } else {
                    surface = ctx.sampleHeightWithCover(wx, wz, cover);
                }

                int localWaterY;
                if (dx >= 0 && dx < 16 && dz >= 0 && dz < 16) {
                    localWaterY = sample.waterSurfaces[(dz << 4) | dx];
                } else {
                    localWaterY = ctx.seaLevel;
                }

                if (surface >= localWaterY && scratch.treeCount < MAX_TREES) {
                    Holder<Biome> biome = biomeSource.getNoiseBiome(
                            QuartPos.fromBlock(wx), QuartPos.fromBlock(surface),
                            QuartPos.fromBlock(wz), sampler);
                    int slot = scratch.biomeSlot(palette, biome);
                    int t = scratch.treeCount++;
                    scratch.treeX[t] = wx;
                    scratch.treeY[t] = surface;
                    scratch.treeZ[t] = wz;
                    scratch.treeBiomeSlot[t] = slot;
                    scratch.treeSeeds[t] = cellSeed;
                }
            }
        }
    }

    private static int computeBiomeFlags(Holder<Biome> biome) {
        if (biome == null) return 0;
        int flags = 0;
        if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER)) flags |= FLAG_OCEAN_OR_RIVER;
        if (biome.is(Biomes.DESERT)) flags |= FLAG_DESERT;
        if (biome.is(BiomeTags.IS_BEACH)) flags |= FLAG_BEACH;
        if (biome.is(BiomeTags.IS_BADLANDS)) flags |= FLAG_BADLANDS;
        if (biome.is(Biomes.MANGROVE_SWAMP)) flags |= FLAG_MANGROVE_SWAMP;
        if (biome.is(Biomes.SNOWY_PLAINS) || biome.is(Biomes.SNOWY_TAIGA)) flags |= FLAG_SNOWY_PLAINS_TAIGA;
        if (biome.is(BiomeTags.IS_TAIGA)
                || biome.is(Biomes.GROVE)
                || biome.is(Biomes.SNOWY_SLOPES)
                || biome.is(Biomes.FROZEN_PEAKS)
                || biome.is(Biomes.WINDSWEPT_HILLS)
                || biome.is(Biomes.WINDSWEPT_GRAVELLY_HILLS)) {
            flags |= FLAG_SPRUCE;
        }
        if (biome.is(BiomeTags.IS_JUNGLE)) flags |= FLAG_JUNGLE;
        if (biome.is(Biomes.BIRCH_FOREST) || biome.is(Biomes.OLD_GROWTH_BIRCH_FOREST)) flags |= FLAG_BIRCH;
        if (biome.is(Biomes.DARK_FOREST)) flags |= FLAG_DARK_FOREST;
        return flags;
    }

    /**
     * Per-worker reusable arrays and reusable VoxelizedSection holders. The
     * native call writes section longs straight into those holders, so the
     * hot path performs no per-chunk section allocations in Java.
     */
    private static final class WorkerScratch {
        final TellusSampler.WorkBuffers sampler = new TellusSampler.WorkBuffers();
        final int[] colBiomeSlot = new int[256];
        final int[] biomeVoxyIds = new int[BIOME_TABLE_SIZE];
        final int[] biomeFlags = new int[BIOME_TABLE_SIZE];
        final IdentityHashMap<Holder<Biome>, Integer> biomeSlots = new IdentityHashMap<>(32);

        final int[] treeX = new int[MAX_TREES];
        final int[] treeY = new int[MAX_TREES];
        final int[] treeZ = new int[MAX_TREES];
        final int[] treeBiomeSlot = new int[MAX_TREES];
        final long[] treeSeeds = new long[MAX_TREES];

        final int[] blockIds = new int[RustChunkBridge.BLOCK_COUNT];
        final int[] blockOpacities = new int[RustChunkBridge.BLOCK_COUNT];

        Object[] sections = new Object[32];
        long[][] sectionArrays = new long[32][];
        int[] outNonAir = new int[32];
        byte[] outFilled = new byte[32];

        int biomeCount;
        int treeCount;

        void beginChunk() {
            biomeCount = 0;
            treeCount = 0;
            biomeSlots.clear();
        }

        int biomeSlot(VoxyIngester.Palette palette, Holder<Biome> biome) {
            Integer existing = biomeSlots.get(biome);
            if (existing != null) return existing;
            if (biomeCount >= biomeVoxyIds.length) {
                // Practically unreachable (a chunk has at most 320 distinct
                // biome samples), but never index outside the native tables.
                return 0;
            }
            int slot = biomeCount++;
            biomeSlots.put(biome, slot);
            biomeVoxyIds[slot] = palette.getBiomeId(biome);
            biomeFlags[slot] = computeBiomeFlags(biome);
            return slot;
        }

        void ensureSections(int count) {
            if (sections.length < count) {
                int newSize = Math.max(count, sections.length * 2);
                sections = new Object[newSize];
                sectionArrays = new long[newSize][];
                outNonAir = new int[newSize];
                outFilled = new byte[newSize];
            }
            for (int i = 0; i < count; i++) {
                if (sections[i] == null) {
                    Object vs = VoxyIngester.createEmptySection();
                    if (vs == null) throw new IllegalStateException("Voxy createEmpty() returned null");
                    long[] data = VoxyIngester.getSectionData(vs);
                    if (data == null || data.length < 4681) {
                        throw new IllegalStateException("Unexpected Voxy section array");
                    }
                    sections[i] = vs;
                    sectionArrays[i] = data;
                }
            }
        }
    }
}
