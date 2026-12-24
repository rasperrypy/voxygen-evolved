package com.ethan.voxyworldgenv2.integration.tellus;

import com.ethan.voxyworldgenv2.bench.LegacyTellusSampler;
import com.yucareux.tellus.worldgen.EarthChunkGenerator;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Compares the optimized Tellus sampler (exact handles, lazy 24x24 grid,
 * short-circuit slopes, cached shoreline ring) with the legacy reflection
 * sampler + old TellusIntegration shoreline pass on the 0.8.4-shaped stubs.
 */
public class TellusSamplerParityTest {
    @BeforeClass
    public static void requireTellusStubs() {
        Assume.assumeTrue("Tellus stubs not detected", TellusSampler.isTellusPresent());
    }

    @Test
    public void matchesLegacySamplerOnHeightsWaterCoverAndSlopeThreshold() {
        EarthChunkGenerator generator = new EarthChunkGenerator();
        TellusSampler.WorkBuffers buffers = new TellusSampler.WorkBuffers();
        int[][] chunks = {{3, -2}, {-7, 5}, {0, 0}, {11, 9}};
        for (int[] chunk : chunks) {
            int cx = chunk[0], cz = chunk[1];
            LegacyTellusSampler.Sampled legacy = LegacyTellusSampler.sampleFull(generator, cx, cz);
            TellusSampler.Context ctx = TellusSampler.sampleBatchAt(generator, cx, cz, buffers);
            String label = "chunk " + cx + "," + cz;
            assertTrue("sampleBatchAt returned null for " + label, ctx != null);
            assertEquals(label + " sea level", 63, ctx.seaLevel);
            for (int i = 0; i < 256; i++) {
                String col = label + " col " + i;
                assertEquals(col + " height", legacy.heights()[i], buffers.heights[i]);
                assertEquals(col + " cover", legacy.covers()[i], buffers.coverClasses[i]);
                assertEquals(col + " water flag", legacy.hasWater()[i], buffers.hasWater[i] != 0);
                assertEquals(col + " water surface", legacy.waterSurfaces()[i], buffers.waterSurfaces[i]);
                int oldSlope = legacy.slopes()[i] & 0xFF;
                int newSlope = buffers.slopes[i] & 0xFF;
                // Rust only consumes the slope >= 3 boolean; when the legacy
                // max difference is below 3 the stored value stays exact.
                assertEquals(col + " slope >= 3", oldSlope >= 3, newSlope >= 3);
                if (oldSlope < 3) {
                    assertEquals(col + " small slope", oldSlope, newSlope);
                }
            }
        }
    }
}
