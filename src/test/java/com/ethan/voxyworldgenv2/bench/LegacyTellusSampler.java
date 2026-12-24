package com.ethan.voxyworldgenv2.bench;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/**
 * Reference copy of the pre-3.0 Tellus sampling pipeline: generic
 * MethodHandle.invoke() calls with boxed arguments, four independent slope
 * samples per column (1024 elevation/mask samples per chunk), plus the old
 * TellusIntegration expanded-water ring (320 more reflective cover calls) and
 * shoreline height pass. Uses raw chunk coordinates so it runs offline.
 */
public final class LegacyTellusSampler {
    private static final MethodHandle getSettings;
    private static final MethodHandle worldScale;
    private static final MethodHandle terrestrialHeightScale;
    private static final MethodHandle oceanicHeightScale;
    private static final MethodHandle heightOffset;
    private static final MethodHandle effectiveHeightOffset;
    private static final MethodHandle resolveChunkWaterData;
    private static final MethodHandle hasWater;
    private static final MethodHandle waterSurface;
    private static final MethodHandle terrainSurface;
    private static final MethodHandle sampleElevation;
    private static final MethodHandle sampleCover;
    private static final MethodHandle sampleLandMask;
    private static final MethodHandle maskKnown;
    private static final MethodHandle maskLand;
    private static final java.lang.reflect.Field elevationSourceField;
    private static final java.lang.reflect.Field coverSourceField;
    private static final java.lang.reflect.Field maskSourceField;
    private static final java.lang.reflect.Field waterResolverField;

