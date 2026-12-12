# Rust Particle Benchmarks

Minecraft 26.3 / Fabric — branch `26.3`

This document records in-game measurements from the Rust-managed particle demonstration.

## Measurement scope

The runtime benchmark measures the per-tick **Rust update + JNI download + Java particle-state synchronization** path.

It does **not** measure GPU time or the complete Minecraft particle-rendering cost. Particles are currently rendered through Minecraft's standard `ParticleEngine`, so these numbers must not be interpreted as end-to-end FPS or rendering benchmarks.

Each reported average/max is calculated over 20 samples.

## Results

| Rust-managed particles | Average sync time (ms) | Maximum sync time (ms) | Samples |
|---:|---:|---:|---:|
| 32 | Not recorded | Not recorded | — |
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

## Aggregated observations

Arithmetic mean of the recorded sample averages:

| Particle count | Mean of recorded averages (ms) |
|---:|---:|
| 256 | 0.1411 |
| 1,024 | 0.1876 |
| 10,000 | 1.9011 |

At 10,000 particles, the reported active and Java-tracked counts both remained at 10,000 during the measurements.

## Interpretation and limitations

- The measured synchronization path remained below 3 ms maximum in the recorded 10,000-particle samples.
- The 10,000-particle sync averages were approximately 1.74–2.08 ms.
- These measurements do not establish rendering performance. FPS, frame time, GPU utilization, and Java-side particle drawing cost have not yet been recorded.
- Results are in-game observations, not controlled microbenchmarks. World state, background activity, warm-up, and frame/render load may affect them.
- The 32-particle stage was used to validate functionality; no timing values were retained.

## Next measurements

1. Record FPS/frame time alongside sync time at 10,000 particles.
2. Separate simulation/JNI/sync cost from rendering cost.
3. Introduce a dedicated batched renderer before using very large particle counts as a rendering target.
