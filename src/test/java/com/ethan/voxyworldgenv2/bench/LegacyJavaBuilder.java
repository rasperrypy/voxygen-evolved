package com.ethan.voxyworldgenv2.bench;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Reference implementation of the pre-3.0 Java Tellus builder (pass 2,
 * features, section packing and Voxy Mipper). It follows the original Java
 * loops and its boxed {@code HashMap<BlockPos, Long>} / MutableBlockPos lookup
 * pattern (emulated without Minecraft classes) so the Rust output can be
 * compared block-for-block and the benchmark compares equivalent work.
 */
public final class LegacyJavaBuilder {
    private static final int SECTION_LONGS = 4681;
    private static final long BRIGHT_AIR = 15L << 56;
    private static final int LIGHT_15 = 15;

    private static final int STONE = 0;
    private static final int DEEPSLATE = 1;
    private static final int WATER = 2;
    private static final int GRASS = 3;
    private static final int DIRT = 4;
    private static final int GRAVEL = 5;
    private static final int CLAY = 6;
    private static final int SAND = 7;
    private static final int SANDSTONE = 8;
    private static final int RED_SAND = 9;
    private static final int TERRACOTTA = 10;
    private static final int MUD = 11;
    private static final int SNOW_BLOCK = 12;
    private static final int SHORT_GRASS = 13;
    private static final int TALL_GRASS_LOWER = 14;
    private static final int TALL_GRASS_UPPER = 15;
    private static final int SEAGRASS = 16;
    private static final int TALL_SEAGRASS_LOWER = 17;
    private static final int TALL_SEAGRASS_UPPER = 18;
    private static final int OAK_LOG = 19;
    private static final int OAK_LEAVES = 20;
    private static final int BIRCH_LOG = 21;
    private static final int BIRCH_LEAVES = 22;
    private static final int SPRUCE_LOG = 23;
    private static final int SPRUCE_LEAVES = 24;
    private static final int DARK_OAK_LOG = 25;
    private static final int DARK_OAK_LEAVES = 26;
    private static final int JUNGLE_LOG = 27;
    private static final int JUNGLE_LEAVES = 28;

    private LegacyJavaBuilder() {}

    /** Immutable position key, equivalent to BlockPos in the old map. */
    private static final class PosKey {
        final int x;
        final int y;
        final int z;
        final int hash;

        PosKey(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.hash = hash(x, y, z);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            if (o instanceof PosKey p) return x == p.x && y == p.y && z == p.z;
            if (o instanceof MutablePos p) return x == p.x && y == p.y && z == p.z;
            return false;
        }
    }

    /** Reused lookup key, equivalent to BlockPos.MutableBlockPos. */
    private static final class MutablePos {
        int x;
        int y;
        int z;

        void set(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public int hashCode() {
            return hash(x, y, z);
        }

        @Override
        public boolean equals(Object o) {
            if (o instanceof PosKey p) return x == p.x && y == p.y && z == p.z;
            if (o instanceof MutablePos p) return x == p.x && y == p.y && z == p.z;
            return false;
        }
    }

    private static int hash(int x, int y, int z) {
        return (y + z * 31) * 31 + x;
    }

    public static final class Result {
        public final long[][] sections;
        public final int[] nonAir;
        public final boolean[] filled;
        public final int filledCount;

        Result(long[][] sections, int[] nonAir, boolean[] filled, int filledCount) {
            this.sections = sections;
            this.nonAir = nonAir;
            this.filled = filled;
            this.filledCount = filledCount;
        }
    }

    private record Palette(int top, int filler) {}

