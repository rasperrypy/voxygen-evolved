# Benchmarks: Voxy World Gen V2 2.2.4 vs Voxygen Evolved 3.3.0 (+ C2ME)

Recorded on **December 24, 2026** on one Windows PC: **AMD Ryzen 5 5500** (6 cores / 12 threads), **32 GB DDR4-3200** (2×16 GB), AMD Radeon RX 5600 XT, Windows 10 Pro (10.0.19045), Temurin JDK 21.0.12.1. Section 1 is the current benchmark for **Voxygen Evolved 3.3.0**: the official **Voxy World Gen V2 2.2.4** release (base) vs **Voxygen Evolved 3.3.0** vs **Voxygen Evolved 3.3.0 + C2ME 0.3.6.0.0** (default and 10 threads). Section 2 keeps the earlier 3.2.0 benchmark from the same harness. Section 3 keeps the older 3.0.0 → 3.1.0 and first C2ME measurements for history; they used a different template world and are not directly comparable. Section 4 keeps the older Tellus/Rust reference numbers.

![Benchmark comparison chart](benchmark-comparison.png)

## 1. Voxy base vs Voxygen 3.3.0 vs Voxygen 3.3.0 + C2ME

### Protocol

- Same dedicated Fabric server and harness as section 2: **Minecraft 1.21.11**, Fabric Loader 0.18.3, Fabric API 0.141.1, Temurin **JDK 21** (build 21.0.12.1), `-Xms1G -Xmx3G`. Host: **AMD Ryzen 5 5500** (6 cores / 12 threads), **32 GB DDR4-3200** (2×16 GB), AMD Radeon RX 5600 XT, Windows 10 Pro (10.0.19045).
- Only Fabric API and the tested mod jar (plus C2ME for the C2ME runs) are installed. No Voxy, no Tellus, no other mod.
- Jars under test:
  - **Voxy base:** official Modrinth release `Voxy World Gen V2-1.21.11-2.2.4.jar` (SHA-256 `496ec80b5e36040b8d531b82efff85b8e48611f83970b5a6605e999d6ab2e248`).
  - **Voxygen Evolved 3.3.0:** `voxygen-evolved-1.21.11-3.3.0.jar`. The benchmark ran on build SHA-256 `8988868db3f0d38251a80e1a75f1dc863f7e62565eb7c4511b67817ca6d765cc`; the final jar (SHA-256 `390bf10920b057cace3225023b00c68b7d25dccc25f2f44dc03ef2aa1f5fbf71`) differs only in one Cloth Config tooltip string in `en_us.json`.
  - **C2ME:** `c2me-fabric-mc1.21.11-0.3.6.0.0.jar` (0.3.6.0.0+1.21.11, SHA-256 `0f058d35605fcccdf197e5a90774034ae6ecdf273f34c315ddcd48f50631ddff`).
- One pre-generated **template world** (seed `424242`, normal overworld, `view-distance=4`, `simulation-distance=4`, `online-mode=false`, `spawn-protection=0`, `allow-nether=false`) is copied fresh per run with `world/voxy_gen_*.bin` removed.
- A headless **Mineflayer 4.39.1** bot named `BenchBot` (Minecraft 1.21.11, offline auth) joins at world spawn `(9.50, 111.00, 8.50)` without announcing any Voxygen channel, so it behaves like an unmodded client.
- The generation window starts when the bot spawns and lasts **35 s**. The server is then stopped with `/stop`. Throughput is the big-endian chunk count in the first 4 bytes of `world/voxy_gen_minecraft_dimension _ minecraft_overworld.bin` divided by the measured window (35.000–35.109 s).
- Fresh config per run: `generationRadius=128`, `c2meAutoTune=true`. The official Voxy 2.2.4 base uses its default **20** in-flight tasks; Voxygen 3.3.0 runs use **`maxActiveTasks=64`** (the new 3.3.0 default).
- **3.3.0 pipeline changes tested here:** the worker never holds acquired permits while waiting for more (it submits acquired chunks to the server immediately and only then blocks for the next permit), keeps all 16 tickets of a 4×4 batch until the batch is idle, and the C2ME auto-tune limit is `max(maxActiveTasks, min(128, C2ME threads × 12))` instead of `max(20, min(64, C2ME threads × 5))`.
- **C2ME default series:** C2ME generates its own `config/c2me.toml` (`globalExecutorParallelism = "default"`). Under `-Xmx3G` on this 12-core host C2ME evaluates this to **4 threads**; Voxygen's effective limit is `max(64, min(128, 4 × 12)) = 64`. Every run's log confirmed `C2ME detected (0.3.6.0.0+1.21.11) ... (executor parallelism: 4, active task limit: 64)`.
- **C2ME 10-thread series:** the generated config with `globalExecutorParallelism = 10`; Voxygen's effective limit is `max(64, min(128, 10 × 12)) = 120`. Every log confirmed `(executor parallelism: 10, active task limit: 120)`.
- **4 runs per configuration (16 runs total), interleaved** in 4 rounds of 35 s with rotating order: round 1 base → Voxygen 3.3.0 → C2ME default → C2ME 10 threads; round 2 C2ME 10 threads → base → Voxygen 3.3.0 → C2ME default; round 3 C2ME default → C2ME 10 threads → base → Voxygen 3.3.0; round 4 Voxygen 3.3.0 → C2ME default → C2ME 10 threads → base.
- The host was **not idle** (desktop apps such as Freebuff and Firefox used CPU during the session), so absolute rates drifted between rounds. Interleaving spreads that drift across configurations; medians and full ranges are reported. Zero `Can't keep up` warnings and zero non-Starlight errors occurred in all 16 runs.

