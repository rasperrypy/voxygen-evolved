

<h1 align="center">Voxygen Evolved</h1>

<img width="96" height="96" alt="logo" src="https://github.com/user-attachments/assets/39adc72a-39a8-41fc-9b7a-c9f476dbb3f5" />
<p align="center">
  <img src="src/main/resources/logo.png" width="132" alt="Voxygen Evolved logo">
</p>

<p align="center">
  <strong>Optimized vanilla and Rust-accelerated background chunk generation for Voxy.</strong><br>
  Drop-in compatible with the official Voxy jar and existing Voxy World Gen V2 configurations.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Minecraft-1.21.6--1.21.11-3C8527?style=flat-square" alt="Minecraft 1.21.6 to 1.21.11">
  <img src="https://img.shields.io/badge/Fabric-0.16%2B-DBB766?style=flat-square" alt="Fabric Loader 0.16 or newer">
  <img src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square" alt="Java 21">
  <img src="https://img.shields.io/badge/Core-Rust-DEA584?style=flat-square" alt="Rust native core">
  <img src="https://img.shields.io/badge/Version-3.1.0-2563EB?style=flat-square" alt="Version 3.1.0">
  <img src="https://img.shields.io/badge/License-CUSTOM-6B7280?style=flat-square" alt="Custom license">
</p>

