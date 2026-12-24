package com.ethan.voxyworldgenv2.integration;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;
import net.minecraft.world.level.chunk.LevelChunk;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Jar-compatible reflective access to Voxy's chunk ingestion path.
 * Voxy remains an external dependency; no Voxy classes are shaded or forked.
 */
public final class VoxyIntegration {
    private static boolean initialized = false;
    private static boolean enabled = false;
    private static boolean rawIngestAvailable = false;
    private static boolean ingestReturnsBoolean = false;
    private static MethodHandle ingestHandle;        // (Object)void or (Object)boolean
    private static MethodHandle voxyCommonInstanceHandle; // ()Object
    private static MethodHandle rawIngestHandle;     // (Object,Object,int,int,int,Object,Object)void
    private static MethodHandle worldIdentifierOfHandle; // (Object)Object
    private static MethodHandle voxyRenderingHandle; // either (Object)boolean with config instance, or ()boolean static
    private static MethodHandle voxyConfigInstanceHandle; // ()Object or null

    private VoxyIntegration() {}

    private static synchronized void initialize() {
        if (initialized) return;
        initialized = true;

        try {
            Class<?> ingestServiceClass = Class.forName("me.cortex.voxy.common.world.service.VoxelIngestService");
            Class<?> worldIdentifierClass = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier");
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            // 1. Main chunk ingestion method (static tryAutoIngestChunk in Voxy 0.2.x).
            String[] commonMethods = {"ingestChunk", "tryAutoIngestChunk", "enqueueIngest", "ingest"};
            Method targetMethod = null;
            for (String methodName : commonMethods) {
                try {
                    targetMethod = ingestServiceClass.getMethod(methodName, LevelChunk.class);
                    if (targetMethod != null) break;
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (targetMethod != null) {
                if (targetMethod.getReturnType() == boolean.class) {
                    ingestHandle = lookup.unreflect(targetMethod)
                            .asType(MethodType.methodType(boolean.class, Object.class));
                    ingestReturnsBoolean = true;
                } else {
                    ingestHandle = lookup.unreflect(targetMethod)
                            .asType(MethodType.methodType(void.class, Object.class));
                }
                enabled = true;
            }

            // 1b. VoxyCommon.getInstance() tells whether a live Voxy instance exists in this JVM
            // (integrated server in singleplayer = yes, dedicated server without client = no).
            try {
                Class<?> voxyCommonClass = Class.forName("me.cortex.voxy.commonImpl.VoxyCommon");
                Method getInstance = voxyCommonClass.getMethod("getInstance");
                if (Modifier.isStatic(getInstance.getModifiers())) {
                    voxyCommonInstanceHandle = lookup.unreflect(getInstance)
                            .asType(MethodType.methodType(Object.class));
                }
            } catch (Exception ignored) {
            }

            // 2. Raw section ingestion: rawIngest(WorldIdentifier, LevelChunkSection, x, y, z, bl, sl).
            try {
                Method rawIngest = ingestServiceClass.getMethod("rawIngest",
                        worldIdentifierClass,
                        net.minecraft.world.level.chunk.LevelChunkSection.class,
                        int.class, int.class, int.class,
                        net.minecraft.world.level.chunk.DataLayer.class,
                        net.minecraft.world.level.chunk.DataLayer.class);
                rawIngestHandle = lookup.unreflect(rawIngest)
                        .asType(MethodType.methodType(void.class,
                                Object.class, Object.class, int.class, int.class, int.class,
                                Object.class, Object.class));
                rawIngestAvailable = true;
            } catch (NoSuchMethodException ignored) {
            }

            // 3. WorldIdentifier.of(Level).
            try {
                Method ofMethod = worldIdentifierClass.getMethod("of", net.minecraft.world.level.Level.class);
                worldIdentifierOfHandle = lookup.unreflect(ofMethod)
                        .asType(MethodType.methodType(Object.class, Object.class));
            } catch (NoSuchMethodException ignored) {
            }

            // 4. Voxy enabled / rendering state. Voxy 0.2.16 exposes
            // VoxyConfig.CONFIG and isRenderingEnabled(); field-based fallbacks
            // keep compatibility with earlier jars.
            try {
                Class<?> voxyConfigClass = Class.forName("me.cortex.voxy.client.config.VoxyConfig");
                Object configInstance = null;
                try {
                    Field configField = voxyConfigClass.getDeclaredField("CONFIG");
                    configField.setAccessible(true);
                    voxyConfigInstanceHandle = lookup.unreflectGetter(configField)
                            .asType(MethodType.methodType(Object.class));
                    if (Modifier.isStatic(configField.getModifiers())) {
                        configInstance = configField.get(null);
                    }
                } catch (Exception ignored) {
                }

                for (String methodName : new String[] {"isRenderingEnabled", "isEnabled"}) {
                    try {
                        Method m = voxyConfigClass.getMethod(methodName);
                        if (Modifier.isStatic(m.getModifiers())) {
                            voxyRenderingHandle = lookup.unreflect(m)
                                    .asType(MethodType.methodType(boolean.class));
                        } else {
                            voxyRenderingHandle = lookup.unreflect(m)
                                    .asType(MethodType.methodType(boolean.class, Object.class));
                        }
                        break;
                    } catch (NoSuchMethodException ignored) {
                    }
                }
                if (voxyRenderingHandle == null) {
                    try {
                        Field enabledField = voxyConfigClass.getDeclaredField("enabled");
                        enabledField.setAccessible(true);
                        MethodHandle getter = lookup.unreflectGetter(enabledField);
                        if (Modifier.isStatic(enabledField.getModifiers())) {
                            voxyRenderingHandle = getter.asType(MethodType.methodType(boolean.class));
                        } else {
                            voxyRenderingHandle = getter.asType(MethodType.methodType(boolean.class, Object.class));
                            if (configInstance == null && voxyConfigInstanceHandle == null) {
                                // No way to get the instance; assume enabled.
                                voxyRenderingHandle = null;
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            } catch (ClassNotFoundException ignored) {
                try {
                    Class<?> voxyClientClass = Class.forName("me.cortex.voxy.client.VoxyClient");
                    Method isEnabledMethod = voxyClientClass.getMethod("isEnabled");
                    if (Modifier.isStatic(isEnabledMethod.getModifiers())) {
                        voxyRenderingHandle = lookup.unreflect(isEnabledMethod)
                                .asType(MethodType.methodType(boolean.class));
                    }
                } catch (Exception ignored2) {
                }
            }

            VoxyWorldGenV2.LOGGER.info("voxy integration initialized (enabled: {}, raw: {}, renderingState: {})",
                    enabled, rawIngestAvailable, voxyRenderingHandle != null);
        } catch (ClassNotFoundException e) {
            VoxyWorldGenV2.LOGGER.info("voxy not present, integration disabled");
            enabled = false;
        } catch (Exception e) {
            VoxyWorldGenV2.LOGGER.error("failed to initialize voxy integration", e);
            enabled = false;
        }
    }

    /**
     * Enqueues a vanilla-generated chunk into Voxy's background ingest service.
     * @return true when Voxy accepted the chunk (so local singleplayer does not need a loopback packet).
     */
    public static boolean ingestChunk(LevelChunk chunk) {
        if (!initialized) initialize();
        if (!enabled || ingestHandle == null) return false;
        try {
            if (ingestReturnsBoolean) {
                return (boolean) ingestHandle.invokeExact((Object) chunk);
            }
            ingestHandle.invokeExact((Object) chunk);
            return true;
        } catch (Throwable e) {
            VoxyWorldGenV2.LOGGER.error("failed to ingest chunk", e);
            return false;
        }
    }

    /** True when this JVM hosts a live Voxy instance (singleplayer integrated server). */
    public static boolean isLocalIngestAvailable() {
        if (!initialized) initialize();
        if (!enabled || voxyCommonInstanceHandle == null) return false;
        try {
            return voxyCommonInstanceHandle.invokeExact() != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void rawIngest(LevelChunk chunk, net.minecraft.world.level.chunk.DataLayer skyLight) {
        if (!initialized) initialize();
        if (!rawIngestAvailable || worldIdentifierOfHandle == null) return;
        try {
            Object worldId = (Object) worldIdentifierOfHandle.invokeExact((Object) chunk.getLevel());
            if (worldId == null) return;
            net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
            int cx = chunk.getPos().x;
            int cz = chunk.getPos().z;
            int minY = chunk.getMinSectionY();
            for (int i = 0; i < sections.length; i++) {
                net.minecraft.world.level.chunk.LevelChunkSection section = sections[i];
                if (section == null || section.hasOnlyAir()) continue;
                rawIngestHandle.invokeExact(worldId, (Object) section, cx, minY + i, cz, null, (Object) skyLight);
            }
        } catch (Throwable e) {
            VoxyWorldGenV2.LOGGER.error("failed to raw ingest chunk", e);
        }
    }

    public static void rawIngest(net.minecraft.world.level.Level level,
                                 net.minecraft.world.level.chunk.LevelChunkSection section,
                                 int cx, int cy, int cz,
                                 net.minecraft.world.level.chunk.DataLayer blockLight,
                                 net.minecraft.world.level.chunk.DataLayer skyLight) {
        if (!initialized) initialize();
        if (!rawIngestAvailable || worldIdentifierOfHandle == null) return;
        try {
            Object worldId = (Object) worldIdentifierOfHandle.invokeExact((Object) level);
            if (worldId == null) return;
            rawIngestHandle.invokeExact(worldId, (Object) section, cx, cy, cz,
                    (Object) blockLight, (Object) skyLight);
        } catch (Throwable e) {
            VoxyWorldGenV2.LOGGER.error("failed to raw ingest section", e);
        }
    }

    public static void rawIngest(net.minecraft.world.level.Level level,
                                 net.minecraft.world.level.chunk.LevelChunkSection section,
                                 int cx, int cy, int cz,
                                 net.minecraft.world.level.chunk.DataLayer skyLight) {
        rawIngest(level, section, cx, cy, cz, null, skyLight);
    }

    public static boolean isVoxyAvailable() {
        if (!initialized) initialize();
        return enabled;
    }

    public static boolean isVoxyRenderingEnabled() {
        if (!initialized) initialize();
        if (!enabled) return true; // Voxy not present, don't suppress generation
        if (voxyRenderingHandle == null) return true;
        try {
            if (voxyConfigInstanceHandle != null && voxyRenderingHandle.type().parameterCount() == 1) {
                Object config = (Object) voxyConfigInstanceHandle.invokeExact();
                if (config == null) return true;
                return (boolean) voxyRenderingHandle.invokeExact(config);
            }
            if (voxyRenderingHandle.type().parameterCount() == 0) {
                return (boolean) voxyRenderingHandle.invokeExact();
            }
            // Non-static field without an instance getter: cannot determine, assume enabled.
            return true;
        } catch (Throwable ignored) {
            return true;
        }
    }
}