    public static Result build(ChunkFixture f) {
        long[] colStone = new long[256];
        long[] colDeep = new long[256];
        long[] colWater = new long[256];
        long[] colTop = new long[256];
        long[] colFiller = new long[256];
        boolean[] vegAllowed = new boolean[256];

        int grassId = f.blockIds[GRASS];
        Random random = new Random(f.posLong);
        for (int i = 0; i < 256; i++) {
            int slot = f.colBiomeSlot[i];
            int biomeId = f.biomeVoxyIds[slot];
            int flags = f.biomeFlags[slot];
            int h = f.heights[i];
            int c = f.cover[i] & 0xFF;
            int slope = f.slopes[i] & 0xFF;
            boolean wet = f.hasWater[i] != 0;

            Palette p = getPalette(flags, random);
            long stone = compose(f.blockIds[STONE], biomeId, LIGHT_15);
            long deep = compose(f.blockIds[DEEPSLATE], biomeId, LIGHT_15);
            long water = compose(f.blockIds[WATER], biomeId, LIGHT_15);
            colStone[i] = stone;
            colDeep[i] = deep;
            colWater[i] = water;

            boolean stony = slope >= 3 && h >= 0;
            boolean snowIce = c == 70;
            if (stony) {
                colTop[i] = stone;
                colFiller[i] = stone;
                vegAllowed[i] = false;
            } else if (snowIce) {
                colTop[i] = compose(f.blockIds[SNOW_BLOCK], biomeId, LIGHT_15);
                colFiller[i] = deep;
                vegAllowed[i] = false;
            } else {
                int topId = f.blockIds[p.top];
                colTop[i] = compose(topId, biomeId, LIGHT_15);
                colFiller[i] = compose(f.blockIds[p.filler], biomeId, LIGHT_15);
                boolean badOrDesert = (flags & (ChunkFixture.FLAG_BADLANDS | ChunkFixture.FLAG_DESERT)) != 0;
                vegAllowed[i] = topId == grassId && !badOrDesert && !wet;
            }
        }

        Map<PosKey, Long> props = new HashMap<>();
        MutablePos cursor = new MutablePos();
        int minX = f.minX;
        int minZ = f.minZ;

        // Trees (candidate list already filtered by the sampler).
        for (int t = 0; t < f.treeCount; t++) {
            Random tr = new Random(f.treeSeeds[t]);
            tr.nextInt(5);
            tr.nextInt(5);
            int slot = f.treeBiomeSlot[t];
            int biomeId = f.biomeVoxyIds[slot];
            int flags = f.biomeFlags[slot];
            buildTree(f.treeX[t], f.treeY[t] + 1, f.treeZ[t], f.blockIds, biomeId, flags,
                    props, tr, minX, minZ);
        }

        // placeVegetation
        Random vr = new Random(f.posLong ^ 0x67726173L);
        for (int i = 0; i < 256; i++) {
            if (!vegAllowed[i]) continue;
            if (vr.nextFloat() < 0.20f) {
                int wx = minX + (i & 15);
                int wz = minZ + (i >> 4);
                int h = f.heights[i];
                int biomeId = f.biomeVoxyIds[f.colBiomeSlot[i]];
                if (vr.nextFloat() < 0.15f) {
                    PosKey p1 = new PosKey(wx, h + 1, wz);
                    PosKey p2 = new PosKey(wx, h + 2, wz);
                    if (!props.containsKey(p1) && !props.containsKey(p2)) {
                        props.put(p1, compose(f.blockIds[TALL_GRASS_LOWER], biomeId, LIGHT_15));
                        props.put(p2, compose(f.blockIds[TALL_GRASS_UPPER], biomeId, LIGHT_15));
                    }
                } else {
                    PosKey p1 = new PosKey(wx, h + 1, wz);
                    if (!props.containsKey(p1)) {
                        props.put(p1, compose(f.blockIds[SHORT_GRASS], biomeId, LIGHT_15));
                    }
                }
            }
        }

        // placeUnderwaterVegetation
        Random ur = new Random(f.posLong ^ 0x73656167L);
        for (int i = 0; i < 256; i++) {
            if (f.hasWater[i] == 0) continue;
            int h = f.heights[i];
            int wh = f.waterHeads[i];
            if (wh - h >= 2 && ur.nextFloat() < 0.15f) {
                int wx = minX + (i & 15);
                int wz = minZ + (i >> 4);
                int biomeId = f.biomeVoxyIds[f.colBiomeSlot[i]];
                if (wh - h >= 3 && ur.nextFloat() < 0.10f) {
                    props.put(new PosKey(wx, h + 1, wz),
                            compose(f.blockIds[TALL_SEAGRASS_LOWER], biomeId, LIGHT_15));
                    props.put(new PosKey(wx, h + 2, wz),
                            compose(f.blockIds[TALL_SEAGRASS_UPPER], biomeId, LIGHT_15));
                } else {
                    props.put(new PosKey(wx, h + 1, wz),
                            compose(f.blockIds[SEAGRASS], biomeId, LIGHT_15));
                }
            }
        }

        int maxHV = -64;
        for (int h : f.heights) if (h > maxHV) maxHV = h;
        for (int i = 0; i < 256; i++) {
            if (f.hasWater[i] != 0 && f.waterHeads[i] > maxHV) maxHV = f.waterHeads[i];
        }
        for (PosKey p : props.keySet()) {
            if (p.y > maxHV) maxHV = p.y;
        }

        int[] opacity = buildOpacityTable(f);
        int fallbackOpacity = 0;
        for (int op : f.blockOpacities) if (op > 0) { fallbackOpacity = op; break; }

        long[][] sections = new long[f.sectionCount][];
        int[] nonAir = new int[f.sectionCount];
        boolean[] filled = new boolean[f.sectionCount];
        int filledCount = 0;

        for (int sy = 0; sy < f.sectionCount; sy++) {
            int sY = f.minSectionY + sy;
            int bY = sY << 4;
            if (bY > maxHV + 16) continue;

            long[] data = new long[SECTION_LONGS];
            Arrays.fill(data, BRIGHT_AIR);
            int nAir = 0;
            for (int i = 0; i < 4096; i++) {
                int ly = (i >> 8) & 15;
                int lz = (i >> 4) & 15;
                int lx = i & 15;
                int col = (lz << 4) | lx;
                int wX = minX + lx;
                int wY = bY + ly;
                int wZ = minZ + lz;
                int h = f.heights[col];

                if (wY <= h) {
                    data[i] = (wY == h) ? colTop[col]
                            : (wY > h - 4) ? colFiller[col]
                            : (wY < 0) ? colDeep[col] : colStone[col];
                    nAir++;
                } else if (f.hasWater[col] != 0 && wY <= f.waterHeads[col]) {
                    data[i] = colWater[col];
                    nAir++;
                } else {
                    cursor.set(wX, wY, wZ);
                    Long prop = props.get(cursor);
                    if (prop != null) {
                        data[i] = prop;
                        if (prop != BRIGHT_AIR) nAir++;
                    }
                }
            }
            if (nAir == 0) continue;
            referenceMipSection(data, opacity, fallbackOpacity);
            sections[sy] = data;
            nonAir[sy] = nAir;
            filled[sy] = true;
            filledCount++;
        }
        return new Result(sections, nonAir, filled, filledCount);
    }

