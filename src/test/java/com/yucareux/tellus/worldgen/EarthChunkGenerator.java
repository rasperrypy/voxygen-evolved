package com.yucareux.tellus.worldgen;

import com.yucareux.tellus.world.data.cover.TellusLandCoverSource;
import com.yucareux.tellus.world.data.elevation.TellusElevationSource;
import com.yucareux.tellus.world.data.mask.TellusLandMaskSource;

/**
 * Offline test stub matching the Tellus 0.8.x EarthChunkGenerator surface.
 * The source fields are private static/final like in Tellus, so reflection
 * must use getDeclaredField + setAccessible exactly as in production.
 */
public final class EarthChunkGenerator {
    private static final TellusElevationSource ELEVATION_SOURCE = new TellusElevationSource();
    private static final TellusLandCoverSource LAND_COVER_SOURCE = new TellusLandCoverSource();
    private static final TellusLandMaskSource LAND_MASK_SOURCE = new TellusLandMaskSource();

    private final WaterSurfaceResolver waterResolver = new WaterSurfaceResolver();
    private final EarthGeneratorSettings settings = new EarthGeneratorSettings();

    public EarthGeneratorSettings settings() {
        return settings;
    }

    public void prefetchForChunk(int chunkX, int chunkZ) {
        // No-op in the offline stub.
    }
}