> **Based on [Voxy World Gen V2](https://github.com/iSeeEthan/voxy_worldgen_v2) by iSeeEthan.** Voxygen Evolved is an evolution based on that project. The original `mod_id` (`voxyworldgenv2`), config path (`config/voxyworldgenv2.json`) and network channel ids are kept for drop-in compatibility, and the original **CUSTOM** license applies (see [License](#license); its derivative-work and redistribution terms require the copyright holder's permission where applicable).

---

## Overview

**Voxygen Evolved** generates chunks in the background and ingests them directly into Voxy. It has two paths:

- **Vanilla worlds (3.1.0 focus):** Minecraft's own vanilla generator and server ticket system still produce every chunk. Version 3.1.0 removes overhead around that pipeline: no LOD serialization for clients that cannot receive it, no singleplayer loopback duplication, no duplicate catch-up sync, fixed in-flight batch accounting, and less per-section allocation.
- **Tellus worlds (Rust fast path):** for [Tellus](https://modrinth.com/mod/tellus) worlds, Java handles Tellus sampling and Rust builds finished Voxy sections and mip levels at native speed.

The mod does **not** fork, copy or shade Voxy. The official Voxy jar stays an external mod; Voxygen Evolved calls its `WorldUpdater.insertUpdate`, `VoxelizedSection`, `Mapper` and ingest service APIs through reflection.

> **Status:** Voxygen Evolved 3.1.0 targets Minecraft 1.21.6–1.21.11. The vanilla path was benchmarked on a real headless Minecraft 1.21.11 Fabric server (see [Benchmark](#benchmark)). The Rust builder and Tellus sampler are covered by offline parity and stub tests. A live Tellus + Voxy session and a GUI client session (singleplayer loopback skip, client palette cache) were not run in this workspace. See [Scope and limitations](#scope-and-limitations).

## Highlights

- **Vanilla path optimizations (3.1.0):**
  - **Recipient-first LOD delivery:** `ServerPlayNetworking.canSend(player, LODDataPayload.TYPE)` is checked before a chunk is serialized. Unmodded clients receive no LOD packets, and no CPU is spent building them.
  - **Singleplayer loopback skip (generation/sync broadcasts):** when the integrated server's direct `VoxyIntegration.ingestChunk` succeeds, the local player is marked synced and background generation/sync broadcasts send no loopback packet, client decode or duplicate Voxy ingest. If Voxy does not accept the chunk, the network path remains the fallback. The `onChunkLoad` refresh path for loaded chunks (issues #40/#50) is unchanged.
  - **No duplicate catch-up sync:** chunks sent by `broadcastLODData` are marked synced, so the worker's sync pass does not send them a second time.
  - **Correct in-flight accounting:** chunks pending in a partially dispatched 4×4 batch stay pending until their vanilla generation future completes (3.0.0 marked them completed/skipped too early), and skipped chunks no longer inflate the F3 rate.
  - **Less worker and allocation overhead:** the worker blocks on the semaphore for up to 500 ms instead of polling every 50 ms; LOD serialization uses one reusable scratch buffer per chunk and skips empty light layers; the client caches its `PalettedContainerFactory` per `RegistryAccess`.
  - **Measured on a real 1.21.11 Fabric server:** **43.43 chunks/s vs 29.79 for 3.0.0** (median of 3 runs, 35 s each, same seed/template world, unmodded bot) = **1.46× (+45.8%)**.
- **Rust native core** (`native/voxygen_core`, loaded with JNI): surface rules, procedural tree geometry, vegetation, props, water column fill, 16³ section packing and all four Voxy mip levels.
- **Exact block-for-block parity**: the Rust core reproduces `java.util.Random` (48-bit LCG), the legacy feature/tree code and Voxy's Mipper rules. The parity test compares every section `long`, mip level and non-air count against the legacy Java builder (48 fixtures).
- **Leaner Tellus sampling**: method handles are resolved once and called with `invokeExact`, one 24×24 cover grid is shared per chunk, heights are memoized lazily, and slope checks stop early once a column is known to be stony.
- **Reusable Voxy data**: section arrays and a cached 29-block Voxy palette are reused per worker/world; the Rust core writes directly into the section arrays consumed by Voxy.
- **More parallelism**: the Tellus pool uses up to 32 workers (all cores minus one) instead of half the cores.
- **Safe fallback**: vanilla worlds, or a missing native library for the current platform, use Minecraft's normal generator/ticket path. No Java reimplementation of the builder is used as a fallback.
- **Clear branding**: user-facing name, config title, F3 overlay, logs, archive name and `fabric.mod.json` say **Voxygen Evolved**, while technical ids remain stable for existing installs.

## Benchmark

![Voxygen Evolved 3.1.0 vanilla benchmark table](docs/benchmark-comparison.png)

Measured on the same 12-core Windows machine on December 24, 2026. Full protocol, raw runs and reproduction steps: **[docs/benchmark-results.md](docs/benchmark-results.md)**. The image is generated by [`scripts/generate_benchmark_chart.py`](scripts/generate_benchmark_chart.py).

### Vanilla path — real Minecraft 1.21.11 Fabric server

Fabric 1.21.11 server (Loader 0.18.3, Fabric API 0.141.1, Java 21), **no Tellus, no Voxy, no Rust worldgen installed**, fresh copy of one pre-generated template world (seed `424242`, view/sim distance 4) per run. An unmodded Mineflayer 4.39.1 bot joins at spawn; generation runs for 35 s; throughput is the number of completed chunks Voxygen persisted in `voxy_gen_*.bin`. Three runs per version, sequential, idle host:

| Metric | Voxygen Evolved 3.0.0 (before) | Voxygen Evolved 3.1.0 (after) |
|---|---:|---:|
| Default active tasks | 20 | 20 (48 tested → 40.68 median, not adopted) |
| Generation throughput (median) | **29.79 chunks/s** (29.05–31.77) | **43.43 chunks/s** (41.60–43.88) |
| Median chunks per 35 s run | 1,043 | 1,520 |
| Speedup (ratio of medians) | — | **1.46× (+45.8%)** |
| LOD data sent to an unmodded bot | ~5,000–5,600 packets · 127–142 MB per run | **0 packets · 0 MB** |
| Modded-channel bot, radius-10 test* | 2,766 packets · 68.6 MB | **1,710 packets · 36.7 MB (−38% packets, −46% bytes)** |

\* Separate 20 s radius-10 test where the bot announces `voxyworldgenv2:lod_data`; both runs completed 464 chunks. Packet/byte figures are the bot's last 5 s counter log at 20 s (approximate). Values vary with host load (3.1.0 exploratory runs at 20 active tasks ranged 35.7–48.0 chunks/s); every canonical 3.1.0 run was faster than every canonical 3.0.0 run.

The singleplayer generation/sync loopback skip and cached client palette factory are not included in these dedicated-server numbers and were not exercised in a GUI session.

### Tellus offline pipeline and VoxyGen reference

The Tellus Rust path is unchanged in 3.1.0. These older 3.0.0 numbers use different inputs and are **not** comparable to the vanilla server numbers:

| Metric | VoxyGen 3.0.0 (Minecraft 26.3, real world) | Voxygen Evolved (Tellus path, offline) |
|---|---:|---:|
| Headline throughput (median) | 123.4 chunks/s (3 runs 103.6–139.6; 6,400 chunks, 10 threads, ACCURATE light) | 60,594 chunks/s (3 runs 42,332–61,203; 11 workers, synthetic Tellus stubs) |
| Alternate mode | 230.3 chunks/s (SIMPLE light) | — |
| Single-core pipeline | not measured separately | 9,615 chunks/s (0.104 ms/chunk) |
| Voxy build stage | 5.47 ms CPU/chunk (LodBuilder + 3×3 light); ~0.016 ms CPU/chunk in SIMPLE | 0.071 ms/chunk (Rust builder, 1 core) |
| vs legacy Java | — | 7.9× parallel throughput; 7.2–7.5× single-core builder |

The raw ratio `60,594 / 123.4 ≈ 491×` compares a real Minecraft pipeline against a simulated Tellus pipeline and is **not** an in-game speedup. VoxyGen includes Minecraft worldgen, `LodBuilder` and a light solver on real chunks; the Tellus benchmark stops before biome sampling, tree-candidate sampling and Voxy insertion. Full tables are in [docs/benchmark-results.md](docs/benchmark-results.md).

## Architecture

```text
VANILLA WORLDS (Minecraft 1.21.11)
  server tickets (ChunkGenerationManager worker)
        │
        ▼
  Minecraft vanilla generator ──► LevelChunk
        │
        ├─ VoxyIntegration.ingestChunk ──► Voxy ingest service (when Voxy is present)
        │
        └─ NetworkHandler.broadcastLODData
                 │  recipients filtered first (canSend); local singleplayer skipped
                 │  when direct Voxy ingest accepted the chunk
                 ▼
           clients that announced voxyworldgenv2:lod_data

TELLUS WORLDS (Rust fast path)
  Tellus data + Minecraft biome sources
        │  Java: sampling, biome flags, tree candidates, shoreline pass
        ▼
  JNI bridge (RustChunkBridge)
        │  Rust: surface rules, trees, vegetation, props, water, sections, 4 mips
        ▼
  Official Voxy jar (external)  ←  WorldUpdater.insertUpdate
```

- **Vanilla worlds:** Minecraft's normal generator and ticket system produce chunks. Voxygen Evolved keeps up to `maxActiveTasks` (default 20) full chunks in flight, ingests finished chunks into Voxy's background service when Voxy is present, and streams LOD data only to clients that can receive it. Rust does not replace vanilla world generation.
- **Tellus worlds (fast path):** used when Tellus, Voxy and a matching native binary are all available. Java handles Tellus API calls, biome sampling/classification, tree-candidate selection and the shoreline height pass. Rust builds completed Voxy sections and mips; Java inserts them through the unmodified Voxy jar.
- **Missing native binary:** the Tellus fast path is disabled and Minecraft's normal generator is used. `-PskipNative` produces this build.

## Requirements

| Component | Requirement | Notes |
|---|---|---|
| Minecraft | 1.21.6 – 1.21.11 | Built and benchmarked against 1.21.11 |
| Fabric Loader | >= 0.16.0 | Fabric API required |
| Java | 21 | Runtime and build |
| Fabric API | matching Minecraft version | Required |
| Cloth Config | >= 15.0.127 | Optional; config screen integration |
| Mod Menu | 11.0.1 | Optional; adds the Mod Menu config entry |
| Voxy | official external jar | Optional at runtime; not bundled or shaded |
| Tellus | optional | Enables the Rust fast path for Tellus worlds |
| Rust toolchain | stable, with `cargo` | Only needed when building from source |

On Windows, `native/voxygen_core/.cargo/config.toml` links with `rust-lld`, so a full MSVC linker installation is not required.

## Installation

1. Install Fabric Loader for a supported Minecraft version and put Fabric API in your `mods` folder.
2. Add the official **Voxy** jar (and optionally **Tellus**, **Cloth Config** and **Mod Menu**) to the same `mods` folder.
3. Download or build `voxygen-evolved-1.21.11-3.1.0.jar` and place it in `mods`.
4. Start the game. The F3 overlay shows `[Voxygen Evolved]` and, when loaded, the Rust native status and average Tellus build time per chunk.

Existing Voxy World Gen V2 installs can keep their config: Voxygen Evolved reads `config/voxyworldgenv2.json`.

> Release jars must come from the official project listing. The original CUSTOM license does not allow bundling or mirroring the compiled jar. See [License](#license).

## Configuration

- **Config file:** `config/voxyworldgenv2.json` (kept for drop-in compatibility with Voxy World Gen V2).
- **`maxActiveTasks`:** default **20** full chunks in flight. A 48-task variant was tested on a 12-core host and did not improve median throughput (40.68 vs 43.43 chunks/s), so 3.1.0 keeps 20. Lower it if your server needs more tick headroom.
- **`generationRadius`:** background radius in chunks around each player (default 128).
- **In-game screen:** Cloth Config / Mod Menu entry titled **Voxygen Evolved Config**.
- **F3 overlay:** generation statistics, native core status (`rust (x.x ms/chunk, N)` or fallback status).
- **Tellus fast path:** automatic on Tellus worlds when Tellus, Voxy and the native library are present; no extra config is required.

## Building from Source

Requirements: **JDK 21** and a **Rust toolchain** (`cargo`, `rustc`). The Gradle build compiles the native crate with `cargo build --release --locked` and packs the current platform's library under `native/<platform>/` inside the mod jar.

```bash
git clone https://github.com/rasperrypy/voxygen-evolved.git
cd voxygen-evolved
./gradlew clean build
```

Output: `build/libs/voxygen-evolved-1.21.11-3.1.0.jar`

Useful Gradle commands and flags:

| Command | Purpose |
|---|---|
| `./gradlew test` | Rust/Java block parity (48 fixtures), Tellus sampler parity against the legacy sampler, and exact-handle stub checks; the native parity test is skipped with `-PskipNative` |
| `./gradlew benchmark` | Legacy Java builder vs Rust builder on one thread |
| `./gradlew benchmarkFull` | Sampler + builder with synthetic Tellus stubs (single-thread and 11-worker throughput) |
| `./gradlew build -PskipNative` | Build without Cargo; no native binary is packaged and native-dependent tests are skipped |
| `cd native/voxygen_core && cargo test --release` | Native unit tests: Java RNG vectors, RNG jump-ahead, mip selection/light averaging, Voxy id packing |
| `python3 scripts/generate_benchmark_chart.py` | Regenerates `docs/benchmark-comparison.png`; requires Python 3 with Pillow (Windows: `py -3`) |

Native platforms supported by the packaging layout: `windows-x64`, `linux-x64`, `linux-arm64`, `macos-x64`, `macos-arm64`. A normal build packages only the host platform; build on each target OS/architecture to ship additional binaries under `native/<platform>/`.

## Project Structure

```text
native/voxygen_core/            Rust core library (rng, mip, terrain, JNI entry point)
src/main/java/.../nativebridge/ JNI loader and typed buildChunk wrapper
src/main/java/.../tellus/       Tellus sampler, Voxy ingestor, generation hub
src/main/java/.../integration/  Vanilla-path Voxy ingestion
src/main/java/.../network/      LOD payloads, recipient gating, client decode cache
src/main/java/.../core/         Config, chunk manager, player tracker
src/main/java/.../client/       F3 debug overlay and client hooks
src/test/java/...               Parity tests, Tellus stubs, benchmarks
docs/                           Benchmark table, protocol and raw results
scripts/                        Benchmark chart generator
```

## Scope and Limitations

- **Vanilla benchmark is real-server but headless.** It was run on a Fabric 1.21.11 dedicated server with an unmodded bot; no Voxy or Tellus jar was installed. It does not cover Voxy ingestion, Voxy rendering or client FPS.
- **Not live-tested in a GUI client:** the singleplayer generation/sync loopback skip (the `onChunkLoad` refresh path still sends loaded chunks) and cached `PalettedContainerFactory` are implemented and compile, but were not exercised in a real singleplayer/multiplayer client session here. Test them in game before relying on them.
- **No live Tellus + Voxy test was run here.** The reflection bridge was checked against Voxy 0.2.x signatures (`WorldUpdater.insertUpdate`, `VoxelizedSection`, `Mapper`, `VoxelIngestService`), and the Tellus sampler was checked against stubs shaped like Tellus 0.8.x.
- **Tellus benchmark numbers are offline.** `benchmarkFull` uses cheap synthetic Tellus stubs and stops before biome sampling, tree-candidate sampling, Voxy insertion and real tile I/O; its large gain comes from replacing the Java chunk builder with Rust.
- **VoxyGen is not a like-for-like baseline.** The VoxyGen jar targets Minecraft 26.3 / Java 25 and runs real Minecraft worldgen, while Voxygen Evolved targets Minecraft 1.21.11 / Java 21 and was measured on simulated Tellus data in that comparison.
- **Vanilla generation is not replaced.** The vanilla path still uses Minecraft's generator and tickets; the 3.1.0 gains come from orchestration and network overhead, not from a new worldgen.
- **One native binary per build.** Only the host platform is packaged by default.
- **License:** CUSTOM, inherited from Voxy World Gen V2 — see [LICENSE](LICENSE). Redistribution and derivative-work terms apply; publishing or distributing a modified build requires permission from the copyright holder where the license requires it.

## Credits

- **Base project:** [Voxy World Gen V2](https://github.com/iSeeEthan/voxy_worldgen_v2) by [iSeeEthan](https://github.com/iSeeEthan). Voxygen Evolved is based on this repository.
- [Voxy](https://modrinth.com/mod/voxy) by Cortex — external rendering/storage mod, used through its public API via reflection.
- [Tellus](https://modrinth.com/mod/tellus) — optional terrain source for the Rust fast path.
- Fabric, Fabric API, Cloth Config, Mod Menu, Mineflayer (benchmark bot).

Voxygen Evolved is not affiliated with or endorsed by the Voxy or Tellus authors.

## License

CUSTOM. Read the full terms in [LICENSE](LICENSE).
