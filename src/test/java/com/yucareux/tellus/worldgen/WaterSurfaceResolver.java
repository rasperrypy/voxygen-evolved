package com.yucareux.tellus.worldgen;

/** Offline test stub for Tellus' per-chunk water surface data. */
public final class WaterSurfaceResolver {
    public static final class WaterChunkData {
        private final double baseX;
        private final double baseZ;

        WaterChunkData(int chunkX, int chunkZ) {
            this.baseX = chunkX * 16.0;
            this.baseZ = chunkZ * 16.0;
        }

        public boolean hasWater(int x, int z) {
            return waterSurface(x, z) > terrainSurface(x, z);
        }

        public int waterSurface(int x, int z) {
            return 64;
        }

        public int terrainSurface(int x, int z) {
            double wx = baseX + x;
            double wz = baseZ + z;
            double wave = Math.sin(wx * 0.07) + Math.cos(wz * 0.06);
            return 58 + (int) Math.round(wave * 12.0);
        }
    }

    public WaterChunkData resolveChunkWaterData(int chunkX, int chunkZ) {
        return new WaterChunkData(chunkX, chunkZ);
    }
}
