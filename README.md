<p align="center">
  <img width="96" height="96" alt="logo" src="https://github.com/user-attachments/assets/39adc72a-39a8-41fc-9b7a-c9f476dbb3f5" />
</p>

<h1 align="center">Voxygen Evolved</h1>

<p align="center">
  <strong>Optimized vanilla and Rust-accelerated background chunk generation for Voxy.</strong><br>
  Drop-in compatible with the official Voxy jar and existing Voxy World Gen V2 configurations.
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Minecraft-1.21.6--1.21.11-3C8527?style=flat-square" alt="Minecraft 1.21.6 to 1.21.11">
  <img src="https://img.shields.io/badge/Fabric-0.16%2B-DBB766?style=flat-square" alt="Fabric Loader 0.16 or newer">
  <img src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square" alt="Java 21">
  <img src="https://img.shields.io/badge/Core-Rust-DEA584?style=flat-square" alt="Rust native core">
  <img src="https://img.shields.io/badge/Version-3.3.0-2563EB?style=flat-square" alt="Version 3.3.0">
  <img src="https://img.shields.io/badge/License-CUSTOM-6B7280?style=flat-square" alt="Custom license">
</p>

> **Based on [Voxy World Gen V2](https://github.com/iSeeEthan/voxy_worldgen_v2) by iSeeEthan.** Voxygen Evolved keeps the original `mod_id` (`voxyworldgenv2`), config path (`config/voxyworldgenv2.json`) and network channel ids for drop-in compatibility. See [License](#license) for the terms that apply.

---

## Overview

**Voxygen Evolved** generates chunks in the background and ingests them directly into Voxy. It has two generation paths and one optional accelerator:

- **Vanilla worlds (default):** Minecraft's own generator and server ticket system still produce every chunk. Voxygen keeps up to `maxActiveTasks` full chunks in flight (default **64**), ingests finished chunks into Voxy when Voxy is present, and streams LOD data only to clients that can receive it. Versions 3.1.0–3.3.0 remove overhead around that pipeline: recipient-first LOD delivery, singleplayer loopback skip, no duplicate catch-up sync, fixed in-flight accounting, immediate worker dispatch and longer-lived 4×4 batch tickets.
- **C2ME acceleration (optional, 3.2.0+):** when [C2ME](https://modrinth.com/mod/c2me-fabric) is installed, vanilla generation stages run on C2ME's parallel chunk system. Voxygen detects C2ME at runtime and raises its in-flight limit to `max(maxActiveTasks, min(128, threads × 12))`. C2ME stays an external mod; it is not bundled or shaded.
- **Tellus worlds (Rust fast path):** for [Tellus](https://modrinth.com/mod/tellus) worlds, Java handles Tellus sampling and Rust builds finished Voxy sections and mip levels at native speed.

The mod does **not** fork, copy or shade Voxy. The official Voxy jar stays an external mod; Voxygen calls its `WorldUpdater.insertUpdate`, `VoxelizedSection`, `Mapper` and ingest service APIs through reflection.

> **Status:** Voxygen Evolved 3.3.0 targets Minecraft 1.21.6–1.21.11. The vanilla and C2ME paths were benchmarked on headless Fabric 1.21.11 servers; the Rust builder and Tellus sampler are covered by offline parity and stub tests. A live Tellus + Voxy session and a GUI client session (singleplayer loopback skip, client palette cache) were not run here. See [Scope and limitations](#scope-and-limitations).

## Highlights

- **Pipeline throughput fix (3.3.0):** the worker submits acquired chunks immediately instead of holding permits while waiting for more; 4×4 batch tickets are kept until the batch is idle; `maxActiveTasks` default raised from 20 to 64; C2ME auto-tune target raised to `C2ME threads × 12` (cap 128).
- **C2ME integration (optional):**
  - Runtime detection (`c2me` / `c2me-base`) and `globalExecutorParallelism` read through reflection; no C2ME code included.
  - `c2meAutoTune` (default `true`) can be disabled. `maxActiveTasks` stays a floor. F3 shows `active: X / Y` and `c2me: enabled (N threads)`; the Cloth Config screen adds a **C2ME Auto-Tune** toggle, and config reload resizes the limiter.
  - Shutdown safety: the server is captured per worker iteration, and completion callbacks stop when the manager shuts down. This fixes a `whenCompleteAsync` race exposed when C2ME kept many generation futures pending.
- **Vanilla path optimizations (3.1.0):**
  - **Recipient-first LOD delivery:** `ServerPlayNetworking.canSend(player, LODDataPayload.TYPE)` is checked before a chunk is serialized, so unmodded clients cost no LOD CPU.
  - **Singleplayer loopback skip:** when direct `VoxyIntegration.ingestChunk` succeeds, the local player is marked synced and no loopback packet, client decode or duplicate Voxy ingest is sent. The `onChunkLoad` refresh path for loaded chunks is unchanged.
  - **No duplicate catch-up sync:** chunks sent by `broadcastLODData` are marked synced, so the worker's sync pass does not send them again.
  - **Correct in-flight accounting:** chunks pending in a partially dispatched 4×4 batch stay pending until their generation future completes; skipped chunks do not inflate the F3 rate.
  - **Less overhead:** reusable per-chunk LOD scratch buffer, empty light layers skipped, cached client `PalettedContainerFactory`, less per-section allocation.
- **Rust native core** (`native/voxygen_core`, loaded with JNI): surface rules, procedural tree geometry, vegetation, props, water column fill, 16³ section packing and all four Voxy mip levels. The parity test compares every section `long`, mip level and non-air count against the legacy Java builder (48 fixtures, exact `java.util.Random` LCG and Mipper rules).
- **Leaner Tellus sampling:** cached method handles called with `invokeExact`, one shared 24×24 cover grid per chunk, lazily memoized heights and early slope exits; the Tellus pool uses up to 32 workers instead of half the cores.
- **Safe fallback:** without Tellus, Voxy or a matching native binary, Minecraft's normal generator/ticket path is used. `-PskipNative` builds without Cargo.
- **Clear branding:** user-facing name, config title, F3 overlay, logs, archive name and `fabric.mod.json` say **Voxygen Evolved**, while technical ids remain stable for existing installs.

## Benchmark

![Voxy 2.2.4 vs Voxygen Evolved 3.3.0 vs Voxygen + C2ME benchmark](docs/benchmark-comparison.png)

Measured on December 24, 2026 on a shared desktop PC: **AMD Ryzen 5 5500** (6 cores / 12 threads), **32 GB DDR4-3200**, AMD Radeon RX 5600 XT, Windows 10 Pro (10.0.19045), Temurin JDK 21.0.12.1; Fabric 1.21.11 server (Loader 0.18.3, Fabric API 0.141.1, `-Xms1G -Xmx3G`), no Tellus, no Voxy and no other worldgen mod, fresh copy of one seed-424242 template world per run, unmodded Mineflayer 4.39.1 bot at spawn, 35 s per run. Throughput is the completed chunk count persisted in `voxy_gen_*.bin`. Four runs per configuration were interleaved in 4 rotating rounds (16 runs total); medians are reported.

| Configuration | In-flight limit | Throughput median (chunks/s) | Runs (chunks/s) | vs Voxy 2.2.4 base |
|---|---:|---:|---|---:|
| **Voxy World Gen V2 2.2.4 (base)** | 20 | **39.53** | 41.01 / 39.62 / 39.45 / 39.07 | — |
| **Voxygen Evolved 3.3.0** | 64 | **47.66** | 52.03 / 47.88 / 47.42 / 47.43 | **1.21× (+20.6%)** |
| **Voxygen 3.3.0 + C2ME 0.3.6.0.0 default** (4 threads under `-Xmx3G`) | 64 | **62.45** | 69.34 / 65.97 / 57.80 / 58.92 | **1.58× (+58.0%)** |
| **Voxygen 3.3.0 + C2ME 10 threads** | 120 | **103.46** | 116.78 / 113.58 / 85.22 / 93.34 | **2.62× (+161.7%)** |

- **Vanilla path — 1.21× base, consistent every round (1.20–1.27×).** Minecraft's generator is unchanged and stays CPU-bound; C2ME is needed for larger gains.
- **C2ME default — 1.58× base, 1.31× Voxygen alone.** Under `-Xmx3G` C2ME defaults to 4 threads, so the auto-tune limit is 64.
- **C2ME 10 threads — 2.62× base, 2.17× Voxygen alone, above 2× in every round (2.16–2.87×).** **3× was not reached on this shared host.** Set `globalExecutorParallelism = 10` (8 is also good) in `config/c2me.toml`; C2ME remains an external jar running Minecraft's vanilla generator.
- All 16 runs finished with 0 `Can't keep up` warnings and 0 Voxygen errors. No Voxy or Tellus jar was installed, so Voxy ingestion/rendering, client FPS and C2ME + Tellus remain untested in game.
- Full protocol, raw runs, tuning checks, the earlier 3.2.0 benchmark and the offline Tellus/VoxyGen numbers (not comparable to these server rates) are in **[docs/benchmark-results.md](docs/benchmark-results.md)**. The chart is generated by [`scripts/generate_benchmark_chart.py`](scripts/generate_benchmark_chart.py).

## Architecture

```text
VANILLA WORLDS (Minecraft 1.21.11)
  server tickets (ChunkGenerationManager worker)
        │  with C2ME installed: vanilla generation stages run on C2ME's parallel chunk system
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
| C2ME | optional | Parallel vanilla chunk generation. Benchmarked with 0.3.6.0.0 for Minecraft 1.21.11; detected automatically |
| Rust toolchain | stable, with `cargo` | Only needed when building from source |

On Windows, `native/voxygen_core/.cargo/config.toml` links with `rust-lld`, so a full MSVC linker installation is not required.

## Installation

1. Install Fabric Loader for a supported Minecraft version and put Fabric API in your `mods` folder.
2. Add the official **Voxy** jar (and optionally **C2ME**, **Tellus**, **Cloth Config** and **Mod Menu**) to the same `mods` folder. C2ME is optional and external: install its official 1.21.11 jar and Voxygen uses its parallel chunk system automatically.
3. Download or build `voxygen-evolved-1.21.11-3.3.0.jar` and place it in `mods`.
4. Start the game. The F3 overlay shows `[Voxygen Evolved]`, its C2ME status when C2ME is installed, and, when loaded, the Rust native status and average Tellus build time per chunk.

Existing Voxy World Gen V2 installs can keep their config: Voxygen Evolved reads `config/voxyworldgenv2.json`.

## Configuration

- **Config file:** `config/voxyworldgenv2.json` (kept for drop-in compatibility with Voxy World Gen V2).
- **`maxActiveTasks`:** default **64** full chunks in flight (was 20 before 3.3.0). Without C2ME this is the exact limit. Existing configs keep their saved value: raise it to 64–96 for the 3.3.0 vanilla throughput, or lower it for more tick headroom.
- **`c2meAutoTune`:** default **true**. With C2ME installed, the effective limit becomes `max(maxActiveTasks, min(128, C2ME executor threads × 12))`. Set it to `false` to use `maxActiveTasks` exactly. Changing `maxActiveTasks` or `c2meAutoTune` resizes the limiter on config reload.
- **`generationRadius`:** background radius in chunks around each player (default 128).
- **In-game screen:** Cloth Config / Mod Menu entry titled **Voxygen Evolved Config**; when C2ME is present it also has a **C2ME Auto-Tune** toggle.
- **F3 overlay:** generation statistics (`active: X / limit`), C2ME status (`c2me: enabled (N threads)`), native core status (`rust (x.x ms/chunk, N)` or fallback status).
- **Tellus fast path:** automatic on Tellus worlds when Tellus, Voxy and the native library are present; no extra config required.

## Building from Source

Requirements: **JDK 21** and a **Rust toolchain** (`cargo`, `rustc`). The Gradle build compiles the native crate with `cargo build --release --locked` and packs the current platform's library under `native/<platform>/` inside the mod jar.

```bash
git clone https://github.com/rasperrypy/voxygen-evolved.git
cd voxygen-evolved
./gradlew clean build
```

Output: `build/libs/voxygen-evolved-1.21.11-3.3.0.jar`

| Command | Purpose |
|---|---|
| `./gradlew test` | Rust/Java block parity (48 fixtures), Tellus sampler parity against the legacy sampler, and exact-handle stub checks; the native parity test is skipped with `-PskipNative` |
| `./gradlew benchmark` | Legacy Java builder vs Rust builder on one thread |
| `./gradlew benchmarkFull` | Sampler + builder with synthetic Tellus stubs (single-thread and 11-worker throughput) |
| `./gradlew build -PskipNative` | Build without Cargo; no native binary is packaged and native-dependent tests are skipped |
| `cd native/voxygen_core && cargo test --release` | Native unit tests: Java RNG vectors, RNG jump-ahead, mip selection/light averaging, Voxy id packing |
| `python3 scripts/generate_benchmark_chart.py` | Regenerates `docs/benchmark-comparison.png`; requires Python 3 with Pillow (Windows: `py -3`) |

A normal build packages only the host platform. The packaging layout supports `windows-x64`, `linux-x64`, `linux-arm64`, `macos-x64` and `macos-arm64`; build on each target to add binaries under `native/<platform>/`.

## Project Structure

```text
native/voxygen_core/            Rust core library (rng, mip, terrain, JNI entry point)
src/main/java/.../nativebridge/ JNI loader and typed buildChunk wrapper
src/main/java/.../tellus/       Tellus sampler, Voxy ingestor, generation hub
src/main/java/.../integration/  Optional C2ME integration, vanilla-path Voxy ingestion
src/main/java/.../network/      LOD payloads, recipient gating, client decode cache
src/main/java/.../core/         Config, chunk manager, player tracker
src/main/java/.../client/       F3 debug overlay and client hooks
src/test/java/...               Parity tests, Tellus stubs, benchmarks
docs/                           Benchmark table, protocol and raw results
scripts/                        Benchmark chart generator
```

## Scope and Limitations

- **Benchmarks are headless and ran on a shared host.** The Fabric 1.21.11 server used an unmodded bot, with no Voxy or Tellus jar installed; ingestion, rendering and client FPS are not covered. Absolute rates varied with desktop load, so compare ratios within one benchmark, not rates across versions. Full ranges are in [docs/benchmark-results.md](docs/benchmark-results.md).
- **C2ME integration is benchmarked without Voxy/Tellus.** It ran with C2ME 0.3.6.0.0; C2ME + Voxy and C2ME + Tellus were not tested. C2ME is external and not bundled. The 10-thread result requires setting `globalExecutorParallelism = 10` in `config/c2me.toml`; under `-Xmx3G` C2ME's default is 4 threads. If a future C2ME version removes that field, Voxygen falls back to `maxActiveTasks`.
- **Not live-tested in a GUI client:** the singleplayer generation/sync loopback skip and cached `PalettedContainerFactory` compile but were not exercised in a real client session. Test them in game before relying on them.
- **No live Tellus + Voxy test was run here.** The reflection bridge was checked against Voxy 0.2.x signatures and the sampler against stubs shaped like Tellus 0.8.x. Tellus benchmark numbers (`benchmarkFull`) use synthetic stubs and stop before biome sampling, tree-candidate sampling, Voxy insertion and real tile I/O; VoxyGen numbers use different inputs and Minecraft 26.3 / Java 25, so they are not like-for-like.
- **Vanilla generation is not replaced.** The vanilla path still uses Minecraft's generator and tickets; the 3.3.0 vanilla gain (1.21× base) is bounded by Minecraft's CPU-bound generator, and the larger 2.62× result uses C2ME's parallel chunk system.
- **One native binary per build.** Only the host platform is packaged by default.
- **License:** CUSTOM, inherited from Voxy World Gen V2 — see [LICENSE](LICENSE). Forking/modifying for contributions or improvements and public modpack distribution are allowed; selling or sublicensing is not.

## Credits

- **Base project:** [Voxy World Gen V2](https://github.com/iSeeEthan/voxy_worldgen_v2) by [iSeeEthan](https://github.com/iSeeEthan). Voxygen Evolved is based on this repository.
- [Voxy](https://modrinth.com/mod/voxy) by Cortex — external rendering/storage mod, used through its public API via reflection.
- [C2ME](https://modrinth.com/mod/c2me-fabric) by RelativityMC / ishland — optional external parallel chunk system. Voxygen only detects it at runtime and reads its executor setting; no C2ME code is included.
- [Tellus](https://modrinth.com/mod/tellus) — optional terrain source for the Rust fast path.
- Fabric, Fabric API, Cloth Config, Mod Menu, Mineflayer (benchmark bot).

Voxygen Evolved is not affiliated with or endorsed by the Voxy, C2ME or Tellus authors.

## License

CUSTOM. Read the full terms in [LICENSE](LICENSE).

### Fuck retrictive licenses!
