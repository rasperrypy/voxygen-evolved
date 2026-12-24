package com.ethan.voxyworldgenv2.integration.tellus;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Fast reflective bridge to Tellus.
 *
 * The legacy path called several MethodHandle.invoke() boxed invocations for
 * every one of the 256 columns and sampled each 4-block slope neighbour
 * independently. This version resolves the handles once, uses invokeExact
 * call sites, samples a single 24x24 grid per chunk and derives all slopes and
 * shoreline checks from that grid. Java still performs the Tellus queries,
 * the shoreline height pass (applyWaterPass) and tree-candidate selection;
 * the Rust builder handles surface rules, tree geometry, vegetation, props,
 * section packing and Voxy mips, and never calls back into Java.
 */
public final class TellusSampler {
    private static boolean initialized = false;
    private static boolean tellusPresent = false;

    // tellus classes
    private static Class<?> earthChunkGeneratorClass;
    private static Class<?> landMaskSampleClass;

    // bound / typed handles
    private static MethodHandle sampleElevationHandle;   // (double,double,double,boolean)double
    private static MethodHandle sampleCoverHandle;       // (double,double,double)int
    private static MethodHandle sampleLandMaskHandle;    // (double,double,double)Object
    private static MethodHandle landMaskKnownHandle;     // (Object)boolean
    private static MethodHandle landMaskLandHandle;      // (Object)boolean
    private static MethodHandle getSettingsHandle;       // (Object)Object
    private static MethodHandle worldScaleHandle;        // (Object)double
    private static MethodHandle terrestrialHeightScaleHandle; // (Object)double
    private static MethodHandle oceanicHeightScaleHandle;     // (Object)double
    private static MethodHandle heightOffsetHandle;      // (Object)int
    private static MethodHandle seaLevelHandle;          // (Object)int
    private static MethodHandle resolveChunkWaterDataHandle; // (Object,int,int)Object
    private static MethodHandle waterHasWaterHandle;     // (Object,int,int)boolean
    private static MethodHandle waterSurfaceHandle;      // (Object,int,int)int
    private static MethodHandle terrainSurfaceHandle;    // (Object,int,int)int
    private static MethodHandle prefetchHandle;          // (Object,int,int)void

    // fields
    private static Field elevationSourceField;
    private static Field landCoverSourceField;
    private static Field landMaskSourceField;
    private static Field waterResolverField;

    private static final int ESA_NO_DATA = 0;
    private static final int ESA_WATER = 80;
    private static final int GRID_SIZE = 24;
    private static final int GRID_OFFSET = 4;
    private static final int GRID_AREA = GRID_SIZE * GRID_SIZE;

    private TellusSampler() {}

