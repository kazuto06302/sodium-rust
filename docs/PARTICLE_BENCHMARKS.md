# Rust Particle Benchmarks

Minecraft 26.3 / Fabric — branch `26.3`

## Measurement scope

The benchmark now reports two separate CPU-side measurements:

- **rustCompute**: time spent inside Rust updating the particle buffer, measured by the native benchmark entry point. It excludes Rust mutex acquisition and Java-side JNI array downloads.
- **javaSync**: time spent downloading positions, velocities, ages and IDs through JNI, then applying the snapshot to Java particle objects and reconciling expired IDs.

Neither metric includes Minecraft's ParticleEngine rendering, GPU submission, shader work, or frame presentation. Rendering performance must be evaluated separately by comparing in-game FPS/frame time with the same scene and particle count.

Each logged average/max is calculated over 20 client ticks.

## Historical combined synchronization measurements

These were collected before compute and Java synchronization were separated. They measure Rust update + JNI download + Java state synchronization as one combined path.

| Particles | Average (ms) | Maximum (ms) | Samples |
|---:|---:|---:|---:|
| 256 | 0.1948 | 0.3474 | 20 |
| 256 | 0.0873 | 0.1614 | 20 |
| 1,024 | 0.1552 | 0.2842 | 20 |
| 1,024 | 0.1850 | 0.3303 | 20 |
| 1,024 | 0.2332 | 0.7678 | 20 |
| 1,024 | 0.1769 | 0.2368 | 20 |
| 10,000 | 1.7403 | 2.6595 | 20 |
| 10,000 | 2.0103 | 2.7594 | 20 |
| 10,000 | 2.0793 | 2.7720 | 20 |
| 10,000 | 1.7746 | 2.2227 | 20 |

## Historical averages

| Particles | Mean of recorded combined averages (ms) |
|---:|---:|
| 256 | 0.1411 |
| 1,024 | 0.1876 |
| 10,000 | 1.9011 |

## New separated benchmark format

After building the updated client, collect lines similar to:

```text
Rust particle benchmark: active=10000, tracked=10000, rustComputeAvg=... ms, rustComputeMax=... ms, javaSyncAvg=... ms, javaSyncMax=... ms, samples=20
```

At 10,000 particles, capture several consecutive lines. Also note the in-game FPS (or frame-time display) while the particles are visible, and compare it against the same world/view with the particle demo disabled or absent. Keep resolution, render distance, shader settings and camera position consistent.

## Interpretation

- Low `rustCompute` with high `javaSync` indicates JNI transfer / Java bookkeeping is the next CPU-side bottleneck.
- High `rustCompute` indicates the native simulation itself needs profiling or algorithmic optimization.
- Both low with poor FPS points toward standard ParticleEngine rendering, GPU work, or other client rendering costs.
- These are in-game measurements, not controlled microbenchmarks. World state, warm-up, background activity and frame load can affect results.


## Separated measurements — 10,000 particles

Collected on 2026-12-12 with the separated benchmark implementation. Each row represents 20 client ticks.

| Run | Rust compute avg (ms) | Rust compute max (ms) | Java sync avg (ms) | Java sync max (ms) | Samples |
|---:|---:|---:|---:|---:|---:|
| 1 | 0.0866 | 0.1630 | 2.1701 | 3.3170 | 20 |
| 2 | 0.0911 | 0.2085 | 1.8930 | 2.4978 | 20 |
| 3 | 0.0867 | 0.1171 | 2.3715 | 3.9438 | 20 |
| 4 | 0.0869 | 0.1969 | 2.2813 | 3.6748 | 20 |
| **Mean of run averages** | **0.0878** | — | **2.1790** | — | — |
| **Highest observed maximum** | — | **0.2085** | — | **3.9438** | — |

### Interpretation of this run

