package com.ethan.voxyworldgenv2.nativebridge;

import com.ethan.voxyworldgenv2.bench.ChunkFixture;
import com.ethan.voxyworldgenv2.bench.LegacyJavaBuilder;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

/** Block-for-block parity between the Rust core and the legacy Java builder. */
public class RustChunkParityTest {
    private static final int SECTION_LONGS = 4681;

    @BeforeClass
    public static void requireNative() {
        // -PskipNative intentionally builds without a native binary; skip
        // rather than fail so the fallback-only build stays testable.
        Assume.assumeTrue("Rust native core not available: " + RustChunkBridge.getStatus(),
                RustChunkBridge.isAvailable());
    }

    @Test
    public void matchesLegacyJavaForAllBiomesTreesWaterAndMips() {
        for (int seed = 0; seed < 12; seed++) {
            for (int variant = 0; variant < 4; variant++) {
                ChunkFixture f = ChunkFixture.create(seed, variant);
                LegacyJavaBuilder.Result ref = LegacyJavaBuilder.build(f);

                long[][] out = new long[f.sectionCount][SECTION_LONGS];
                int[] nonAir = new int[f.sectionCount];
                byte[] filled = new byte[f.sectionCount];
                for (int sy = 0; sy < f.sectionCount; sy++) {
                    Arrays.fill(out[sy], 0x0102030405060708L); // ensure the native side overwrites
                }

                int filledCount = RustChunkBridge.buildChunk(
                        f.minX, f.minZ, f.minSectionY, f.sectionCount, f.posLong,
                        f.heights, f.cover, f.slopes, f.hasWater, f.waterHeads,
                        f.colBiomeSlot, f.biomeVoxyIds, f.biomeFlags,
                        f.blockIds, f.blockOpacities,
                        f.treeCount, f.treeX, f.treeY, f.treeZ, f.treeBiomeSlot, f.treeSeeds,
                        out, nonAir, filled);

                String label = "seed=" + seed + " variant=" + variant;
                assertEquals(label + " filledCount", ref.filledCount, filledCount);
                for (int sy = 0; sy < f.sectionCount; sy++) {
                    String sectionLabel = label + " sectionY=" + (f.minSectionY + sy);
                    assertEquals(sectionLabel + " filled", ref.filled[sy], filled[sy] != 0);
                    if (ref.filled[sy]) {
                        assertEquals(sectionLabel + " nonAir", ref.nonAir[sy], nonAir[sy]);
                        assertArrayEquals(sectionLabel + " data", ref.sections[sy], out[sy]);
                    }
                }
            }
        }
    }
}
