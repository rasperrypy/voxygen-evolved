package com.yucareux.tellus.world.data.elevation;

/** Offline test stub with cheap deterministic elevation lookups. */
public final class TellusElevationSource {
    private static final float[] GRID = new float[4096];

    static {
        for (int i = 0; i < GRID.length; i++) {
            int x = i & 63;
            int z = i >> 6;
            double v = Math.sin(x * 0.21) * 18.0 + Math.cos(z * 0.17) * 14.0
                    + Math.sin((x + z) * 0.11) * 9.0;
            GRID[i] = (float) v;
        }
    }

    public double sampleElevationMeters(double worldX, double worldZ, double worldScale, boolean oceanZoom) {
        int ix = ((int) Math.floor(worldX / 3.0)) & 63;
        int iz = ((int) Math.floor(worldZ / 3.0)) & 63;
        float h = GRID[(iz << 6) | ix];
        return oceanZoom ? Math.min(h, -8.0f) : h;
    }
}
