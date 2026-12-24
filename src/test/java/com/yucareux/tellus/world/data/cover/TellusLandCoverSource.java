package com.yucareux.tellus.world.data.cover;

/** Offline test stub with deterministic land-cover classes. */
public final class TellusLandCoverSource {
    private static final int[] CLASSES = {80, 80, 10, 20, 30, 10, 40, 60, 90, 95, 100, 10, 70, 30, 80, 20};

    public int sampleCoverClass(double worldX, double worldZ, double worldScale) {
        int ix = ((int) Math.floor(worldX / 5.0)) & 31;
        int iz = ((int) Math.floor(worldZ / 5.0)) & 31;
        return CLASSES[(ix ^ (iz * 7)) & 15];
    }
}