    public static synchronized void initialize() {
        if (initialized) return;
        initialized = true;

        try {
            earthChunkGeneratorClass = Class.forName("com.yucareux.tellus.worldgen.EarthChunkGenerator");
            Class<?> tellusElevationSourceClass = Class.forName("com.yucareux.tellus.world.data.elevation.TellusElevationSource");
            Class<?> tellusLandCoverSourceClass = Class.forName("com.yucareux.tellus.world.data.cover.TellusLandCoverSource");
            Class<?> tellusLandMaskSourceClass = Class.forName("com.yucareux.tellus.world.data.mask.TellusLandMaskSource");
            landMaskSampleClass = Class.forName("com.yucareux.tellus.world.data.mask.TellusLandMaskSource$LandMaskSample");
            Class<?> earthGeneratorSettingsClass = Class.forName("com.yucareux.tellus.worldgen.EarthGeneratorSettings");
            Class<?> waterSurfaceResolverClass = Class.forName("com.yucareux.tellus.worldgen.WaterSurfaceResolver");
            Class<?> waterChunkDataClass = Class.forName("com.yucareux.tellus.worldgen.WaterSurfaceResolver$WaterChunkData");

            MethodHandles.Lookup lookup = MethodHandles.lookup();

            elevationSourceField = earthChunkGeneratorClass.getDeclaredField("ELEVATION_SOURCE");
            elevationSourceField.setAccessible(true);
            landCoverSourceField = earthChunkGeneratorClass.getDeclaredField("LAND_COVER_SOURCE");
            landCoverSourceField.setAccessible(true);
            landMaskSourceField = earthChunkGeneratorClass.getDeclaredField("LAND_MASK_SOURCE");
            landMaskSourceField.setAccessible(true);
            waterResolverField = earthChunkGeneratorClass.getDeclaredField("waterResolver");
            waterResolverField.setAccessible(true);

            Object elevationSource = elevationSourceField.get(null);
            Object landCoverSource = landCoverSourceField.get(null);
            Object landMaskSource = landMaskSourceField.get(null);

            sampleElevationHandle = lookup
                    .unreflect(tellusElevationSourceClass.getMethod("sampleElevationMeters",
                            double.class, double.class, double.class, boolean.class))
                    .bindTo(elevationSource)
                    .asType(MethodType.methodType(double.class,
                            double.class, double.class, double.class, boolean.class));
            sampleCoverHandle = lookup
                    .unreflect(tellusLandCoverSourceClass.getMethod("sampleCoverClass",
                            double.class, double.class, double.class))
                    .bindTo(landCoverSource)
                    .asType(MethodType.methodType(int.class,
                            double.class, double.class, double.class));
            sampleLandMaskHandle = lookup
                    .unreflect(tellusLandMaskSourceClass.getMethod("sampleLandMask",
                            double.class, double.class, double.class))
                    .bindTo(landMaskSource)
                    .asType(MethodType.methodType(Object.class,
                            double.class, double.class, double.class));

            landMaskKnownHandle = lookup
                    .unreflect(landMaskSampleClass.getMethod("known"))
                    .asType(MethodType.methodType(boolean.class, Object.class));
            landMaskLandHandle = lookup
                    .unreflect(landMaskSampleClass.getMethod("land"))
                    .asType(MethodType.methodType(boolean.class, Object.class));

            getSettingsHandle = lookup
                    .unreflect(earthChunkGeneratorClass.getMethod("settings"))
                    .asType(MethodType.methodType(Object.class, Object.class));

            worldScaleHandle = lookup
                    .unreflect(earthGeneratorSettingsClass.getMethod("worldScale"))
                    .asType(MethodType.methodType(double.class, Object.class));
            terrestrialHeightScaleHandle = lookup
                    .unreflect(earthGeneratorSettingsClass.getMethod("terrestrialHeightScale"))
                    .asType(MethodType.methodType(double.class, Object.class));
            oceanicHeightScaleHandle = lookup
                    .unreflect(earthGeneratorSettingsClass.getMethod("oceanicHeightScale"))
                    .asType(MethodType.methodType(double.class, Object.class));

            heightOffsetHandle = optionalIntAccessor(lookup, earthGeneratorSettingsClass,
                    "heightOffset", "effectiveHeightOffset");
            seaLevelHandle = optionalIntAccessor(lookup, earthGeneratorSettingsClass,
                    "resolveSeaLevel", "effectiveHeightOffset", "heightOffset");
            if (heightOffsetHandle == null) {
                heightOffsetHandle = seaLevelHandle;
            }

            resolveChunkWaterDataHandle = lookup
                    .unreflect(waterSurfaceResolverClass.getMethod("resolveChunkWaterData", int.class, int.class))
                    .asType(MethodType.methodType(Object.class, Object.class, int.class, int.class));
            waterHasWaterHandle = lookup
                    .unreflect(waterChunkDataClass.getMethod("hasWater", int.class, int.class))
                    .asType(MethodType.methodType(boolean.class, Object.class, int.class, int.class));
            waterSurfaceHandle = lookup
                    .unreflect(waterChunkDataClass.getMethod("waterSurface", int.class, int.class))
                    .asType(MethodType.methodType(int.class, Object.class, int.class, int.class));
            terrainSurfaceHandle = lookup
                    .unreflect(waterChunkDataClass.getMethod("terrainSurface", int.class, int.class))
                    .asType(MethodType.methodType(int.class, Object.class, int.class, int.class));

            prefetchHandle = lookup
                    .unreflect(earthChunkGeneratorClass.getMethod("prefetchForChunk", int.class, int.class))
                    .asType(MethodType.methodType(void.class, Object.class, int.class, int.class));

            if (heightOffsetHandle == null || seaLevelHandle == null) {
                throw new NoSuchMethodException("tell us height offset/sea level accessor not found");
            }

            tellusPresent = true;
            VoxyWorldGenV2.LOGGER.info("tellus sampler initialized (exact handles, {}x{} grid)", GRID_SIZE, GRID_SIZE);
        } catch (Exception e) {
            VoxyWorldGenV2.LOGGER.warn("tellus not found for sampling integration: " + e.getMessage());
            tellusPresent = false;
        }
    }