### Raw runs

| Configuration | Round | Completed chunks | Window | Chunks/s |
|---|---:|---:|---:|---:|
| Voxy World Gen V2 2.2.4 (base, limit 20) | 1 | 1,436 | 35.015 s | 41.01 |
| | 2 | 1,389 | 35.062 s | 39.62 |
| | 3 | 1,384 | 35.078 s | 39.45 |
| | 4 | 1,368 | 35.015 s | 39.07 |
| **Voxy 2.2.4 median** | | **1,386.5** | | **39.53** |
| Voxygen Evolved 3.3.0, no C2ME (limit 64) | 1 | 1,822 | 35.015 s | 52.03 |
| | 2 | 1,678 | 35.047 s | 47.88 |
| | 3 | 1,661 | 35.031 s | 47.42 |
| | 4 | 1,660 | 35.000 s | 47.43 |
| **Voxygen 3.3.0 median** | | **1,669.5** | | **47.66** |
| Voxygen 3.3.0 + C2ME default (4 threads, limit 64) | 1 | 2,428 | 35.016 s | 69.34 |
| | 2 | 2,310 | 35.016 s | 65.97 |
| | 3 | 2,025 | 35.032 s | 57.80 |
| | 4 | 2,065 | 35.047 s | 58.92 |
| **Voxygen + C2ME default median** | | **2,187.5** | | **62.45** |
| Voxygen 3.3.0 + C2ME 10 threads (limit 120) | 1 | 4,091 | 35.031 s | 116.78 |
| | 2 | 3,977 | 35.016 s | 113.58 |
| | 3 | 2,992 | 35.109 s | 85.22 |
| | 4 | 3,267 | 35.000 s | 93.34 |
| **Voxygen + C2ME 10 threads median** | | **3,622** | | **103.46** |

### Results

| Comparison | Median ratio | Change |
|---|---:|---:|
| Voxygen 3.3.0 vs Voxy 2.2.4 | 1.21× | **+20.6%** |
| Voxygen 3.3.0 + C2ME default vs Voxy 2.2.4 | 1.58× | **+58.0%** |
| Voxygen 3.3.0 + C2ME default vs Voxygen 3.3.0 | 1.31× | +31.0% |
| Voxygen 3.3.0 + C2ME 10 threads vs Voxy 2.2.4 | 2.62× | **+161.7%** |
| Voxygen 3.3.0 + C2ME 10 threads vs Voxygen 3.3.0 | 2.17× | +117.1% |
| Voxygen 3.3.0 + C2ME 10 threads vs C2ME default | 1.66× | +65.7% |

