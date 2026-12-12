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

## Next steps

1. Collect separated compute and Java synchronization measurements at 10,000 particles.
2. Record FPS/frame time under the same view.
3. If rendering dominates, prototype a dedicated batched renderer rather than creating one vanilla Particle object per particle.