    private static MethodHandle optionalIntAccessor(MethodHandles.Lookup lookup, Class<?> cls, String... names) {
        for (String name : names) {
            try {
                Method m = cls.getMethod(name);
                if (m.getReturnType() == int.class || m.getReturnType() == Integer.class) {
                    return lookup.unreflect(m).asType(MethodType.methodType(int.class, Object.class));
                }
            } catch (NoSuchMethodException ignored) {
                // try the next compatible accessor
            } catch (IllegalAccessException ignored) {
                // try the next compatible accessor
            }
        }
        return null;
    }

    public static boolean isTellusPresent() {
        if (!initialized) initialize();
        return tellusPresent;
    }

    public static void prefetch(ServerLevel level, ChunkPos pos) {
        if (!isTellusPresent()) return;
        try {
            Object generator = level.getChunkSource().getGenerator();
            prefetchHandle.invokeExact(generator, pos.x, pos.z);
        } catch (Throwable ignored) {
            // prefetch is only an optimisation; sampling still works without it
        }
    }

    /**
     * Per-worker reusable buffers. Keeping them on the worker thread removes
     * roughly 8 KB of array allocations per generated chunk.
     */
    public static final class WorkBuffers {
        public final int[] heights = new int[256];
        public final byte[] coverClasses = new byte[256];
        public final byte[] slopes = new byte[256];
        public final byte[] hasWater = new byte[256];
        public final int[] waterSurfaces = new int[256];
        public final int[] heightGrid = new int[GRID_AREA];
        public final byte[] heightReady = new byte[GRID_AREA];
        public final byte[] coverGrid = new byte[GRID_AREA];
        final byte[] expandedWater = new byte[GRID_AREA];
    }

    /**
     * Cached Tellus source/settings handles for one chunk sample. All scalar
     * settings and reflective lookups are performed once, not once per pixel.
     */
    public static final class Context {
        final Object waterResolver;
        final double worldScale;
        final double terrestrialHeightScale;
        final double oceanicHeightScale;
        final int heightOffset;
        final int seaLevel;
        Object waterData;

        Context(Object waterResolver, double worldScale, double terrestrialHeightScale,
                double oceanicHeightScale, int heightOffset, int seaLevel) {
            this.waterResolver = waterResolver;
            this.worldScale = worldScale;
            this.terrestrialHeightScale = terrestrialHeightScale;
            this.oceanicHeightScale = oceanicHeightScale;
            this.heightOffset = heightOffset;
            this.seaLevel = seaLevel;
        }

        static Context createFromGenerator(Object generator) throws Throwable {
            Object settings = (Object) getSettingsHandle.invokeExact(generator);
            double worldScale = (double) worldScaleHandle.invokeExact(settings);
            double terrestrial = (double) terrestrialHeightScaleHandle.invokeExact(settings);
            double oceanic = (double) oceanicHeightScaleHandle.invokeExact(settings);
            int heightOffset = (int) heightOffsetHandle.invokeExact(settings);
            int seaLevel = (int) seaLevelHandle.invokeExact(settings);
            Object waterResolver = waterResolverField.get(generator);
            return new Context(waterResolver, worldScale, terrestrial, oceanic, heightOffset, seaLevel);
        }

        boolean resolveWaterData(int chunkX, int chunkZ) {
            try {
                waterData = (Object) resolveChunkWaterDataHandle.invokeExact(waterResolver, chunkX, chunkZ);
                return waterData != null;
            } catch (Throwable t) {
                waterData = null;
                return false;
            }
        }

        public int sampleCoverClass(int worldX, int worldZ) {
            try {
                return (int) sampleCoverHandle.invokeExact((double) worldX, (double) worldZ, worldScale);
            } catch (Throwable t) {
                return 0;
            }
        }

        /** Raw Tellus height for a block column, matching samplePixelHeight(). */
        public int sampleHeightWithCover(int worldX, int worldZ, int coverClass) {
            try {
                boolean oceanZoom = true;
                Object landSample = (Object) sampleLandMaskHandle.invokeExact(
                        (double) worldX, (double) worldZ, worldScale);
                boolean known = (boolean) landMaskKnownHandle.invokeExact(landSample);
                if (known) {
                    if ((boolean) landMaskLandHandle.invokeExact(landSample)) {
                        oceanZoom = false;
                    } else {
                        oceanZoom = coverClass == ESA_NO_DATA || coverClass == ESA_WATER;
                    }
                }
                double elevation = (double) sampleElevationHandle.invokeExact(
                        (double) worldX, (double) worldZ, worldScale, oceanZoom);
                double heightScale = elevation >= 0.0 ? terrestrialHeightScale : oceanicHeightScale;
                double scaled = (elevation * heightScale) / worldScale;
                return (elevation >= 0.0 ? Mth.ceil(scaled) : Mth.floor(scaled)) + heightOffset;
            } catch (Throwable t) {
                return heightOffset;
            }
        }

