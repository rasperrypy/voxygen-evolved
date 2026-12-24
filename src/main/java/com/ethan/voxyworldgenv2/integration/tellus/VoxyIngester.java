package com.ethan.voxyworldgenv2.integration.tellus;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Reflective, jar-compatible bridge to Voxy.
 *
 * Voxy stays an external mod loaded from its own jar. Only the stable 0.2.x
 * entry points are used: VoxelizedSection fields, WorldUpdater.insertUpdate
 * and the Mapper id/opacity methods. The method-handle call sites use
 * invokeExact so hot insertion paths avoid reflection boxing.
 */
public final class VoxyIngester {
    private static boolean initialized = false;
    private static boolean voxyPresent = false;

    // method handles (adapted to exact Object/int signatures)
    private static MethodHandle getInstanceHandle;       // ()Object
    private static MethodHandle getOrCreateWorldHandle;  // (Object,Object)Object
    private static MethodHandle worldIdOfHandle;         // (Object)Object
    private static MethodHandle getMapperHandle;         // (Object)Object
    private static MethodHandle getIdForBlockStateHandle; // (Object,Object)int
    private static MethodHandle getIdForBiomeHandle;     // (Object,Object)int
    private static MethodHandle getBlockStateOpacityHandle; // (Object,int)int
    private static MethodHandle createEmptySectionHandle; // ()Object
    private static MethodHandle setPositionHandle;       // (Object,int,int,int)Object
    private static MethodHandle insertUpdateHandle;      // (Object,Object)void

    // fields
    private static Field sectionDataField;
    private static Field sectionNonAirCountField;

    private static final Map<Object, Palette> PALETTES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private VoxyIngester() {}

    public static synchronized void initialize() {
        if (initialized) return;
        initialized = true;

        try {
            Class<?> voxyCommonClass = Class.forName("me.cortex.voxy.commonImpl.VoxyCommon");
            Class<?> worldIdentifierClass = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier");
            Class<?> voxyInstanceClass = Class.forName("me.cortex.voxy.commonImpl.VoxyInstance");
            Class<?> worldEngineClass = Class.forName("me.cortex.voxy.common.world.WorldEngine");
            Class<?> mapperClass = Class.forName("me.cortex.voxy.common.world.other.Mapper");
            Class<?> voxelizedSectionClass = Class.forName("me.cortex.voxy.common.voxelization.VoxelizedSection");
            Class<?> worldUpdaterClass = Class.forName("me.cortex.voxy.common.world.WorldUpdater");

            MethodHandles.Lookup lookup = MethodHandles.lookup();

            getInstanceHandle = lookup.unreflect(voxyCommonClass.getMethod("getInstance"))
                    .asType(MethodType.methodType(Object.class));
            getOrCreateWorldHandle = lookup.unreflect(
                            voxyInstanceClass.getMethod("getOrCreate", worldIdentifierClass))
                    .asType(MethodType.methodType(Object.class, Object.class, Object.class));
            worldIdOfHandle = lookup.unreflect(
                            worldIdentifierClass.getMethod("of", net.minecraft.world.level.Level.class))
                    .asType(MethodType.methodType(Object.class, Object.class));

            getMapperHandle = lookup.unreflect(worldEngineClass.getMethod("getMapper"))
                    .asType(MethodType.methodType(Object.class, Object.class));
            getIdForBlockStateHandle = lookup.unreflect(
                            mapperClass.getMethod("getIdForBlockState", BlockState.class))
                    .asType(MethodType.methodType(int.class, Object.class, Object.class));
            getIdForBiomeHandle = lookup.unreflect(
                            mapperClass.getMethod("getIdForBiome", Holder.class))
                    .asType(MethodType.methodType(int.class, Object.class, Object.class));
            getBlockStateOpacityHandle = lookup.unreflect(
                            mapperClass.getMethod("getBlockStateOpacity", int.class))
                    .asType(MethodType.methodType(int.class, Object.class, int.class));

            createEmptySectionHandle = lookup.unreflect(voxelizedSectionClass.getMethod("createEmpty"))
                    .asType(MethodType.methodType(Object.class));
            setPositionHandle = lookup.unreflect(
                            voxelizedSectionClass.getMethod("setPosition", int.class, int.class, int.class))
                    .asType(MethodType.methodType(Object.class, Object.class, int.class, int.class, int.class));

            insertUpdateHandle = lookup.unreflect(
                            worldUpdaterClass.getMethod("insertUpdate", worldEngineClass, voxelizedSectionClass))
                    .asType(MethodType.methodType(void.class, Object.class, Object.class));

            sectionDataField = voxelizedSectionClass.getDeclaredField("section");
            sectionDataField.setAccessible(true);
            sectionNonAirCountField = voxelizedSectionClass.getDeclaredField("lvl0NonAirCount");
            sectionNonAirCountField.setAccessible(true);

            voxyPresent = true;
            VoxyWorldGenV2.LOGGER.info("voxy ingester initialized successfully (jar-compatible exact handles, native mips)");
        } catch (Exception e) {
            VoxyWorldGenV2.LOGGER.warn("failed to initialize voxy ingester reflection: {}", e.getMessage());
            voxyPresent = false;
        }
    }

