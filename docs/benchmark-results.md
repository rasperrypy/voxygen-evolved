# Benchmark: Voxygen Evolved 3.1.0

Recorded on **December 24, 2026** on one Windows machine with **12 logical cores**. Voxygen Evolved 3.1.0 keeps Minecraft's vanilla generation and optimizes the server/network path around it. The Tellus/Rust fast path is unchanged from 3.0.0.

![Benchmark comparison table](benchmark-comparison.png)

## 1. Vanilla path — real Minecraft 1.21.11 server

### Protocol

- Dedicated Fabric server: **Minecraft 1.21.11**, Fabric Loader 0.18.3, Fabric API 0.141.1, Temurin **JDK 21** (build 21.0.12.1), `-Xms1G -Xmx3G`.
- No Tellus, no Voxy and no other mod on the server: only Fabric API and the Voxygen Evolved jar under test. World generation is therefore 100% Minecraft vanilla.
- One pre-generated **template world** (seed `424242`, normal overworld, `view-distance=4`, `simulation-distance=4`, `online-mode=false`, `spawn-protection=0`, `allow-nether=false`) was created once with Fabric API only. Every run starts from a fresh copy of that template with `world/voxy_gen_*.bin` removed.
- A headless **Mineflayer 4.39.1** bot named `BenchBot` (Minecraft 1.21.11, offline auth) joins at world spawn `(-9.5, 112, 1.5)`. It does **not** install or announce any Voxygen channel, so it behaves like an unmodded client.
- The generation window starts when the bot spawns and lasts **35 s**. The server is then stopped with `/stop`. Throughput is the number of completed chunks persisted by Voxygen in `world/voxy_gen_minecraft_dimension _ minecraft_overworld.bin` divided by the measured window (35.00–35.01 s).
- For each version: fresh default config (`generationRadius=128`, `maxActiveTasks=20`). Three consecutive runs on an otherwise idle host. **Voxygen Evolved 3.0.0** is the jar built before the 3.1.0 changes; **3.1.0** is the final jar from this repository.

### Raw runs

| Version | Run | Completed chunks | Window | Chunks/s | "Can't keep up" warnings |
|---|---:|---:|---:|---:|---:|
| 3.0.0 (before) | 1 | 1,112 | 35.004 s | 31.77 | 0 |
| 3.0.0 (before) | 2 | 1,043 | 35.006 s | 29.79 | 0 |
| 3.0.0 (before) | 3 | 1,017 | 35.005 s | 29.05 | 1 (2,432 ms behind, 4 s after join) |
| **3.0.0 median** | | **1,043** | **35.005 s** | **29.79** | |
| 3.1.0 (after) | 1 | 1,456 | 35.003 s | 41.60 | 0 |
| 3.1.0 (after) | 2 | 1,520 | 35.001 s | 43.43 | 0 |
| 3.1.0 (after) | 3 | 1,536 | 35.008 s | 43.88 | 0 |
| **3.1.0 median** | | **1,520** | **35.004 s** | **43.43** | |

**Median throughput: 29.79 → 43.43 chunks/s = 1.46× (+45.8%).** Per-run speedups were 1.31×, 1.46× and 1.51×; the ratio of medians is 43.43 / 29.79 = 1.458×, and the ratio of median chunk counts is 1,520 / 1,043 = 1.457×.

### Variance and the 48-active-task experiment

- Throughput moves with host load and chunk mix. Across all exploratory 3.1.0 runs at 20 active tasks (including shorter 25–30 s runs during development), results ranged from **35.7 to 48.0 chunks/s**. Every canonical run of 3.1.0 was faster than every canonical run of 3.0.0 (minimum 41.60 vs maximum 31.77).
- A variant with `maxActiveTasks=48` was measured on the same protocol: 38.85, 50.28 and 40.68 chunks/s → median **40.68 chunks/s** (median 1,424 chunks). It did not beat the default of 20 (43.43 median), so **3.1.0 keeps the existing default of 20**. Users can still raise it in the config.

### LOD traffic

**Unmodded bot (same runs as above).** In 3.0.0, `broadcastLODData` serialized every chunk and sent it to every nearby player even when the client had not registered the Voxygen network channel. The bot's 5-second packet counters showed roughly **5,000–5,600 packets / 127–142 MB per 35 s run** (last logged interval: 5,615 packets / 141,654,894 bytes in run 1; 5,158 / 129,803,747 in run 2; 5,033 / 126,679,935 in run 3). In 3.1.0 the bot received **0 LOD packets / 0 bytes**: `ServerPlayNetworking.canSend(player, LODDataPayload.TYPE)` is checked before any section is serialized.

**Modded-channel bot (separate radius-10 test).** To verify that real Voxygen clients still receive data and to measure duplicate traffic, a second test used `generationRadius=10`, `maxActiveTasks=20`, 20 s, and a bot that announced `voxyworldgenv2:lod_data` through `minecraft:register` after spawning. Both runs completed exactly 464 chunks and 2,180 region entries.