- Rust's in-buffer update is approximately 0.088 ms on average for 10,000 particles.
- Java-side download, object synchronization and ID reconciliation take approximately 2.179 ms on average.
- The measured Java synchronization path is roughly 24.8 times the Rust compute time. This comparison is indicative, not a complete end-to-end CPU profile.
- The current evidence points to Java/JNI synchronization and per-particle object handling as the next CPU-side optimization target, rather than the Rust integration itself.
- FPS/frame-time measurements were not supplied, so the rendering bottleneck has not yet been isolated. These CPU timings do not include ParticleEngine rendering.

## Next steps

1. Collect separated compute and Java synchronization measurements at 10,000 particles.
2. Record FPS/frame time under the same view.
3. If rendering dominates, prototype a dedicated batched renderer rather than creating one vanilla Particle object per particle.


## After removing per-tick active-ID HashSet — 10,000 particles

Collected on 2026-12-12 after replacing the per-tick `HashSet<Long>` with per-particle update markers. Each row represents 20 client ticks.

| Run | Rust compute avg (ms) | Rust compute max (ms) | Java sync avg (ms) | Java sync max (ms) | Samples |
|---:|---:|---:|---:|---:|---:|
| 1 | 0.0882 | 0.1312 | 1.4356 | 2.0357 | 20 |
| 2 | 0.0773 | 0.1339 | 1.3924 | 1.9787 | 20 |
| 3 | 0.0709 | 0.2292 | 1.1208 | 1.5194 | 20 |
| 4 | 0.0691 | 0.0846 | 1.2891 | 1.7630 | 20 |
| **Mean of run averages** | **0.0764** | — | **1.3095** | — | — |
| **Highest observed maximum** | — | **0.2292** | — | **2.0357** | — |

### Interpretation

- Java sync average decreased from the previous separated baseline of 2.1790 ms to 1.3095 ms, an improvement of approximately 39.9%.
- Rust compute remains very low at approximately 0.0764 ms on average.
- The result supports removing the per-tick active-ID HashSet as a useful optimization. The remaining Java sync cost still includes two JNI download calls, map lookups, particle state updates and expiry reconciliation.
- No FPS/frame-time data was supplied; rendering performance remains unmeasured.

## Updated next steps

1. Re-measure the combined JNI snapshot download at 10,000 particles and verify that IDs remain aligned with state after particle expiry/compaction.
2. Add the planned configurable settings system (particle limits, parallel threshold, gravity, lifetime, size/color, spawn rate and benchmark/debug logging).
3. Prototype dedicated GPU batch rendering and compare frame time against vanilla ParticleEngine.


### Additional repeat session — 10,000 particles

A second session was collected on 2026-12-12 with the same HashSet-free implementation. Each row represents 20 client ticks.

| Run | Rust compute avg (ms) | Rust compute max (ms) | Java sync avg (ms) | Java sync max (ms) | Samples |
|---:|---:|---:|---:|---:|---:|
| 1 | 0.0831 | 0.1666 | 2.8741 | 36.2461 | 20 |
| 2 | 0.0839 | 0.1524 | 1.3804 | 1.9385 | 20 |
| 3 | 0.0741 | 0.1600 | 1.3458 | 2.5006 | 20 |
| 4 | 0.0643 | 0.0790 | 1.0244 | 1.2659 | 20 |
| **Mean of run averages** | **0.0764** | — | **1.6562** | — | — |
| **Highest observed maximum** | — | **0.1666** | — | **36.2461** | — |

The first run contains a large Java-sync outlier (36.2461 ms maximum), which raises the session mean. Excluding that first run, the remaining three Java-sync averages have a mean of **1.2502 ms**. This is useful as a view of steady-state behavior, but the outlier must remain in the recorded results rather than being discarded.

## Combined JNI snapshot implementation

The download path now uses one JNI entry point to copy positions, velocities, ages and stable 64-bit IDs while holding a single native buffer lock. The previous individual download methods remain available, while the active manager path calls the combined snapshot method. The benchmark's `javaSync` interval includes this combined JNI call and the existing Java object synchronization/reconciliation work. Performance improvement is not assumed until measured on the same 10,000-particle workload.