    public static boolean isAvailable() {
        if (!initialized) initialize();
        return voxyPresent;
    }

    public static Object getVoxyInstance() {
        if (!isAvailable()) return null;
        try {
            return (Object) getInstanceHandle.invokeExact();
        } catch (Throwable e) {
            return null;
        }
    }

    public static Object getWorldEngine(Object voxyInstance, net.minecraft.server.level.ServerLevel level) {
        if (!isAvailable() || voxyInstance == null || level == null) return null;
        try {
            Object worldId = (Object) worldIdOfHandle.invokeExact((Object) level);
            if (worldId == null) return null;
            return (Object) getOrCreateWorldHandle.invokeExact(voxyInstance, worldId);
        } catch (Throwable e) {
            return null;
        }
    }

    public static Object getMapper(Object worldEngine) {
        if (!isAvailable() || worldEngine == null) return null;
        try {
            return (Object) getMapperHandle.invokeExact(worldEngine);
        } catch (Throwable e) {
            return null;
        }
    }

    public static int getBlockId(Object mapper, BlockState state) {
        if (!isAvailable()) return 0;
        try {
            return (int) getIdForBlockStateHandle.invokeExact(mapper, (Object) state);
        } catch (Throwable e) {
            return 0;
        }
    }

    public static int getBlockId(Object mapper, net.minecraft.world.level.block.Block block) {
        return getBlockId(mapper, block.defaultBlockState());
    }

    public static int getBiomeId(Object mapper, Holder<Biome> biome) {
        if (!isAvailable()) return 0;
        try {
            return (int) getIdForBiomeHandle.invokeExact(mapper, (Object) biome);
        } catch (Throwable e) {
            return 0;
        }
    }

    public static long composeId(int blockId, int biomeId, int light) {
        if (blockId == 0) {
            return ((long) (light & 0xFF)) << 56;
        }
        return (((long) (light & 0xFF)) << 56)
                | (((long) (biomeId & 0x1FF)) << 47)
                | (((long) (blockId & 0xFFFFF)) << 27);
    }

    public static Object createEmptySection() {
        if (!isAvailable()) return null;
        try {
            return (Object) createEmptySectionHandle.invokeExact();
        } catch (Throwable e) {
            return null;
        }
    }

    public static void setPosition(Object section, int cx, int cy, int cz) {
        if (!isAvailable() || section == null) return;
        try {
            setPositionHandle.invokeExact(section, cx, cy, cz);
        } catch (Throwable e) {
            VoxyWorldGenV2.LOGGER.error("failed to set voxy section position", e);
        }
    }

