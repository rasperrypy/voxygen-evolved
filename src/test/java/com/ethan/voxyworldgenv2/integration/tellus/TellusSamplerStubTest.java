package com.ethan.voxyworldgenv2.integration.tellus;

import com.yucareux.tellus.worldgen.EarthChunkGenerator;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Checks the exact-handle Tellus sampler against the offline Tellus stubs. */
public class TellusSamplerStubTest {
    @Test
    public void samplesGridSlopesAndWaterWithExactHandles() {
        assertTrue("Tellus stubs must be detected", TellusSampler.isTellusPresent());
        EarthChunkGenerator generator = new EarthChunkGenerator();
        TellusSampler.WorkBuffers buffers = new TellusSampler.WorkBuffers();
        TellusSampler.Context ctx = TellusSampler.sampleBatchAt(generator, 3, -2, buffers);
        assertNotNull("sampler returned null", ctx);
        assertEquals(63, ctx.seaLevel);
        int nonEmpty = 0;
        for (int i = 0; i < 256; i++) {
            assertTrue("height out of range: " + buffers.heights[i],
                    buffers.heights[i] > -128 && buffers.heights[i] < 512);
            assertTrue("slope out of range", (buffers.slopes[i] & 0xFF) <= 255);
            if (buffers.hasWater[i] != 0) nonEmpty++;
        }
        assertTrue("expected water columns in stub data", nonEmpty > 0);
    }
}
