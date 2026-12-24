package com.yucareux.tellus.world.data.mask;

/** Offline test stub matching Tellus' LandMaskSample return type. */
public final class TellusLandMaskSource {
    private static final LandMaskSample KNOWN_LAND = new LandMaskSample(true, true);
    private static final LandMaskSample KNOWN_WATER = new LandMaskSample(true, false);
    private static final LandMaskSample UNKNOWN = new LandMaskSample(false, false);

    public static final class LandMaskSample {
        private final boolean known;
        private final boolean land;

        LandMaskSample(boolean known, boolean land) {
            this.known = known;
            this.land = land;
        }

        public boolean known() {
            return known;
        }

        public boolean land() {
            return land;
        }
    }

    public LandMaskSample sampleLandMask(double worldX, double worldZ, double worldScale) {
        int ix = ((int) Math.floor(worldX / 7.0)) & 31;
        int iz = ((int) Math.floor(worldZ / 7.0)) & 31;
        int v = (ix * 3 + iz * 5) & 15;
        if (v < 10) return KNOWN_LAND;
        if (v < 14) return KNOWN_WATER;
        return UNKNOWN;
    }
}