| Version | LOD packets received (last 5 s log at 20 s) | Bytes received | Chunks completed |
|---|---:|---:|---:|
| 3.0.0 | 2,766 | 68,636,941 (68.6 MB) | 464 |
| 3.1.0 | 1,710 | 36,746,753 (36.7 MB) | 464 |
| **Change** | **−38.2%** | **−46.5%** | unchanged |

The reduction comes from marking a chunk as synced once `broadcastLODData` has sent it (3.0.0 left those chunks unmarked, so its catch-up sync pass sent completed far chunks a second time) and from reusing one scratch buffer per chunk while skipping empty light layers. The 3.1.0 modded-channel run still delivers LOD data normally; the 20 s throughput was identical (23.18 chunks/s both, limited by the test bot and network).

### What produced the vanilla-path gain

1. **Recipient-first LOD delivery:** check `ServerPlayNetworking.canSend` and singleplayer locality before calling `buildSections`. No serialization or packet is produced for clients that cannot receive LOD data.
2. **Singleplayer loopback skip (generation/sync broadcasts):** when the integrated server's `VoxyIntegration.ingestChunk` succeeds (a live local Voxy instance accepted the chunk), the local player is marked synced and no loopback packet, client decode or duplicate Voxy ingest is sent for background generation/sync broadcasts. If Voxy did not accept the chunk, the network path remains the fallback. The `onChunkLoad` refresh path for already-loaded chunks (issues #40/#50) is intentionally unchanged, so it can still send a chunk to the local player.
3. **No duplicate catch-up sync:** both `broadcastLODData` and `sendLODData` record synced chunks, and the worker's sync pass skips players that cannot receive data or are served locally.
4. **Correct in-flight batch accounting (3.0.0 bug):** when a 4×4 batch was only partly dispatched because the semaphore was full, 3.0.0 re-planned the same batch and immediately called `onSuccess` on chunks that were still generating. Those chunks were counted as completed/skipped before their vanilla future finished. 3.1.0 keeps them pending until their future completes and releases a batch only when no chunk of it is in flight.
5. **Accurate F3 rate:** skipped chunks (already present) no longer count toward the throughput rate.
6. **Less polling:** the worker blocks on the task semaphore for up to 500 ms instead of waking every 50 ms to re-plan while saturated.
7. **Cheaper serialization and client decode:** one Netty scratch buffer per chunk instead of two buffers and two wrappers per section; empty light layers are sent as `null`; the client caches its `PalettedContainerFactory` per `RegistryAccess` instead of rebuilding it for every section.

### Not measured in game

- The **singleplayer generation/sync loopback skip** and the **cached client `PalettedContainerFactory`** are not part of the dedicated-server numbers above and were not exercised in a GUI client session in this workspace. They should be confirmed in a real singleplayer/multiplayer client run. The `onChunkLoad` refresh path is outside this skip.
- No **Voxy** or **Tellus** jar was installed on the benchmark server, so Voxy conversion/mip work and client rendering are outside these timings.
- Throughput varies with hardware and host load; treat 1.46× as the median of this machine's 3-run comparison, not a universal constant.

### Reproduction sketch

1. Install a Fabric 1.21.11 server (Loader 0.18.3) with Fabric API 0.141.1; set `online-mode=false`, `level-seed=424242`, `view-distance=4`, `simulation-distance=4`.
2. Start it once with only Fabric API, join with a Mineflayer 4.39.1 bot at world spawn, wait 15 s, stop, and keep the world as a template (remove any `voxy_gen_*.bin`).
3. For each run: copy the template, add the Voxygen Evolved jar, remove the config to get defaults, start the server, join an unmodded bot, wait 35 s after spawn, send `stop`, and read the big-endian chunk count from the first 4 bytes of `world/voxy_gen_*.bin`.
4. For the modded-channel check, send `custom_payload` with channel `minecraft:register` and data `voxyworldgenv2:lod_data\0` after spawning, and count incoming `voxyworldgenv2:lod_data` payloads.

## 2. Tellus fast path and VoxyGen reference

The Tellus Rust path was not changed in 3.1.0. The results below are the 3.0.0 measurements kept for reference. They use different inputs and are **not** directly comparable to the vanilla server numbers above.

| | VoxyGen (`voxygen-26.3-3.0.0.jar`) | Voxygen Evolved (Tellus path, offline) |
|---|---|---|
| Minecraft / Java | 26.3 / Java 25 | 1.21.11 / Java 21 |
| What was run | Real Minecraft server, real world generation, 6,400 chunks | Offline benchmarks, 48 fixtures, synthetic Tellus stubs |
| What is included | Minecraft worldgen, `LodBuilder`, light solver, benchmark scaffolding | Tellus sampling (simulated tiles), Rust terrain/feature/section/mip builder, worker pool |
| What is excluded | Voxy client rendering, LOD delivery and Voxy ingestion (empty recipient list) | Biome sampling, tree-candidate sampling, Voxy insertion, real Tellus tile I/O |