## Combined JNI snapshot measurements — 10,000 particles

Collected on 2026-12-12 after switching the active manager path to the single-call JNI snapshot download. Each row represents 20 client ticks.

| Run | Rust compute avg (ms) | Rust compute max (ms) | Java sync avg (ms) | Java sync max (ms) | Samples |
|---:|---:|---:|---:|---:|---:|
| 1 | 0.0731 | 0.0930 | 1.5042 | 2.6306 | 20 |
| 2 | 0.0911 | 0.1573 | 1.4880 | 2.1213 | 20 |
| 3 | 0.0892 | 0.1368 | 1.5130 | 1.9686 | 20 |
| 4 | 0.1052 | 0.4140 | 1.4487 | 2.1352 | 20 |
| **Mean of run averages** | **0.0897** | — | **1.4885** | — | — |
| **Highest observed maximum** | — | **0.4140** | — | **2.6306** | — |

### Interpretation

- Rust compute remains below 0.11 ms on average for this workload.
- Java sync averaged 1.4885 ms. This is about 13.7% higher than the previous four-run HashSet-free mean of 1.3095 ms, and about 19.0% higher than the 1.2502 ms mean of the three non-outlier runs in the repeat session.
- Therefore, this session does **not** demonstrate a Java-sync speedup from combining the JNI snapshot call. The single-call path still simplifies the transfer boundary and reduces native lock acquisitions, but the observed end-to-end sync time is dominated by additional work or normal run-to-run variation; more controlled repeated measurements are needed before drawing a performance conclusion.
- The Rust compute average is slightly higher than the earlier HashSet-free mean of 0.0764 ms, but remains negligible relative to Java sync.
- FPS/frame-time data was not supplied, so rendering performance remains unmeasured.

## Static Java renderer baseline — Minecraft 26.3

Use the dedicated render-only baseline to compare the Java ParticleEngine path without particle motion or expiry removing particles from the camera view:

```text
/sodiumrust particle stop
/sodiumrust particle benchmark count 10000 render
```

This creates Java `SingleQuadParticle` instances distributed in a compact plane in front of the player. Their tick method is intentionally a no-op, so their positions and lifetime remain stable until the benchmark is stopped. The normal Java ParticleEngine extraction, grouping, vertex building and execution path remains active and is measured by the Java render profiler.

Collect several consecutive `Java ParticleEngine render profile` lines after warm-up. Stop with:

```text
/sodiumrust particle stop
```

For the Rust custom-renderer comparison, run `/sodiumrust particle renderer provider 10000` under the same camera, resolution and shader settings. These profiles are CPU-side measurements; GPU/frame-time measurements should still be considered separately.

## One-command Java/Rust render comparison

Run both renderers in parallel with a fixed, non-moving particle layout:

```text
/sodiumrust particle benchmark compare
```

The default runs 10,000 Java ParticleEngine particles and 10,000 Rust-rendered particles (20,000 total). To choose the count per renderer:

```text
/sodiumrust particle benchmark count 10000 compare
```

Both particle sets use the same deterministic positions in front of the camera. Java particles do not tick or expire during the test; Rust particles use zero velocity and zero gravity. The Java and Rust renderer profiles are emitted independently every 30 frames. Stop both with:

```text
/sodiumrust particle stop
```

Because both renderers run in the same scene, this is a concurrent comparison and the total particle load is twice the requested count. Compare the per-renderer CPU profile phases; do not treat the GPU transfer timing as directly equivalent to Java's execute phase.

### Transfer timing breakdown

The Rust render profile additionally reports:
- `uploadDrawsToBuffersAvg`: total CPU time inside Minecraft's `StagedVertexBuffer.uploadDrawsToBuffers`.
- `poolAcquireAvg`: time spent acquiring/reusing GPU buffers during the complete staged upload.
- `writeToBufferAvg` / `copyToBufferAvg`: time spent inside Renderpearl command-encoder buffer write/copy calls, with call counts.
- `transferOtherAvg`: the part of `uploadDrawsToBuffersAvg` not accounted for by the measured write/copy calls.