    private static int[] buildOpacityTable(ChunkFixture f) {
        int maxId = 0;
        for (int id : f.blockIds) maxId = Math.max(maxId, id);
        int[] table = new int[maxId + 1];
        for (int i = 0; i < f.blockIds.length; i++) {
            table[f.blockIds[i]] = Math.min(15, Math.max(0, f.blockOpacities[i]));
        }
        return table;
    }

    private static Palette getPalette(int flags, Random random) {
        if ((flags & ChunkFixture.FLAG_OCEAN_OR_RIVER) != 0) {
            int roll = random.nextInt(100);
            if (roll < 10) return new Palette(GRAVEL, GRAVEL);
            if (roll < 15) return new Palette(CLAY, CLAY);
            return new Palette(SAND, SAND);
        }
        if ((flags & ChunkFixture.FLAG_DESERT) != 0) return new Palette(SAND, SANDSTONE);
        if ((flags & ChunkFixture.FLAG_BEACH) != 0) return new Palette(SAND, SAND);
        if ((flags & ChunkFixture.FLAG_BADLANDS) != 0) return new Palette(RED_SAND, TERRACOTTA);
        if ((flags & ChunkFixture.FLAG_MANGROVE_SWAMP) != 0) return new Palette(MUD, MUD);
        if ((flags & ChunkFixture.FLAG_SNOWY_PLAINS_TAIGA) != 0) return new Palette(SNOW_BLOCK, DIRT);
        return new Palette(GRASS, DIRT);
    }

    private static long compose(int blockId, int biomeId, int light) {
        if (blockId == 0) return ((long) (light & 0xFF)) << 56;
        return (((long) (light & 0xFF)) << 56)
                | (((long) (biomeId & 0x1FF)) << 47)
                | (((long) (blockId & 0xFFFFF)) << 27);
    }

    private static void setIfInChunk(int x, int y, int z, long id, Map<PosKey, Long> blocks,
                                     int minX, int minZ) {
        if (x >= minX && x < minX + 16 && z >= minZ && z < minZ + 16) {
            blocks.put(new PosKey(x, y, z), id);
        }
    }

    private static void buildTree(int x, int y, int z, int[] blocks, int biomeId, int flags,
                                  Map<PosKey, Long> props, Random random, int minX, int minZ) {
        if ((flags & ChunkFixture.FLAG_SPRUCE) != 0) {
            buildSpruce(x, y, z, blocks, biomeId, props, random, minX, minZ);
        } else if ((flags & ChunkFixture.FLAG_JUNGLE) != 0) {
            buildJungle(x, y, z, blocks, biomeId, props, random, minX, minZ);
        } else if ((flags & ChunkFixture.FLAG_BIRCH) != 0) {
            buildBirch(x, y, z, blocks, biomeId, props, random, minX, minZ);
        } else if ((flags & ChunkFixture.FLAG_DARK_FOREST) != 0) {
            buildDarkOak(x, y, z, blocks, biomeId, props, random, minX, minZ);
        } else {
            buildOak(x, y, z, blocks, biomeId, props, random, minX, minZ);
        }
    }