    static {
        try {
            Class<?> gen = Class.forName("com.yucareux.tellus.worldgen.EarthChunkGenerator");
            Class<?> elev = Class.forName("com.yucareux.tellus.world.data.elevation.TellusElevationSource");
            Class<?> cover = Class.forName("com.yucareux.tellus.world.data.cover.TellusLandCoverSource");
            Class<?> mask = Class.forName("com.yucareux.tellus.world.data.mask.TellusLandMaskSource");
            Class<?> sample = Class.forName("com.yucareux.tellus.world.data.mask.TellusLandMaskSource$LandMaskSample");
            Class<?> settings = Class.forName("com.yucareux.tellus.worldgen.EarthGeneratorSettings");
            Class<?> resolver = Class.forName("com.yucareux.tellus.worldgen.WaterSurfaceResolver");
            Class<?> data = Class.forName("com.yucareux.tellus.worldgen.WaterSurfaceResolver$WaterChunkData");
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            elevationSourceField = gen.getDeclaredField("ELEVATION_SOURCE");
            coverSourceField = gen.getDeclaredField("LAND_COVER_SOURCE");
            maskSourceField = gen.getDeclaredField("LAND_MASK_SOURCE");
            waterResolverField = gen.getDeclaredField("waterResolver");
            for (java.lang.reflect.Field f : new java.lang.reflect.Field[] {
                    elevationSourceField, coverSourceField, maskSourceField, waterResolverField}) {
                f.setAccessible(true);
            }

            sampleElevation = lookup.unreflect(elev.getMethod("sampleElevationMeters",
                    double.class, double.class, double.class, boolean.class));
            sampleCover = lookup.unreflect(cover.getMethod("sampleCoverClass",
                    double.class, double.class, double.class));
            sampleLandMask = lookup.unreflect(mask.getMethod("sampleLandMask",
                    double.class, double.class, double.class));
            maskKnown = lookup.unreflect(sample.getMethod("known"));
            maskLand = lookup.unreflect(sample.getMethod("land"));
            getSettings = lookup.unreflect(gen.getMethod("settings"));
            worldScale = lookup.unreflect(settings.getMethod("worldScale"));
            terrestrialHeightScale = lookup.unreflect(settings.getMethod("terrestrialHeightScale"));
            oceanicHeightScale = lookup.unreflect(settings.getMethod("oceanicHeightScale"));
            heightOffset = lookup.unreflect(settings.getMethod("heightOffset"));
            effectiveHeightOffset = lookup.unreflect(settings.getMethod("effectiveHeightOffset"));
            resolveChunkWaterData = lookup.unreflect(resolver.getMethod("resolveChunkWaterData",
                    int.class, int.class));
            hasWater = lookup.unreflect(data.getMethod("hasWater", int.class, int.class));
            waterSurface = lookup.unreflect(data.getMethod("waterSurface", int.class, int.class));
            terrainSurface = lookup.unreflect(data.getMethod("terrainSurface", int.class, int.class));
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public record Sampled(int[] heights, byte[] covers, byte[] slopes,
                          boolean[] hasWater, int[] waterSurfaces) {}

    private LegacyTellusSampler() {}

    /** Raw sampler output (before TellusIntegration pass 1). */
    public static Sampled sample(Object generator, int chunkX, int chunkZ) {
        try {
            Object settings = getSettings.invoke(generator);
            Object elevationSource = elevationSourceField.get(null);
            Object coverSource = coverSourceField.get(null);
            Object maskSource = maskSourceField.get(null);
            Object waterResolver = waterResolverField.get(generator);

            double ws = (double) worldScale.invoke(settings);
            double ths = (double) terrestrialHeightScale.invoke(settings);
            double ohs = (double) oceanicHeightScale.invoke(settings);
            int hOff = (int) heightOffset.invoke(settings);

            int[] heights = new int[256];
            byte[] covers = new byte[256];
            byte[] slopes = new byte[256];
            boolean[] waterFlags = new boolean[256];
            int[] waterSurfaces = new int[256];
            int minX = chunkX << 4;
            int minZ = chunkZ << 4;

            Object waterData = resolveChunkWaterData.invoke(waterResolver, chunkX, chunkZ);
            for (int i = 0; i < 256; i++) {
                int z = i >> 4;
                int x = i & 15;
                int wz = minZ + z;
                int wx = minX + x;
                boolean hw = (boolean) hasWater.invoke(waterData, x, z);
                int terrainH = (int) terrainSurface.invoke(waterData, x, z);
                int waterH = (int) waterSurface.invoke(waterData, x, z);
                heights[i] = terrainH;
                waterFlags[i] = hw;
                waterSurfaces[i] = waterH;
                covers[i] = (byte) (int) sampleCover.invoke(coverSource, (double) wx, (double) wz, ws);

                int step = 4;
                int hE = samplePixelHeight(elevationSource, coverSource, maskSource, ws, ths, ohs, hOff, wx + step, wz);
                int hW = samplePixelHeight(elevationSource, coverSource, maskSource, ws, ths, ohs, hOff, wx - step, wz);
                int hN = samplePixelHeight(elevationSource, coverSource, maskSource, ws, ths, ohs, hOff, wx, wz - step);
                int hS = samplePixelHeight(elevationSource, coverSource, maskSource, ws, ths, ohs, hOff, wx, wz + step);
                int maxDiff = Math.max(Math.max(Math.abs(hE - terrainH), Math.abs(hW - terrainH)),
                        Math.max(Math.abs(hN - terrainH), Math.abs(hS - terrainH)));
                slopes[i] = (byte) Math.min(255, maxDiff);
            }
            return new Sampled(heights, covers, slopes, waterFlags, waterSurfaces);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /**
     * Full old sampler + TellusIntegration pass 1 (ring cover sampling and
     * shoreline height shaping), matching what the legacy worker did before
     * the Java builder ran.
     */
    public static Sampled sampleFull(Object generator, int chunkX, int chunkZ) {
        Sampled s = sample(generator, chunkX, chunkZ);
        try {
            Object settings = getSettings.invoke(generator);
            int seaLevel = (int) effectiveHeightOffset.invoke(settings);
            int minX = chunkX << 4;
            int minZ = chunkZ << 4;

            boolean[] expandedWater = new boolean[24 * 24];
            for (int dz = -4; dz < 20; dz++) {
                for (int dx = -4; dx < 20; dx++) {
                    int idx = (dz + 4) * 24 + (dx + 4);
                    if (dx >= 0 && dx < 16 && dz >= 0 && dz < 16) {
                        expandedWater[idx] = s.hasWater[(dz << 4) | dx];
                    } else {
                        int c = sampleCoverForLevel(generator, minX + dx, minZ + dz);
                        expandedWater[idx] = (c == 80 || c == 0);
                    }
                }
            }

            int[] heights = s.heights;
            byte[] covers = s.covers;
            boolean[] hasWaters = s.hasWater;
            int[] waterHeads = s.waterSurfaces;
            for (int i = 0; i < 256; i++) {
                int h = heights[i];
                int c = covers[i] & 0xFF;
                boolean isOcean = (c == 0 && h <= seaLevel);
                boolean hasWaterValue = hasWaters[i] || (c == 80 || c == 95 || isOcean);
                if (hasWaterValue) {
                    int waterH = hasWaters[i] ? waterHeads[i] : seaLevel;
                    if (waterH <= h) waterH = h + 1;
                    waterHeads[i] = waterH;
                    if (!isOcean) {
                        int distToShore = 5;
                        int ix = i & 15;
                        int iz = i >> 4;
                        for (int d = 1; d < 5; d++) {
                            boolean foundLand = false;
                            for (int dz = -d; dz <= d; dz++) {
                                for (int dx = -d; dx <= d; dx++) {
                                    if (Math.abs(dx) < d && Math.abs(dz) < d) continue;
                                    if (!expandedWater[(iz + dz + 4) * 24 + (ix + dx + 4)]) {
                                        foundLand = true;
                                        break;
                                    }
                                }
                                if (foundLand) break;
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
                    hasWaters[i] = true;
                }
            }
            return s;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /** Old TellusSampler.sampleCoverClass(level, x, z): three generic invokes. */
    private static int sampleCoverForLevel(Object generator, int worldX, int worldZ) throws Throwable {
        Object settings = getSettings.invoke(generator);
        Object coverSource = coverSourceField.get(null);
        double ws = (double) worldScale.invoke(settings);
        return (int) sampleCover.invoke(coverSource, (double) worldX, (double) worldZ, ws);
    }

    private static int samplePixelHeight(Object elevationSource, Object coverSource, Object maskSource,
                                         double ws, double ths, double ohs, int hOff, int wx, int wz) throws Throwable {
        boolean oceanZoom = true;
        Object landSample = sampleLandMask.invoke(maskSource, (double) wx, (double) wz, ws);
        if ((boolean) maskKnown.invoke(landSample)) {
            if ((boolean) maskLand.invoke(landSample)) {
                oceanZoom = false;
            } else {
                int cover = (int) sampleCover.invoke(coverSource, (double) wx, (double) wz, ws);
                oceanZoom = (cover == 0 || cover == 80);
            }
        }
        double elevation = (double) sampleElevation.invoke(elevationSource, (double) wx, (double) wz, ws, oceanZoom);
        double scale = elevation >= 0.0 ? ths : ohs;
        double scaled = (elevation * scale) / ws;
        return ((int) (elevation >= 0.0 ? Math.ceil(scaled) : Math.floor(scaled))) + hOff;
    }
}