The raw ratio of the two headline numbers (`60,594 / 123.4 ≈ 491×`) is **not** a measured in-game speedup: it compares a real Minecraft pipeline against a simulated Tellus pipeline.

The closest stage comparison is the Voxy build stage, and it is still not equivalent:

- VoxyGen `LodBuilder` in `ACCURATE` mode runs `LightSolver` on a 3×3 chunk region: **5.47 ms CPU/chunk** (median).
- VoxyGen `LodBuilder` in `SIMPLE` mode wraps existing sections with sky light: about **0.016 ms CPU/chunk** (0.1 s total for 6,400 chunks, median).
- Voxygen Evolved's Rust builder fills blocks, features and all four Voxy mip levels from already-sampled columns: **0.071 ms/chunk** on one core. It does not run a Minecraft light solver.

### VoxyGen 3.0.0

Built-in benchmark from the server console: `voxygen bench 32`, 25 tiles of 16×16 chunks (6,400 chunks), seed `424242`, 10 worker threads, 0 failed chunks in every run.

| Mode | Run 1 | Run 2 | Run 3 | Median | LodBuilder CPU/chunk (median) |
|---|---:|---:|---:|---:|---:|
| `ACCURATE` (default) | 123.4 chunks/s | 139.6 chunks/s | 103.6 chunks/s | **123.4 chunks/s** | 5.47 ms |
| `SIMPLE` | 203.0 chunks/s | 230.3 chunks/s | 252.4 chunks/s | **230.3 chunks/s** | ~0.016 ms |

Details: 51.9 s median wall time (ACCURATE, 35.0 s LodBuilder CPU, 288.4 s process CPU) and 27.8 s (SIMPLE, 0.1 s LodBuilder CPU, 226.5 s process CPU). Identical fingerprints in all runs (`1f19bf498d3c2fca` ACCURATE, `38861213fb83a092` SIMPLE). Voxy was not installed; the benchmark passes an empty recipient list.

### Voxygen Evolved Tellus offline benchmarks (3.0.0, unchanged)

```bash
./gradlew benchmark benchmarkFull
```

| Run | Legacy Java builder | Rust builder | Builder speedup | Legacy pipeline (1 core) | Rust pipeline (1 core) | Legacy throughput (6 workers) | Evolved throughput (11 workers) | Throughput speedup |
|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 0.530 ms | 0.087 ms | 6.10× | 0.966 ms | 0.139 ms | 6,729 chunks/s | 42,332 chunks/s | 6.29× |
| 2 | 0.446 ms | 0.069 ms | 6.47× | 0.558 ms | 0.104 ms | 7,656 chunks/s | 60,594 chunks/s | 7.91× |
| 3 | 0.534 ms | 0.071 ms | 7.55× | 0.557 ms | 0.102 ms | 7,794 chunks/s | 61,203 chunks/s | 7.85× |
| **Median** | **0.530 ms** | **0.071 ms** | **6.47×** | **0.558 ms** | **0.104 ms** | **7,656 chunks/s** | **60,594 chunks/s** | **7.91×** |

Additional medians from `benchmarkFull`: Tellus sampling 0.049 ms/chunk legacy vs 0.033 ms/chunk Rust (synthetic stubs, 1 core); builder 0.509 vs 0.071 ms/chunk; pipeline 0.558 vs 0.104 ms/chunk (9,615 chunks/s on one core); parallel pipeline 7,656 vs 60,594 chunks/s. Across sessions, `benchmarkFull` throughput ranged from about 33k to 61k chunks/s (a later audit run measured 40,365 chunks/s and 5.85×).

- `benchmark` uses 48 synthetic chunk fixtures (600 chunks/round, 5 rounds), legacy Java builder vs Rust builder on one thread.
- `benchmarkFull` uses synthetic Tellus stubs under `src/test/java/com/yucareux/tellus` (cheap data access), including the old/new shoreline ring and height pass. Both paths stop before biome sampling, tree-candidate sampling and Voxy insertion.
- **No in-game Tellus/Voxy run was done.** Values move by 10–30% depending on JIT warmup and host load.

## Reproducing the project checks

```bash
# Native Rust core
cd native/voxygen_core && cargo test --release && cargo clippy --release

# Java tests, offline benchmarks, full build
./gradlew test
./gradlew benchmark benchmarkFull
./gradlew clean build

# Regenerate the chart (Pillow; Windows: py -3)
python3 scripts/generate_benchmark_chart.py
```

`voxygen-26.3-3.0.0.jar` (VoxyGen 3.0.0 for Minecraft 26.3, mod id `voxyworldgenv3`) sits at the repository root in the author's workspace but is ignored by `*.jar`; obtain it from its official VoxyGen distribution if needed. Fabric API `0.170.0+26.3` for VoxyGen is available from `https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/0.170.0%2B26.3/fabric-api-0.170.0%2B26.3.jar`.