- **Vanilla path (no C2ME): 1.21× base, consistent across all rounds.** Round ratios (Voxygen 3.3.0 / base) were **1.27, 1.21, 1.20 and 1.21** (range 47.42–52.03 vs base 39.07–41.01). The gain comes from the 3.3.0 worker dispatch fix, batch ticket lifetime and the new default of 64 in-flight chunks instead of 20; Minecraft's generator itself is unchanged and remains CPU-bound.
- **C2ME default config: 1.58× base (+58.0%) and 1.31× Voxygen alone.** Round ratios vs base were **1.69, 1.67, 1.47 and 1.51**. Simply raising the auto-tuned in-flight limit (64 instead of the old 20 for 4 C2ME threads) keeps C2ME's queue fed even on its heap-limited default parallelism.
- **C2ME 10 threads: 2.62× base and 2.17× Voxygen alone, above 2× in every round.** Round ratios vs base were **2.85, 2.87, 2.16 and 2.39**; rounds 1–2 approached **2.9×** when the host had more spare CPU, while rounds 3–4 dropped to 2.16–2.39× under heavier background load. **3× was not reached in this session**; x2 is consistent and ~2.9× is the observed best case on this shared 12-thread host.
- **Why C2ME depth matters:** with 10 threads, C2ME pipelines several worldgen stages per chunk, so 64 in flight (the old formula gave 50 for 10 threads) left the pipeline underfilled. The new `threads × 12` target gives 96 for 8 threads, 120 for 10 and 128 (cap) for 12. C2ME still executes Minecraft's vanilla generator and datapack logic; Voxygen only supplies FULL chunk tickets and tracks completion.
- **Comparison with the 3.2.0 benchmark (section 2):** that earlier session recorded base 37.02, Voxygen 3.2.0 38.63, C2ME default 46.91 and C2ME 8 threads 57.36 chunks/s. Host load and the C2ME limit differed, so absolute rates are not directly comparable across sections; the interleaved ratios inside each section are the valid comparisons. In section 1, Voxygen alone moved from "within noise" to +20.6%, and C2ME 10 threads reached 2.62× base.

### Tuning checks (not part of the medians)

These shorter runs (20–25 s) were sequential and span different host-load states; they only guided the 3.3.0 defaults and are not used for the headline ratios.

| Check | Measured chunks/s |
|---|---|
| 3.3.0 vanilla path, active limit 20 → 40 → 80 (25 s runs) | 30.8 → 35.1 → 37.2 |
| 3.3.0 + C2ME 8 threads, active limit 40 → 64 → 96 (20 s runs) | 49.8 → 64.5 → 78.9 |
| 3.3.0 auto-tune, one 20 s run each in a fast-host batch (base 44.7–44.0, 3.3.0 limit 64 = 55.2) | C2ME default (4 threads, limit 48) 74.8; 8 threads (96) 109.3; 10 threads (120) 121.8; 12 threads (128) 108.2; 8 threads manual 128 = 115.4 |
| 3.3.0 + C2ME 10 threads, active 128 vs 160 (25 s runs on a slower host, base 35.8) | 84.8 vs 82.4; 8 threads active 160 = 80.6 |

- Raising the vanilla limit from 20 to 64 recovers idle generation gaps; beyond ~80 tasks on this host the gain flattens, so 64 is the new default.
- C2ME keeps improving up to ~96–128 queued chunks; 160 gave no further gain and only increases memory use, hence the 128 cap.
- 12 C2ME threads (cap 128) was slower than 10 threads (120) on this 12-logical-core host in the fast-host batch, likely from thread contention. On a 12-core machine, `globalExecutorParallelism = 8` to `10` is the recommended range. C2ME's default parallelism is computed from CPU count and heap; under `-Xmx3G` it is only 4 threads, which is why the 10-thread figures require editing `config/c2me.toml`.

### Not measured in game

- No Voxy or Tellus jar was installed on the benchmark server, so Voxy ingestion/rendering, client FPS and C2ME + Tellus remain untested in game.
- C2ME's default parallelism depends on CPU count and heap. The 10-thread figure uses a `globalExecutorParallelism = 10` override in `config/c2me.toml`; results on other hardware and with a larger heap will differ.
- No GUI client was used. Throughput is counted from the persisted `voxy_gen_*.bin` chunk count on a dedicated server with an unmodded bot.

### Reproduction sketch

1. Install a Fabric 1.21.11 server (Loader 0.18.3) with Fabric API 0.141.1; set `online-mode=false`, `level-seed=424242`, `view-distance=4`, `simulation-distance=4`, `allow-nether=false`, `spawn-protection=0`.
2. Start it once with only Fabric API, join with a Mineflayer 4.39.1 bot, wait 15 s, stop, and keep the world as a template (remove any `voxy_gen_*.bin`).
3. For each run: copy the template, clear `config/`, put the tested jar (plus C2ME if applicable) in `mods/`, start the server with `-Xms1G -Xmx3G`, join an unmodded bot, wait 35 s after spawn, send `stop`, and read the big-endian chunk count from the first 4 bytes of `world/voxy_gen_*.bin`.
4. Interleave four configurations over four rounds and take the median of each. Use `maxActiveTasks=64` for Voxygen 3.3.0 (new default; the base has its own 20 default). For the C2ME 10-thread series, let C2ME generate `config/c2me.toml` once, then set `globalExecutorParallelism = 10` for those runs. Check the startup log for the `C2ME detected ... (executor parallelism: N, active task limit: M)` line (`64` for the default 4-thread series, `120` for 10 threads).