These are CPU wall-clock timings, not GPU execution timestamps. Pool acquisition is measured over the full `StagedVertexBuffer.upload()` call and can occur outside `uploadDrawsToBuffers`, so it is reported separately and must not be subtracted from that method's time. The new instrumentation is diagnostic only; it does not change buffer allocation or transfer behavior.


## Aligned Java/Rust renderer profile — 2026-12-14

Collected with `/sodiumrust particle benchmark count 10000 compare` on Minecraft 26.3, branch `26.3`.

### Conditions

- Java ParticleEngine renderer: 10,000 particles.
- Rust custom renderer: 10,000 particles.
- Both profilers: 60 warm-up frames followed by 120 measured frames.
- Java and Rust render simultaneously in the same scene (20,000 particles total).
- Values below are CPU-side phase timings. They are not GPU execution times or FPS measurements.

### Java vs Rust

| Metric | Java (ms) | Rust (ms) | Rust reduction |
|---|---:|---:|---:|
| Average | 4.1521 | 1.5248 | 63.3% |
| Median | 4.0320 | 1.4835 | 63.2% |
| P95 | 4.9726 | 1.8545 | 62.7% |
| Maximum | 6.0036 | 2.7865 | 53.6% |

Rust's measured average was approximately 2.72x lower than Java's. This is a comparison of the profiled CPU phase sums, not a claim of a 2.72x FPS increase. The phase scopes are aligned as corresponding renderer-work sums, but are not identical call paths:

- Java total = Extract + PrepareGroup + FinishPrepare + ExecuteGroup. BuildLayer is a diagnostic subset of PrepareGroup and is not added again.
- Rust total = Snapshot + Geometry Compute + Vertex Write + Finalize + Transfer + Upload Other + Submit.

### Rust phase breakdown

Rust measured total average: **1.5248 ms**.

| Phase | Average (ms) | Share of measured total |
|---|---:|---:|
| Snapshot | 0.1322 | 8.7% |
| Geometry Compute | 0.2838 | 18.6% |
| Vertex Write | 0.5443 | 35.7% |
| Finalize | 0.0042 | 0.3% |
| Transfer | 0.5221 | 34.2% |
| Upload Other | 0.0036 | 0.2% |
| Submit | 0.0345 | 2.3% |
| **Measured total** | **1.5248** | **100.0%** |

Percentages are rounded and calculated from phase averages divided by the measured-total average.

### Rust phase distribution

| Phase | Median (ms) | P95 (ms) | Maximum (ms) |
|---|---:|---:|---:|
| Snapshot | 0.1219 | 0.1881 | 0.2925 |
| Geometry Compute | 0.2638 | 0.3734 | 0.7494 |
| Vertex Write | 0.5194 | 0.6736 | 1.0406 |
| Finalize | 0.0034 | 0.0066 | 0.0316 |
| Transfer | 0.5121 | 0.6427 | 0.8947 |
| Submit | 0.0304 | 0.0523 | 0.1028 |
| **Measured total** | **1.4835** | **1.8545** | **2.7865** |

### Transfer diagnostics

| Diagnostic | Average (ms) |
|---|---:|
| copyToBuffer | 0.1220 |
| stagingMap | 0.0040 |
| vertexStagingCopy | 0.0946 |
| sortedIndexWrite | 0.2021 |
| encoderCreate | 0.0003 |
| Upload Other | 0.0036 |

These diagnostic subphases are nested or cover related parts of the upload path; do not add them together as independent costs or add them again to the measured total.

- Buffer pool: 360 acquisitions, 360 reuses, **100.0% reuse rate**.
- Vertex staging bytes: 131,250 KB across the 120 measured frames.
- Encoder create / staging map / vertex staging copy / sorted index write: 120 calls each.
- copyToBuffer: 240 calls; writeToBuffer: 0 calls.

