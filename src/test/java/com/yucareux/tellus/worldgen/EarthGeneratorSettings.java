package com.yucareux.tellus.worldgen;

/**
 * Offline test stub matching Tellus 0.8.4 settings: no resolveSeaLevel();
 * the sampler's optional accessor must fall back to effectiveHeightOffset().
 */
public final class EarthGeneratorSettings {
    public double worldScale() {
        return 1.0;
    }

    public double terrestrialHeightScale() {
        return 1.0;
    }

    public double oceanicHeightScale() {
        return 1.0;
    }

    public int heightOffset() {
        return 0;
    }

    public int effectiveHeightOffset() {
        return 63;
    }
}