## 2. 3.2.0 benchmark (previous; superseded by section 1)

### Protocol

- Dedicated Fabric server: **Minecraft 1.21.11**, Fabric Loader 0.18.3, Fabric API 0.141.1, Temurin **JDK 21** (build 21.0.12.1), `-Xms1G -Xmx3G`.
- Only Fabric API and the tested mod jar (plus C2ME for the C2ME runs) are installed. No Voxy, no Tellus, no other mod.
- Jars under test:
  - **Voxy base:** official Modrinth release `Voxy World Gen V2-1.21.11-2.2.4.jar` (`Voxy World Gen V2` 2.2.4, SHA-256 `496ec80b5e36040b8d531b82efff85b8e48611f83970b5a6605e999d6ab2e248`).
  - **Voxygen:** `voxygen-evolved-1.21.11-3.2.0.jar` (SHA-256 `f6b4ec4ecbb8735dd6efb59c95564243a0c560ae4c0427ac90666a88277f8b59`).
  - **C2ME:** `c2me-fabric-mc1.21.11-0.3.6.0.0.jar` (0.3.6.0.0+1.21.11, SHA-256 `0f058d35605fcccdf197e5a90774034ae6ecdf273f34c315ddcd48f50631ddff`).
- One pre-generated **template world** (seed `424242`, normal overworld, `view-distance=4`, `simulation-distance=4`, `online-mode=false`, `spawn-protection=0`, `allow-nether=false`) was created once with Fabric API only. Every run starts from a fresh copy of that template with `world/voxy_gen_*.bin` removed.
- A headless **Mineflayer 4.39.1** bot named `BenchBot` (Minecraft 1.21.11, offline auth) joins at world spawn `(9.50, 111.00, 8.50)`. It does not install or announce any Voxygen channel, so it behaves like an unmodded client.
- The generation window starts when the bot spawns and lasts **35 s**. The server is then stopped with `/stop`. Throughput is the big-endian chunk count in the first 4 bytes of `world/voxy_gen_minecraft_dimension _ minecraft_overworld.bin` divided by the measured window (35.000–35.094 s).
- Fresh default config per run: `generationRadius=128`, `maxActiveTasks=20`. Voxygen's `c2meAutoTune` stays at its default `true`.
- **C2ME default series:** C2ME generates its own `config/c2me.toml` (`version = 3`, `globalExecutorParallelism = "default"`). Under `-Xmx3G` on this 12-core host, C2ME evaluates this to **4 threads**; Voxygen's auto-tune keeps the effective limit at `max(20, 4 × 5) = 20`. The startup log confirmed `C2ME detected (0.3.6.0.0+1.21.11) ... (executor parallelism: 4, active task limit: 20)` on every default-series run.
- **C2ME 8-thread series:** the same generated config with `globalExecutorParallelism = 8`; Voxygen raises the effective limit to **40**. Startup logs confirmed `(executor parallelism: 8, active task limit: 40)` on every 8-thread run.
- **4 runs per configuration (16 runs total), interleaved** in 4 rounds of 35 s with rotating order: round 1 base → Voxygen → C2ME default → C2ME 8 threads; round 2 C2ME 8 threads → base → Voxygen → C2ME default; round 3 C2ME default → C2ME 8 threads → base → Voxygen; round 4 base → Voxygen → C2ME default → C2ME 8 threads.
- The host was **not idle**: desktop applications (Freebuff, Firefox, etc.) were using CPU during the session, so absolute throughput moved between minutes. Interleaving spreads that drift across configurations; medians and full ranges are reported. Zero `Can't keep up` warnings and zero non-Starlight errors occurred in all 16 runs.

### Raw runs