        boolean waterHasWater(int x, int z) throws Throwable {
            return (boolean) waterHasWaterHandle.invokeExact(waterData, x, z);
        }

        int waterSurface(int x, int z) throws Throwable {
            return (int) waterSurfaceHandle.invokeExact(waterData, x, z);
        }

        int terrainSurface(int x, int z) throws Throwable {
            return (int) terrainSurfaceHandle.invokeExact(waterData, x, z);
        }
    }

    /**
     * Samples one chunk of Terrain data into reusable buffers and returns the
     * bound Tellus context (for the few tree-candidate lookups outside the
     * 16x16 chunk). Returns null when Tellus is unavailable or sampling fails.
     */
    public static Context sampleBatch(ServerLevel level, ChunkPos pos, WorkBuffers out) {
        if (!isTellusPresent()) return null;
        try {
            return sampleBatchForGenerator(level.getChunkSource().getGenerator(), pos, out);
        } catch (Throwable t) {
            VoxyWorldGenV2.LOGGER.debug("tellus sampling failed", t);
            return null;
        }
    }

    /**
     * Generator-level entry point used by the worker path and by the offline
     * benchmark. The generator is Tellus' EarthChunkGenerator in game.
     */
    public static Context sampleBatchForGenerator(Object generator, ChunkPos pos, WorkBuffers out) {
        return sampleBatchAt(generator, pos.x, pos.z, out);
    }

    /** Same as above with raw chunk coordinates (used by offline tests). */
    public static Context sampleBatchAt(Object generator, int chunkX, int chunkZ, WorkBuffers out) {
        if (!isTellusPresent()) return null;
        try {
            Context ctx = Context.createFromGenerator(generator);
            int minX = chunkX << 4;
            int minZ = chunkZ << 4;

            // One coherent 24x24 cover grid covers the chunk, the 4-block slope
            // ring and the shoreline ring. Heights are sampled lazily into a
            // shared 24x24 memo grid: slope checks stop at the first neighbour
            // that already makes the column stony (difference >= 3), and the
            // terrain builder only consumes the slope >= 3 boolean. A slope
            // that reaches 3 is stored as 3; smaller slopes stay exact.
            Arrays.fill(out.heightReady, (byte) 0);
            byte[] coverGrid = out.coverGrid;
            for (int gz = 0; gz < GRID_SIZE; gz++) {
                int worldZ = minZ + gz - GRID_OFFSET;
                int row = gz * GRID_SIZE;
                for (int gx = 0; gx < GRID_SIZE; gx++) {
                    int worldX = minX + gx - GRID_OFFSET;
                    coverGrid[row + gx] = (byte) ctx.sampleCoverClass(worldX, worldZ);
                }
            }

            if (!ctx.resolveWaterData(chunkX, chunkZ)) {
                return null;
            }

            int[] heights = out.heights;
            byte[] covers = out.coverClasses;
            byte[] slopes = out.slopes;
            byte[] hasWater = out.hasWater;
            int[] waterSurfaces = out.waterSurfaces;

            for (int i = 0; i < 256; i++) {
                int x = i & 15;
                int z = i >> 4;
                int gridIdx = (z + GRID_OFFSET) * GRID_SIZE + (x + GRID_OFFSET);
                int cover = coverGrid[gridIdx] & 0xFF;
                covers[i] = (byte) cover;
                try {
                    boolean hWater = ctx.waterHasWater(x, z);
                    int terrainH = ctx.terrainSurface(x, z);
                    int waterH = ctx.waterSurface(x, z);
                    heights[i] = terrainH;
                    hasWater[i] = (byte) (hWater ? 1 : 0);
                    waterSurfaces[i] = waterH;

                    int maxDiff = Math.abs(
                            gridHeight(ctx, out, gridIdx + 4, minX, minZ) - terrainH);
                    if (maxDiff < 3) {
                        int diff = Math.abs(
                                gridHeight(ctx, out, gridIdx - 4, minX, minZ) - terrainH);
                        if (diff >= 3) {
                            maxDiff = 3;
                        } else {
                            if (diff > maxDiff) maxDiff = diff;
                            diff = Math.abs(gridHeight(ctx, out,
                                    gridIdx - 4 * GRID_SIZE, minX, minZ) - terrainH);
                            if (diff >= 3) {
                                maxDiff = 3;
                            } else {
                                if (diff > maxDiff) maxDiff = diff;
                                diff = Math.abs(gridHeight(ctx, out,
                                        gridIdx + 4 * GRID_SIZE, minX, minZ) - terrainH);
                                if (diff >= 3) {
                                    maxDiff = 3;
                                } else if (diff > maxDiff) {
                                    maxDiff = diff;
                                }
                            }
                        }
                    }
                    slopes[i] = (byte) Math.min(255, maxDiff);
                } catch (Throwable t) {
                    heights[i] = ctx.heightOffset;
                    covers[i] = 0;
                    slopes[i] = 0;
                    hasWater[i] = 0;
                    waterSurfaces[i] = ctx.seaLevel;
                }
            }

            // Shoreline visibility ring. Inside the chunk it uses the original
            // water flags, outside it uses the land-cover water/no-data classes,
            // matching the legacy builder.
            byte[] expandedWater = out.expandedWater;
            for (int gz = 0; gz < GRID_SIZE; gz++) {
                int dz = gz - GRID_OFFSET;
                int row = gz * GRID_SIZE;
                for (int gx = 0; gx < GRID_SIZE; gx++) {
                    int dx = gx - GRID_OFFSET;
                    int idx = row + gx;
                    if (dx >= 0 && dx < 16 && dz >= 0 && dz < 16) {
                        expandedWater[idx] = hasWater[(dz << 4) | dx];
                    } else {
                        int c = coverGrid[idx] & 0xFF;
                        expandedWater[idx] = (byte) ((c == ESA_WATER || c == ESA_NO_DATA) ? 1 : 0);
                    }
                }
            }

            applyWaterPass(ctx.seaLevel, out);
            return ctx;
        } catch (Throwable t) {
            VoxyWorldGenV2.LOGGER.debug("tellus sampling failed", t);
            return null;
        }
    }