    private static long leafId(int[] b, int idx, int biomeId) {
        return compose(b[idx], biomeId, LIGHT_15);
    }

    private static void buildOak(int x, int y, int z, int[] b, int biomeId,
                                 Map<PosKey, Long> props, Random r, int minX, int minZ) {
        int height = 5 + r.nextInt(2);
        long log = leafId(b, OAK_LOG, biomeId);
        long leaf = leafId(b, OAK_LEAVES, biomeId);
        for (int i = 0; i < height; i++) setIfInChunk(x, y + i, z, log, props, minX, minZ);
        int tipY = y + height - 1;
        fillEllipsoid(x, tipY, z, 2.8, 2.5, 2.8, leaf, props, minX, minZ, r, 0.1);
        setIfInChunk(x, tipY, z, log, props, minX, minZ);
    }

    private static void buildBirch(int x, int y, int z, int[] b, int biomeId,
                                   Map<PosKey, Long> props, Random r, int minX, int minZ) {
        int height = 6 + r.nextInt(4);
        long log = leafId(b, BIRCH_LOG, biomeId);
        long leaf = leafId(b, BIRCH_LEAVES, biomeId);
        for (int i = 0; i < height; i++) setIfInChunk(x, y + i, z, log, props, minX, minZ);
        fillEllipsoid(x, y + height - 2, z, 1.8, 3.5, 1.8, leaf, props, minX, minZ, r, 0.05);
    }

    private static void buildSpruce(int x, int y, int z, int[] b, int biomeId,
                                    Map<PosKey, Long> props, Random r, int minX, int minZ) {
        int height = 10 + r.nextInt(6);
        long log = leafId(b, SPRUCE_LOG, biomeId);
        long leaf = leafId(b, SPRUCE_LEAVES, biomeId);
        for (int i = 0; i < height; i++) setIfInChunk(x, y + i, z, log, props, minX, minZ);
        int currentRadius = 1;
        int maxRadius = 3;
        for (int oy = height - 1; oy >= 2; oy--) {
            double rr = currentRadius + (r.nextDouble() * 0.7);
            for (int ox = (int) -Math.ceil(rr); ox <= Math.ceil(rr); ox++) {
                for (int oz = (int) -Math.ceil(rr); oz <= Math.ceil(rr); oz++) {
                    double d2 = ox * ox + oz * oz;
                    if (d2 <= rr * rr) {
                        setIfInChunk(x + ox, y + oy, z + oz, leaf, props, minX, minZ);
                    }
                }
            }
            if (oy % 2 == 0) {
                if (currentRadius < maxRadius) currentRadius++;
                else currentRadius--;
            }
        }
        setIfInChunk(x, y + height, z, leaf, props, minX, minZ);
    }

