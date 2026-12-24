package com.ethan.voxyworldgenv2.nativebridge;

import com.ethan.voxyworldgenv2.VoxyWorldGenV2;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Loads the Voxygen Evolved native core from the mod jar and exposes the chunk
 * builder entry point. The native core writes directly into Voxy-compatible
 * section arrays; Voxy itself is still loaded from its own jar.
 */
public final class RustChunkBridge {
    public static final int NATIVE_ABI_VERSION = 1;
    public static final int BLOCK_COUNT = 29;

    private static final boolean AVAILABLE;
    private static final String STATUS;

    static {
        boolean loaded = false;
        String status = "native core not loaded";
        try {
            String platform = detectPlatform();
            String libName = libraryName();
            String resource = "/native/" + platform + "/" + libName;

            Path extracted = null;
            try (InputStream in = RustChunkBridge.class.getResourceAsStream(resource)) {
                if (in != null) {
                    Path dir = Files.createTempDirectory("voxygen-evolved-native-");
                    extracted = dir.resolve(libName);
                    Files.copy(in, extracted, StandardCopyOption.REPLACE_EXISTING);
                    extracted.toFile().deleteOnExit();
                    dir.toFile().deleteOnExit();
                }
            }

            if (extracted == null) {
                // Gradle sets this property for tests/benchmarks so an already
                // built library can be loaded even when resources are skipped.
                String testDir = System.getProperty("voxygen.test.native.dir");
                if (testDir != null && !testDir.isEmpty()) {
                    Path testPath = Paths.get(testDir, libName);
                    if (Files.isRegularFile(testPath)) {
                        extracted = testPath.toAbsolutePath();
                    }
                }
            }

            if (extracted == null) {
                Path devPath = Paths.get("native", "voxygen_core", "target", "release", libName);
                if (Files.isRegularFile(devPath)) {
                    extracted = devPath.toAbsolutePath();
                }
            }

            if (extracted == null) {
                status = "no native binary for " + platform + " (" + resource + " missing)";
            } else {
                System.load(extracted.toAbsolutePath().toString());
                int abi = nativeAbiVersion();
                if (abi == NATIVE_ABI_VERSION) {
                    loaded = true;
                    status = "rust native core " + platform + " (abi " + abi + ")";
                } else {
                    status = "native ABI mismatch: jar=" + NATIVE_ABI_VERSION + " dll=" + abi;
                }
            }
        } catch (Throwable t) {
            status = "native load failed: " + t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        AVAILABLE = loaded;
        STATUS = status;
        if (loaded) {
            VoxyWorldGenV2.LOGGER.info("Voxygen Evolved: {} loaded", status);
        } else {
            VoxyWorldGenV2.LOGGER.warn("Voxygen Evolved: {} (Tellus fast path disabled, vanilla path remains available)", status);
        }
    }

    private RustChunkBridge() {}

    private static String detectPlatform() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();
        String archPart;
        if (arch.equals("amd64") || arch.equals("x86_64") || arch.equals("x64")) {
            archPart = "x64";
        } else if (arch.equals("aarch64") || arch.equals("arm64")) {
            archPart = "arm64";
        } else {
            archPart = arch.replaceAll("[^a-z0-9]", "");
        }
        if (os.contains("win")) return "windows-" + archPart;
        if (os.contains("mac") || os.contains("darwin")) return "macos-" + archPart;
        if (os.contains("linux")) return "linux-" + archPart;
        return os.replaceAll("[^a-z0-9]", "") + "-" + archPart;
    }

    private static String libraryName() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) return "voxygen_core.dll";
        if (os.contains("mac") || os.contains("darwin")) return "libvoxygen_core.dylib";
        return "libvoxygen_core.so";
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static String getStatus() {
        return STATUS;
    }

    /**
     * Builds one chunk into the supplied reusable Voxy section arrays.
     *
     * @return number of filled sections, or -1 on failure
     */
    public static int buildChunk(
            int minX,
            int minZ,
            int minSectionY,
            int sectionCount,
            long posLong,
            int[] heights,
            byte[] cover,
            byte[] slopes,
            byte[] hasWater,
            int[] waterHeads,
            int[] colBiomeSlot,
            int[] biomeVoxyIds,
            int[] biomeFlags,
            int[] blockIds,
            int[] blockOpacities,
            int treeCount,
            int[] treeX,
            int[] treeY,
            int[] treeZ,
            int[] treeBiomeSlot,
            long[] treeSeeds,
            long[][] outSections,
            int[] outNonAir,
            byte[] outFilled
    ) {
        if (!AVAILABLE) return -1;
        return nativeBuildChunk(
                minX, minZ, minSectionY, sectionCount, posLong,
                heights, cover, slopes, hasWater, waterHeads,
                colBiomeSlot, biomeVoxyIds, biomeFlags,
                blockIds, blockOpacities,
                treeCount, treeX, treeY, treeZ, treeBiomeSlot, treeSeeds,
                outSections, outNonAir, outFilled
        );
    }

    private static native int nativeAbiVersion();

    private static native int nativeBuildChunk(
            int minX,
            int minZ,
            int minSectionY,
            int sectionCount,
            long posLong,
            int[] heights,
            byte[] cover,
            byte[] slopes,
            byte[] hasWater,
            int[] waterHeads,
            int[] colBiomeSlot,
            int[] biomeVoxyIds,
            int[] biomeFlags,
            int[] blockIds,
            int[] blockOpacities,
            int treeCount,
            int[] treeX,
            int[] treeY,
            int[] treeZ,
            int[] treeBiomeSlot,
            long[] treeSeeds,
            long[][] outSections,
            int[] outNonAir,
            byte[] outFilled
    );
}