| Configuration | Round | Completed chunks | Window | Chunks/s |
|---|---:|---:|---:|---:|
| Voxy World Gen V2 2.2.4 (base) | 1 | 1,844 | 35.016 s | 52.66 |
| | 2 | 1,243 | 35.000 s | 35.51 |
| | 3 | 1,319 | 35.047 s | 37.64 |
| | 4 | 1,274 | 35.000 s | 36.40 |
| **Voxy 2.2.4 median** | | **1,296.5** | | **37.02** |
| Voxygen Evolved 3.2.0, no C2ME | 1 | 1,664 | 35.000 s | 47.54 |
| | 2 | 1,280 | 35.000 s | 36.57 |
| | 3 | 1,280 | 35.094 s | 36.47 |
| | 4 | 1,424 | 35.000 s | 40.69 |
| **Voxygen 3.2.0 median** | | **1,352** | | **38.63** |
| Voxygen 3.2.0 + C2ME default (4 threads, limit 20) | 1 | 1,620 | 35.000 s | 46.29 |
| | 2 | 1,612 | 35.031 s | 46.02 |
| | 3 | 1,664 | 35.016 s | 47.52 |
| | 4 | 1,872 | 35.000 s | 53.49 |
| **Voxygen + C2ME default median** | | **1,642** | | **46.91** |
| Voxygen 3.2.0 + C2ME 8 threads (limit 40) | 1 | 2,061 | 35.000 s | 58.89 |
| | 2 | 1,992 | 35.000 s | 56.91 |
| | 3 | 2,025 | 35.031 s | 57.81 |
| | 4 | 1,948 | 35.047 s | 55.58 |
| **Voxygen + C2ME 8 threads median** | | **2,008.5** | | **57.36** |

### Results

| Comparison | Median ratio | Change |
|---|---:|---:|
| Voxygen 3.2.0 vs Voxy 2.2.4 | 1.04× | +4.3%, **within run-to-run noise** |
| Voxygen + C2ME default vs Voxy 2.2.4 | 1.27× | **+26.7%** |
| Voxygen + C2ME default vs Voxygen 3.2.0 | 1.21× | +21.4% |
| Voxygen + C2ME 8 threads vs Voxy 2.2.4 | 1.55× | **+54.9%** |
| Voxygen + C2ME 8 threads vs Voxygen 3.2.0 | 1.49× | +48.5% |
| Voxygen + C2ME 8 threads vs C2ME default | 1.22× | +22.3% |

- **Voxy base vs Voxygen alone:** no measurable winner without C2ME. The medians differ by +4.3% in favor of Voxygen, but the per-round pairs do not agree: round ratios (Voxygen / base) were **0.90, 1.03, 0.97 and 1.12**, and the two ranges overlap widely (base 35.51–52.66; Voxygen 36.47–47.54). Voxygen Evolved 3.2.0 is therefore **not** measurably faster than the official Voxy World Gen V2 2.2.4 release on the vanilla path in this test.
- **Why this differs from the earlier 1.46× claim:** the previous benchmark compared Voxygen Evolved **3.1.0 against the older internal 3.0.0 jar** in a different harness (section 3). Official Voxy World Gen V2 **2.2.4** is the published release before the upstream networking refactor and performed at a level similar to (or slightly above) Voxygen 3.2.0 alone here.
- **C2ME** keeps Minecraft's vanilla generator and datapack behaviour; the gain comes from C2ME running vanilla generation stages in parallel while Voxygen supplies queued FULL chunk tickets and raises its limit to match. The default C2ME gain is consistent: **+27%** over the base median in the interleaved series, and +19% over base in a separate sequential 3-run batch (below). The 8-thread gain depends on free CPU: **+55%** over base in this shared-host series, and up to about 2× in a lighter-load single probe (below).

### Host load and supporting runs

The absolute speed of this host changed during the session because other applications were running. Two extra observations help interpret the spread:

- **Sequential 3-run batch earlier in the session** (not interleaved): base 39.39 / 39.43 / 39.54 → median **39.43 chunks/s**; Voxygen 36.57 / 37.49 / 37.44 → median **37.44** (−5.0% vs base); C2ME default 46.89 / 46.13 / 49.26 → median **46.89** (+18.9% vs base); C2ME 8 threads 60.86 / 65.83 / 62.29 → median **62.29** (+58.0% vs base). This agrees with the interleaved result: base and Voxygen are close (base slightly ahead here), C2ME default is ~20–27% ahead of base, and the 8-thread gain grows when the CPU is less busy.
- **Single lighter-load probe** (one run per configuration, not part of the medians): base 52.46, Voxygen 50.33, C2ME default 65.77, C2ME 8 threads **104.64 chunks/s** (2.0× base). It shows that the 8-thread series can scale much further when the host has idle cores, but it is not a controlled 4-run median.
- In all runs, C2ME logs its usual non-fatal `ClassNotFoundException` warning for Starlight's `ca.spottedleaf.starlight.common.thread.SchedulingUtil` when Starlight is absent. No Voxygen errors occurred.