### Interpretation and optimization baseline

- Vertex Write is the largest measured Rust phase at **0.5443 ms (35.7%)**.
- Transfer is close behind at **0.5221 ms (34.2%)**.
- Together they account for approximately **69.9%** of Rust's measured CPU phase time.
- Geometry Compute accounts for 18.6%; Snapshot accounts for 8.7%.
- Buffer-pool reuse is already 100%, so pool reuse is not a current optimization target.
- The next investigation is Vertex Write: inspect per-vertex API calls, repeated attribute conversion/setting, array access and temporary allocations. Preserve vertex count, visual output, Minecraft's standard RenderPipeline, and Iris/Sodium compatibility.
- No optimization is justified by this single profile alone; use these values as the before-change baseline and re-run the same workload after each isolated change.
- GPU execution and FPS were not measured by this profile.

### Baseline values for follow-up comparisons

| Metric | Baseline |
|---|---:|
| Particle count per renderer | 10,000 |
| Warm-up / measured frames | 60 / 120 |
| Rust measured total average | 1.5248 ms |
| Rust Vertex Write average | 0.5443 ms |
| Rust Transfer average | 0.5221 ms |
| Rust Geometry Compute average | 0.2838 ms |
| Java measured total average | 4.1521 ms |


## Command organization

All particle-related test and benchmark commands are grouped under the `/sodiumrust particle` root.

| Command | Purpose |
|---|---|
| `/sodiumrust particle benchmark vanilla` | Java/ParticleEngine simulation baseline |
| `/sodiumrust particle benchmark rust` | Rust simulation with Java ParticleEngine-backed particles |
| `/sodiumrust particle benchmark render` | Static Java ParticleEngine render baseline |
| `/sodiumrust particle benchmark compare` | Concurrent 10,000 Java + 10,000 Rust renderer comparison |
| `/sodiumrust particle benchmark <count> vanilla\|rust\|render\|compare` | Same benchmark modes with a custom count (1–100,000) |
| `/sodiumrust particle renderer test <count>` | Rust custom-renderer visual test |
| `/sodiumrust particle renderer provider <count>` | Fabric particle-provider integration test |
| `/sodiumrust particle stop` | Stop the active particle test/benchmark and clear its particles |

The previous top-level `/sodiumrust benchmark ...` and `/sodiumrust renderer ...` paths have been consolidated into this namespace. Update old command examples accordingly.


## Final renderer optimization experiment — 2026-12-14 (rejected)

The final experiment fused Rust-side geometry calculation and Java vertex emission into one loop, replacing the separate `geometry` and `vertexWrite` profile phases with `geometryAndVertexWrite`. It was tested with 10,000 particles per renderer, 60 warm-up frames and 120 measured frames, with Java and Rust running concurrently (20,000 total particles).

| Run | Rust snapshot avg (ms) | Geometry + vertex write avg (ms) | Transfer avg (ms) | Rust measured total avg (ms) | Java measured total avg (ms) |
|---:|---:|---:|---:|---:|---:|
| 1 | 0.2920 | 1.7734 | 1.0943 | 3.2439 | 6.6349 |
| 2 | 0.2859 | 1.5884 | 1.0423 | 2.9934 | 6.7798 |

The experiment did not demonstrate an improvement against the aligned pre-experiment baseline (Rust total 1.5248 ms; geometry 0.2838 ms + vertex write 0.5443 ms; transfer 0.5221 ms). The Java renderer was also slower in this session, indicating substantial run-to-run system load variation. The fused implementation was reverted; the maintained implementation retains the separate geometry and vertex-write stages. These results are recorded as a rejected experiment, not as a new performance baseline. The profile phase definitions differ, so the fused geometry/write value is not a directly comparable sum of independently measured phases.

The packed-ARGB color experiment was also rejected and reverted after it failed to show a repeatable improvement. The final particle optimization phase is closed; do not resume micro-optimizing this path without new profiling evidence or a newly identified bottleneck.