    private static int gridHeight(Context ctx, WorkBuffers out, int gridIdx,
                                  int minX, int minZ) {
        if (out.heightReady[gridIdx] == 0) {
            int gx = gridIdx % GRID_SIZE;
            int gz = gridIdx / GRID_SIZE;
            int worldX = minX + gx - GRID_OFFSET;
            int worldZ = minZ + gz - GRID_OFFSET;
            int cover = out.coverGrid[gridIdx] & 0xFF;
            out.heightGrid[gridIdx] = ctx.sampleHeightWithCover(worldX, worldZ, cover);
            out.heightReady[gridIdx] = 1;
        }
        return out.heightGrid[gridIdx];
    }

    private static void applyWaterPass(int seaLevel, WorkBuffers out) {
        int[] heights = out.heights;
        byte[] covers = out.coverClasses;
        byte[] hasWater = out.hasWater;
        int[] waterSurfaces = out.waterSurfaces;
        byte[] expandedWater = out.expandedWater;

        for (int i = 0; i < 256; i++) {
            int h = heights[i];
            int c = covers[i] & 0xFF;
            boolean isOcean = (c == ESA_NO_DATA && h <= seaLevel);
            boolean hasWaterValue = hasWater[i] != 0 || c == ESA_WATER || c == 95 || isOcean;

            if (hasWaterValue) {
                int waterH = hasWater[i] != 0 ? waterSurfaces[i] : seaLevel;
                if (waterH <= h) waterH = h + 1;
                waterSurfaces[i] = waterH;

                if (!isOcean) {
                    int distToShore = 5;
                    int ix = i & 15;
                    int iz = i >> 4;
                    for (int d = 1; d < 5; d++) {
                        boolean foundLand = false;
                        for (int dz = -d; dz <= d && !foundLand; dz++) {
                            for (int dx = -d; dx <= d; dx++) {
                                if (Math.abs(dx) < d && Math.abs(dz) < d) continue;
                                if (expandedWater[(iz + dz + GRID_OFFSET) * GRID_SIZE
                                        + (ix + dx + GRID_OFFSET)] == 0) {
                                    foundLand = true;
                                    break;
                                }
                            }
                        }
                        if (foundLand) {
                            distToShore = d;
                            break;
                        }
                    }

                    int targetH = waterH - distToShore;
                    if (h > targetH) {
                        h = targetH;
                        heights[i] = h;
                    }
                } else if (h > seaLevel - 8) {
                    h = seaLevel - 8;
                    heights[i] = h;
                }
                hasWater[i] = 1;
            }
        }
    }

}