    private static void buildDarkOak(int x, int y, int z, int[] b, int biomeId,
                                     Map<PosKey, Long> props, Random r, int minX, int minZ) {
        int height = 4 + r.nextInt(2);
        long log = leafId(b, DARK_OAK_LOG, biomeId);
        long leaf = leafId(b, DARK_OAK_LEAVES, biomeId);
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                for (int i = 0; i < height; i++) {
                    setIfInChunk(x + dx, y + i, z + dz, log, props, minX, minZ);
                }
            }
        }
        fillEllipsoid(x, y + height, z, 4.2, 2.2, 4.2, leaf, props, minX, minZ, r, 0.1);
    }

    private static void buildJungle(int x, int y, int z, int[] b, int biomeId,
                                    Map<PosKey, Long> props, Random r, int minX, int minZ) {
        int height = 12 + r.nextInt(15);
        long log = leafId(b, JUNGLE_LOG, biomeId);
        long leaf = leafId(b, JUNGLE_LEAVES, biomeId);
        for (int i = 0; i < height; i++) setIfInChunk(x, y + i, z, log, props, minX, minZ);
        for (int branch = 0; branch < 4; branch++) {
            int bh = (int) (height * 0.6) + r.nextInt((int) (height * 0.4));
            int box = r.nextInt(5) - 2;
            int boz = r.nextInt(5) - 2;
            fillEllipsoid(x + box, y + bh, z + boz, 3.5, 2.5, 3.5, leaf, props, minX, minZ, r, 0.2);
        }
        fillEllipsoid(x, y + height, z, 4.5, 3.5, 4.5, leaf, props, minX, minZ, r, 0.1);
    }

    private static void fillEllipsoid(int x, int y, int z, double rx, double ry, double rz,
                                      long id, Map<PosKey, Long> props, int minX, int minZ,
                                      Random random, double noise) {
        int startX = (int) -Math.ceil(rx);
        int endX = (int) Math.ceil(rx);
        int startY = (int) -Math.ceil(ry);
        int endY = (int) Math.ceil(ry);
        int startZ = (int) -Math.ceil(rz);
        int endZ = (int) Math.ceil(rz);
        for (int ox = startX; ox <= endX; ox++) {
            for (int oy = startY; oy <= endY; oy++) {
                for (int oz = startZ; oz <= endZ; oz++) {
                    double dx = ox / rx;
                    double dy = oy / ry;
                    double dz = oz / rz;
                    double dist = dx * dx + dy * dy + dz * dz;
                    if (dist <= 1.0 + (random.nextDouble() * noise)) {
                        setIfInChunk(x + ox, y + oy, z + oz, id, props, minX, minZ);
                    }
                }
            }
        }
    }

    // ---- exact Voxy 0.2.x Mipper reference ---------------------------------
    private static boolean isAir(long id) {
        return ((id >>> 27) & ((1L << 20) - 1)) == 0;
    }

    private static int lightId(long id) {
        return (int) ((id >>> 56) & 0xFF);
    }

    private static long withLight(long id, int light) {
        return (id & (~(0xFFL << 56))) | (((long) (light & 0xFF)) << 56);
    }

    private static long mip8(long[] in, int[] opacity, int fallback) {
        int max = -1;
        for (int label = 0; label < 8; label++) {
            long id = in[label];
            if (isAir(id)) continue;
            int blockId = (int) ((id >>> 27) & ((1L << 20) - 1));
            int op = blockId >= 0 && blockId < opacity.length ? opacity[blockId] : fallback;
            int score = (op << 4) | label;
            if (score > max) max = score;
        }
        if (max != -1) return in[max & 7];
        int blockLight = 0;
        int skyLight = 0;
        for (long id : in) {
            int l = lightId(id);
            blockLight += l & 0xF0;
            skyLight += l & 0x0F;
        }
        blockLight = (blockLight / 8) & 0xF0;
        skyLight = (int) Math.ceil(skyLight / 8.0);
        return withLight(in[7], blockLight | skyLight);
    }

    private static int srcIndex(int bits, int x, int y, int z, int base) {
        return base + ((y << (bits * 2)) | (z << bits) | x);
    }

    private static void mipLevel(long[] data, int srcBits, int srcBase, int dstBits, int dstBase,
                                 int[] opacity, int fallback) {
        int n = 1 << dstBits;
        long[] in = new long[8];
        for (int dy = 0; dy < n; dy++) {
            for (int dz = 0; dz < n; dz++) {
                for (int dx = 0; dx < n; dx++) {
                    int x = dx << 1, y = dy << 1, z = dz << 1;
                    in[0] = data[srcIndex(srcBits, x, y, z, srcBase)];
                    in[4] = data[srcIndex(srcBits, x + 1, y, z, srcBase)];
                    in[2] = data[srcIndex(srcBits, x, y + 1, z, srcBase)];
                    in[6] = data[srcIndex(srcBits, x + 1, y + 1, z, srcBase)];
                    in[1] = data[srcIndex(srcBits, x, y, z + 1, srcBase)];
                    in[5] = data[srcIndex(srcBits, x + 1, y, z + 1, srcBase)];
                    in[3] = data[srcIndex(srcBits, x, y + 1, z + 1, srcBase)];
                    in[7] = data[srcIndex(srcBits, x + 1, y + 1, z + 1, srcBase)];
                    data[srcIndex(dstBits, dx, dy, dz, dstBase)] = mip8(in, opacity, fallback);
                }
            }
        }
    }

    public static void referenceMipSection(long[] data, int[] opacity, int fallback) {
        mipLevel(data, 4, 0, 3, 4096, opacity, fallback);
        mipLevel(data, 3, 4096, 2, 4608, opacity, fallback);
        mipLevel(data, 2, 4608, 1, 4672, opacity, fallback);
        mipLevel(data, 1, 4672, 0, 4680, opacity, fallback);
    }
}
