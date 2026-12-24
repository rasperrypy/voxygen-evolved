package com.ethan.voxyworldgenv2.bench;

import java.util.Random;

/**
 * Synthetic but feature-complete chunk input used by the parity test and the
 * benchmark. The layout mirrors the arrays passed to the Rust core.
 */
public final class ChunkFixture {
    public static final int BLOCK_COUNT = 29;
    public static final int FLAG_OCEAN_OR_RIVER = 1 << 0;
    public static final int FLAG_DESERT = 1 << 1;
    public static final int FLAG_BEACH = 1 << 2;
    public static final int FLAG_BADLANDS = 1 << 3;
    public static final int FLAG_MANGROVE_SWAMP = 1 << 4;
    public static final int FLAG_SNOWY_PLAINS_TAIGA = 1 << 5;
    public static final int FLAG_SPRUCE = 1 << 6;
    public static final int FLAG_JUNGLE = 1 << 7;
    public static final int FLAG_BIRCH = 1 << 8;
    public static final int FLAG_DARK_FOREST = 1 << 9;

    public int minX;
    public int minZ;
    public int minSectionY = -4;
    public int sectionCount = 24;
    public int seaLevel = 63;
    public long posLong;

    public final int[] heights = new int[256];
    public final byte[] cover = new byte[256];
    public final byte[] slopes = new byte[256];
    public final byte[] hasWater = new byte[256];
    public final int[] waterHeads = new int[256];
    public final int[] colBiomeSlot = new int[256];
    public final int[] biomeVoxyIds = new int[512];
    public final int[] biomeFlags = new int[512];
    public final int biomeCount = 8;

    public final int[] blockIds = new int[BLOCK_COUNT];
    public final int[] blockOpacities = new int[BLOCK_COUNT];

    public int treeCount;
    public final int[] treeX = new int[256];
    public final int[] treeY = new int[256];
    public final int[] treeZ = new int[256];
    public final int[] treeBiomeSlot = new int[256];
    public final long[] treeSeeds = new long[256];

    public static ChunkFixture create(int seed, int variant) {
        ChunkFixture f = new ChunkFixture();
        f.minX = (seed - 7) * 16;
        f.minZ = (variant - 3) * 16;
        f.posLong = ((long) (seed - 7) << 32) ^ ((variant - 3) & 0xFFFFFFFFL);
        Random layout = new Random(seed * 0x9E3779B97F4A7C15L + variant * 1013904223L);

        initBlocks(f);
        initBiomes(f);

        for (int i = 0; i < 256; i++) {
            int x = i & 15;
            int z = i >> 4;
            int wx = f.minX + x;
            int wz = f.minZ + z;
            double wave = Math.sin((wx + seed * 13) * 0.11) + Math.cos((wz - variant * 7) * 0.09)
                    + 0.4 * Math.sin((wx + wz) * 0.031);
            int relief = (int) Math.round(wave * 14.0);
            int h = 62 + relief + layout.nextInt(5) - 2;

            boolean wetBand = Math.sin((wx + seed * 31) * 0.045) * Math.cos((wz + variant * 17) * 0.052) > 0.42;
            int coverClass;
            if (wetBand) {
                coverClass = 80; // ESA water
                if (h > 57) h = 57 - layout.nextInt(3);
                f.heights[i] = h;
                f.hasWater[i] = 1;
                f.waterHeads[i] = f.seaLevel + layout.nextInt(2);
            } else {
                f.heights[i] = h;
                int roll = layout.nextInt(100);
                if (h > 82) {
                    coverClass = 70; // snow/ice
                } else if (roll < 38) {
                    coverClass = 10; // tree cover
                } else if (roll < 46) {
                    coverClass = 95; // mangrove/water-adjacent
                    f.hasWater[i] = 1;
                    f.waterHeads[i] = Math.max(h + 1, f.seaLevel);
                } else {
                    coverClass = new int[] {20, 30, 40, 60, 90, 100}[roll % 6];
                }
            }
            f.cover[i] = (byte) coverClass;
            f.slopes[i] = (byte) layout.nextInt(7);

            // A handful of slots in every chunk get the ocean/river palette.
            int slot = Math.floorMod((wx / 19) + (wz / 23) + seed + variant, f.biomeCount);
            f.colBiomeSlot[i] = slot;
        }

        // Add a few slope-heavy snow columns to cover the stony/snow branches.
        for (int k = 0; k < 12; k++) {
            int i = layout.nextInt(256);
            f.cover[i] = 70;
            f.slopes[i] = (byte) (3 + layout.nextInt(4));
            f.hasWater[i] = 0;
            f.heights[i] = 70 + layout.nextInt(18);
        }

        addTrees(f, 4 + layout.nextInt(8));
        return f;
    }

    private static void initBlocks(ChunkFixture f) {
        for (int i = 0; i < BLOCK_COUNT; i++) {
            f.blockIds[i] = 100 + i;
            f.blockOpacities[i] = 15;
        }
        // water has light dampening 1, plants are transparent, leaves are 15 (Voxy override).
        f.blockOpacities[2] = 1;
        f.blockOpacities[13] = 0;
        f.blockOpacities[14] = 0;
        f.blockOpacities[15] = 0;
        f.blockOpacities[16] = 0;
        f.blockOpacities[17] = 0;
        f.blockOpacities[18] = 0;
    }

    private static void initBiomes(ChunkFixture f) {
        int[] flags = {
                0,
                FLAG_OCEAN_OR_RIVER,
                FLAG_DESERT,
                FLAG_SNOWY_PLAINS_TAIGA | FLAG_SPRUCE,
                FLAG_JUNGLE,
                FLAG_BIRCH,
                FLAG_DARK_FOREST | FLAG_BADLANDS | FLAG_BEACH,
                FLAG_MANGROVE_SWAMP
        };
        for (int i = 0; i < flags.length; i++) {
            f.biomeVoxyIds[i] = 1000 + i;
            f.biomeFlags[i] = flags[i];
        }
    }

    private static void addTrees(ChunkFixture f, int count) {
        int[] treeFlags = {
                0,
                FLAG_SPRUCE | FLAG_SNOWY_PLAINS_TAIGA,
                FLAG_JUNGLE,
                FLAG_BIRCH,
                FLAG_DARK_FOREST | FLAG_BADLANDS | FLAG_BEACH,
                FLAG_OCEAN_OR_RIVER
        };
        Random r = new Random(f.posLong ^ 0x51A7L);
        for (int n = 0; n < count && f.treeCount < 32; n++) {
            int x = f.minX - 5 + r.nextInt(26);
            int z = f.minZ - 5 + r.nextInt(26);
            int surface = 66 + r.nextInt(28);
            int slot = r.nextInt(treeFlags.length);
            // Reserve slots 8..13 for tree-specific flags so the column biome
            // table and tree biome table stay independent.
            int tableSlot = 8 + slot;
            f.biomeVoxyIds[tableSlot] = 1100 + slot;
            f.biomeFlags[tableSlot] = treeFlags[slot];
            int t = f.treeCount++;
            f.treeX[t] = x;
            f.treeY[t] = surface;
            f.treeZ[t] = z;
            f.treeBiomeSlot[t] = tableSlot;
            f.treeSeeds[t] = r.nextLong();
        }
    }
}