### Not measured in game

- No Voxy or Tellus jar was installed on the benchmark server, so Voxy ingestion/rendering, client FPS and C2ME + Tellus remain untested in game.
- C2ME's default parallelism depends on CPU count and heap. The 8-thread figure uses a `globalExecutorParallelism = 8` override in `config/c2me.toml`; results on other hardware and with a larger heap will differ.
- No GUI client was used. Throughput is counted from the persisted `voxy_gen_*.bin` chunk count on a dedicated server with an unmodded bot.

### Reproduction sketch

1. Install a Fabric 1.21.11 server (Loader 0.18.3) with Fabric API 0.141.1; set `online-mode=false`, `level-seed=424242`, `view-distance=4`, `simulation-distance=4`, `allow-nether=false`, `spawn-protection=0`.
2. Start it once with only Fabric API, join with a Mineflayer 4.39.1 bot, wait 15 s, stop, and keep the world as a template (remove any `voxy_gen_*.bin`).
3. For each run: copy the template, clear `config/`, put the tested jar (plus C2ME if applicable) in `mods/`, start the server with `-Xms1G -Xmx3G`, join an unmodded bot, wait 35 s after spawn, send `stop`, and read the big-endian chunk count from the first 4 bytes of `world/voxy_gen_*.bin`.
4. Interleave four configurations over four rounds and take the median of each. For C2ME 8 threads, let C2ME generate `config/c2me.toml` once, then set `globalExecutorParallelism = 8` for those runs. Check the startup log for the `C2ME detected ... (executor parallelism: N, active task limit: M)` line.

## 3. Historical runs (old harness; superseded)

These measurements predate sections 1–2. They used a different template world and sequential (non-interleaved) runs, so their absolute numbers are not directly comparable to section 1.

### 3.0.0 vs 3.1.0 vanilla path

| Version | Runs (chunks/s) | Median | Median chunks per 35 s | Speedup |
|---|---|---:|---:|---:|
| Voxygen Evolved 3.0.0 (internal pre-3.1.0 jar) | 31.77 / 29.79 / 29.05 | **29.79** | 1,043 | — |
| Voxygen Evolved 3.1.0 | 41.60 / 43.43 / 43.88 | **43.43** | 1,520 | **1.46× (+45.8%)** |

- In that comparison, 3.0.0 serialized and sent LOD data for every nearby chunk even to an unmodded client: about 5,000–5,600 packets / 127–142 MB per 35 s run, versus 0 packets in 3.1.0 after checking `ServerPlayNetworking.canSend` first. In a separate radius-10 modded-channel test, packets fell from 2,766 / 68.6 MB to 1,710 / 36.7 MB (−38% packets, −46% bytes), with both runs completing 464 chunks.
- 3.1.0 also fixed in-flight batch accounting, blocked on the semaphore for up to 500 ms instead of polling every 50 ms, and reused serialization buffers. The official 2.2.4 base in section 1 does not behave like the internal 3.0.0 jar: against 2.2.4, Voxygen 3.2.0 alone is not measurably faster in the new interleaved test.

### First C2ME series (sequential, 3 runs each)

| Configuration | Effective limit | Median chunks/s | Runs (chunks/s) |
|---|---:|---:|---|
| Voxygen Evolved 3.2.0, no C2ME | 20 | 43.43 | 43.43 (1 run) |
| + C2ME, default parallelism 4 (`-Xmx3G`) | 20 | 62.00 | 63.09 / 58.06 / 62.00 |
| + C2ME, parallelism 8 | 40 | 82.97 | 82.97 / 80.20 / 87.89 |
| + C2ME, parallelism 10 | 50 | 86.89 | 89.31 / 82.29 / 86.89 |

That series used the old template and a different host-load state. A 64-task tuning check (parallelism 8: median 74.94; parallelism 10: median 92.28) did not support always using 64 tasks, so 3.2.0 kept `C2ME threads × 5` capped at 64 (3.3.0 replaces this with `C2ME threads × 12` capped at 128). The earlier C2ME integration also exposed a shutdown race (`NullPointerException` in `ChunkGenerationManager.whenCompleteAsync(..., server)`), fixed in 3.2.0 and absent from all section 1 runs.

## 4. Tellus fast path and VoxyGen reference

The Tellus Rust path was not changed in 3.1.0, 3.2.0 or 3.3.0. The results below are the 3.0.0 measurements kept for reference. They use different inputs and are **not** directly comparable to the vanilla server numbers above.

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