    public static long[] getSectionData(Object section) {
        if (!isAvailable() || section == null) return null;
        try {
            return (long[]) sectionDataField.get(section);
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    public static void setNonAirCount(Object section, int count) {
        if (!isAvailable() || section == null) return;
        try {
            sectionNonAirCountField.setInt(section, count);
        } catch (IllegalAccessException ignored) {
        }
    }

    /** Insert an already-mipped section into Voxy via WorldUpdater.insertUpdate. */
    public static boolean insertUpdate(Object engine, Object section) {
        if (!isAvailable() || engine == null || section == null) return false;
        try {
            insertUpdateHandle.invokeExact(engine, section);
            return true;
        } catch (Throwable e) {
            VoxyWorldGenV2.LOGGER.error("failed to insert voxy section", e);
            return false;
        }
    }

    /**
     * Cached block-state id palette and biome id cache for one Voxy Mapper.
     * Building the palette once per world removes hundreds of reflective
     * getIdForBlockState calls per chunk.
     */
    public static Palette getPalette(Object mapper) {
        if (!isAvailable() || mapper == null) return null;
        Palette palette = PALETTES.get(mapper);
        if (palette != null) return palette;
        synchronized (PALETTES) {
            palette = PALETTES.get(mapper);
            if (palette == null) {
                palette = new Palette(mapper);
                PALETTES.put(mapper, palette);
            }
            return palette;
        }
    }

    public static final class Palette {
        public final int[] blockIds;
        public final int[] blockOpacities;
        private final Object mapper;
        private final Map<Holder<Biome>, Integer> biomeIds = new IdentityHashMap<>();

        private Palette(Object mapper) {
            this.mapper = mapper;
            BlockState[] states = createBlockStates();
            int[] ids = new int[states.length];
            int[] opacities = new int[states.length];
            for (int i = 0; i < states.length; i++) {
                ids[i] = getBlockId(mapper, states[i]);
            }
            // Keep the legacy water fallback when a Voxy mapper cannot map water.
            if (ids[TellusBlock.WATER] == 0) {
                ids[TellusBlock.WATER] = getBlockId(mapper, Blocks.ICE.defaultBlockState());
            }
            if (ids[TellusBlock.WATER] == 0) {
                ids[TellusBlock.WATER] = ids[TellusBlock.STONE];
            }
            for (int i = 0; i < ids.length; i++) {
                try {
                    opacities[i] = (int) getBlockStateOpacityHandle.invokeExact(mapper, ids[i]);
                } catch (Throwable e) {
                    opacities[i] = 0;
                }
            }
            this.blockIds = ids;
            this.blockOpacities = opacities;
        }

        public synchronized int getBiomeId(Holder<Biome> biome) {
            Integer cached = biomeIds.get(biome);
            if (cached != null) return cached;
            int id = VoxyIngester.getBiomeId(mapper, biome);
            biomeIds.put(biome, id);
            return id;
        }
    }

    /** Keep the fixed palette order in sync with native/voxygen_core/src/terrain.rs. */
    private static final class TellusBlock {
        static final int STONE = 0;
        static final int DEEPSLATE = 1;
        static final int WATER = 2;
    }

    private static BlockState[] createBlockStates() {
        BlockState tallGrassLower = Blocks.TALL_GRASS.defaultBlockState()
                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
        BlockState tallGrassUpper = Blocks.TALL_GRASS.defaultBlockState()
                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
        BlockState tallSeagrassLower = Blocks.TALL_SEAGRASS.defaultBlockState()
                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.LOWER);
        BlockState tallSeagrassUpper = Blocks.TALL_SEAGRASS.defaultBlockState()
                .setValue(DoublePlantBlock.HALF, DoubleBlockHalf.UPPER);
        return new BlockState[] {
                Blocks.STONE.defaultBlockState(),             // 0
                Blocks.DEEPSLATE.defaultBlockState(),         // 1
                Blocks.WATER.defaultBlockState(),             // 2
                Blocks.GRASS_BLOCK.defaultBlockState(),       // 3
                Blocks.DIRT.defaultBlockState(),              // 4
                Blocks.GRAVEL.defaultBlockState(),            // 5
                Blocks.CLAY.defaultBlockState(),              // 6
                Blocks.SAND.defaultBlockState(),              // 7
                Blocks.SANDSTONE.defaultBlockState(),         // 8
                Blocks.RED_SAND.defaultBlockState(),          // 9
                Blocks.TERRACOTTA.defaultBlockState(),        // 10
                Blocks.MUD.defaultBlockState(),               // 11
                Blocks.SNOW_BLOCK.defaultBlockState(),        // 12
                Blocks.SHORT_GRASS.defaultBlockState(),       // 13
                tallGrassLower,                               // 14
                tallGrassUpper,                               // 15
                Blocks.SEAGRASS.defaultBlockState(),          // 16
                tallSeagrassLower,                            // 17
                tallSeagrassUpper,                            // 18
                Blocks.OAK_LOG.defaultBlockState(),           // 19
                Blocks.OAK_LEAVES.defaultBlockState(),        // 20
                Blocks.BIRCH_LOG.defaultBlockState(),         // 21
                Blocks.BIRCH_LEAVES.defaultBlockState(),      // 22
                Blocks.SPRUCE_LOG.defaultBlockState(),        // 23
                Blocks.SPRUCE_LEAVES.defaultBlockState(),     // 24
                Blocks.DARK_OAK_LOG.defaultBlockState(),      // 25
                Blocks.DARK_OAK_LEAVES.defaultBlockState(),   // 26
                Blocks.JUNGLE_LOG.defaultBlockState(),        // 27
                Blocks.JUNGLE_LEAVES.defaultBlockState()      // 28
        };
    }
}
