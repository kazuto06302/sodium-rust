# Custom Particle Renderer Migration

## Goal

Move Rust-managed particles off Minecraft's per-particle `Particle` object path while retaining Minecraft's standard rendering pipeline. The custom renderer is experimental and must not replace the existing ParticleEngine path until parity and compatibility tests pass.

## Non-goals

- Do not introduce custom GLSL programs or a private framebuffer.
- Do not call OpenGL directly.
- Do not depend on Sodium or Iris internals in the first implementation.
- Do not remove the existing vanilla-backed renderer or benchmark path during the prototype.
- Do not claim Iris compatibility merely because a Minecraft RenderPipeline is used.

## Target architecture

1. Rust owns simulation state: position, velocity, age, lifetime, and stable particle ID.
2. Rust exposes a compact render snapshot in a reusable native-to-Java transfer buffer.
3. Java uploads or copies the snapshot into a reusable GPU-facing vertex buffer in camera-relative coordinates.
4. The renderer submits geometry through Minecraft's public/standard RenderPipeline and the appropriate translucent particle render phase.
5. The normal Minecraft/Iris/Sodium frame lifecycle remains responsible for pipeline selection, shader-pack integration, and GPU state management wherever the public API permits.

## Migration stages

### Stage 0 — Baseline and contracts

- Preserve the current ParticleEngine implementation.
- Keep simulation benchmarks separate from render benchmarks.
- Record the supported Minecraft/Fabric/Sodium versions and the current vertex/pipeline API before implementing renderer hooks.

### Stage 1 — Render-data extraction

- Define the exact vertex attributes required by the current particle appearance: camera-facing quad, UV, per-particle size, RGBA color/alpha, rotation, sprite selection, light, and any required overlay data.
- Add a reusable snapshot path without allocating per-particle Java objects.
- Verify snapshot ordering, expired-particle removal, and camera-relative precision.

### Stage 2 — Renderer prototype

- [x] Add an opt-in render test that simulates particles in Rust without creating Minecraft `Particle` instances.
- [x] Extract the Rust position/age snapshot during `LevelExtractionEvents.END_EXTRACTION`.
- [x] Build camera-facing quads into a reusable `StagedVertexBuffer`.
- [x] Submit the test geometry after the classic translucent-terrain group through Minecraft's built-in `RenderPipelines.TRANSLUCENT_PARTICLE` pipeline.
- [x] Keep the existing ParticleEngine-backed benchmark path unchanged.
- [x] Replace the solid-color debug quads with a test sprite from the Minecraft particle atlas using the standard translucent particle pipeline.
- [x] Download each particle's actual lifetime and base fade-out on normalized remaining lifetime rather than a hard-coded 60-second value.
- [x] Add per-particle RGBA color/alpha and quad-size attributes to the native render snapshot.
- [x] Add per-particle quad rotation in radians and rotate the camera-facing basis vectors during vertex generation.
- [x] Add per-particle particle-atlas sprite indices, JNI snapshot transfer, and a Java setter for the fixed sprite palette.
- [ ] Validate the pass hook under Sodium and Iris, including OIT paths.

The current prototype is intentionally a render-path smoke test, not yet a full visual replacement for Minecraft particles. Its alpha now fades during the final 25% of each particle's actual lifetime. Run `/sodiumrust particle renderer test <count>` (1–100,000) to spawn camera-facing quads cycling through six valid Minecraft particle-atlas sprites (`glitter_0`, `flame`, `big_smoke_0`, `heart`, `critical_hit`, and `bubble`), driven directly by the Rust buffer. Stop it with `/sodiumrust particle stop`. The normal `/sodiumrust particle benchmark rust` and `vanilla` commands continue to exercise the existing ParticleEngine paths.


- Add an opt-in experimental renderer alongside the existing path.
- Use Minecraft's standard RenderPipeline and standard buffer submission APIs; do not create a private shader or framebuffer.
- Keep render-state setup and teardown within Minecraft's supported render lifecycle.
- Render a small fixed batch first, then scale to 10k and 100k.

### Stage 3 — Compatibility validation

Test at minimum:
- Vanilla renderer with no shader mod.
- Sodium without Iris.
- Iris with a built-in/default shader configuration.
- Iris with representative shader packs, including translucent particles and depth/fog effects.
- Resource reload, world change, pause/resume, and window resize.
- Other particle mods where practical.

If the standard pipeline does not expose a stable extension point for Iris, keep the custom renderer disabled when Iris is present rather than silently rendering outside the shader-pack pipeline.

### Stage 4 — Performance validation and migration

Measure separately:
- Rust simulation CPU time.
- Native snapshot transfer time.
- Java vertex packing time.
- Staged GPU-buffer upload time.
- Renderer submission CPU time.
- GPU/frame time and FPS in a controlled scene.

The custom renderer logs a 30-rendered-frame CPU profile while active:
- `snapshotAvg/max`: native render-snapshot capture, including JNI transfer.
- `vertexBuildAvg/max`: camera-relative quad generation and Java-side vertex packing.
- `uploadAvg/max`: time spent in `StagedVertexBuffer.upload()`.
- `submitAvg/max`: CPU time spent configuring and submitting the RenderPass draw.

These values are CPU-side timings only. They do not measure GPU execution time and must not be presented as GPU time or FPS improvements. GPU/frame-time comparison still requires a controlled in-game capture with the same scene, particle count, resolution, shader settings, and camera.

Only make the custom renderer the default after visual parity, compatibility, and end-to-end performance are demonstrated. Keep a fallback to the ParticleEngine path.

## Important correctness constraints

- Preserve the current vanilla path as a fallback.
- Avoid per-particle allocations in the render loop.
- Use camera-relative positions to avoid float precision loss at large world coordinates.
- Preserve translucency ordering where required; batching all particles into one buffer can change blending results.
- Respect the camera's interpolated position and frame partial tick.
- Rebuild or invalidate GPU resources on device/resource reload and close them on client shutdown.
- Do not access GPU resources from the Rust simulation thread; the current simulation and render integration remain client-thread coordinated until explicit thread ownership is designed.
- Iris compatibility must be verified in-game. Standard RenderPipeline usage is a strategy, not a guarantee.


## Position interpolation

The native particle buffer now retains both previous-tick and current positions. Before each simulation update, Rust copies current positions into the previous-position array; newly spawned particles initialize both arrays to their spawn position, and expiration compaction keeps the arrays aligned. The render snapshot transfers both arrays through JNI, and the renderer interpolates each XYZ component using Fabric's `LevelExtractionContext.deltaTracker().getGameTimeDeltaPartialTick(false)`. This keeps the simulation tick-based while smoothing rendered motion between ticks.

## Per-particle render attributes

The native buffer and reusable Java render snapshot now carry a half-size, RGBA color, and rotation (radians) for each particle. New particles currently default to the existing appearance: half-size `0.12`, opaque white, and `0.0` radians. The renderer applies the rotation to the camera-facing right/up basis before building the quad. These attributes are aligned during spawn, replacement, capacity growth, and expiration compaction. Size, color, rotation, and sprite selection can be changed for the active batch through `ParticleBuffer.setSizes(float[])`, `setColors(float[])`, `setRotations(float[])`, `setSpriteIndices(int[])`, or the enum-based `setSprites(ParticleSprite[])`. Sizes are positive half-sizes in world units; colors are packed RGBA floats (four values per particle, each in [0, 1]); rotations are radians. Each array must exactly match the active particle count (or four times that count for RGBA). The fixed palette is `ParticleSprite.GLITTER`, `FLAME`, `SMOKE`, `HEART`, `CRIT`, and `BUBBLE`, mapped to `glitter_0`, `flame`, `big_smoke_0`, `heart`, `critical_hit`, and `bubble` in the particle atlas. User-defined sprite registration remains future work.


## Spawn-time render attributes

The native buffer supports an attribute-aware batch spawn call. A batch can provide
per-particle half-size, packed RGBA color, rotation in radians, and sprite palette index
alongside position, velocity, and lifetime. Rust validates the attributes before appending
the batch, then initializes simulation and render data together in one JNI/native call.
This avoids spawning default particles and issuing separate attribute setter calls.

Java API:
`ParticleBuffer.spawnBatch(positions, velocities, lifetimes, sizes, rgbaColors, rotations, spriteIndices)`
or the overload accepting `ParticleSprite[]`.

The renderer test command now exercises this spawn-time initialization path. The existing
default-attribute spawn API remains available and unchanged.


## Opt-in runtime emission API

`net.kztmc.sodiumrust.particle.RustParticleEmitter` exposes an opt-in client-side batch API for regular effects. It appends particles directly to the Rust simulation buffer and custom renderer; it does not create `Particle` instances or intercept existing vanilla/Fabric particle providers. Call it on the Minecraft client thread with the current `ClientLevel`. The batch supplies packed XYZ positions and velocities, one lifetime and half-size per particle, packed RGBA values, rotations in radians, and either sprite indices or `ParticleSprite[]`.

The runtime advances these particles once per client tick and extracts them through the same renderer path as the renderer test. Existing `ParticleEngine` particle providers and the legacy benchmark route are unchanged. The custom emitter is opt-in and experimental; shader-pack/Iris compatibility and translucent sorting still require in-game validation.


## Fabric particle-provider integration

`RustParticles.RENDERED_TYPE` is a registered particle type whose client provider queues spawn requests for the Rust renderer and returns no vanilla `Particle` instance. Other mods or Sodium-Rust code can request it through the normal `ClientLevel.addParticle(...)` path. Requests are accumulated in reusable primitive staging arrays and flushed to Rust as a single batch at the end of the client tick. The initial provider uses a built-in glitter sprite, white color, half-size `0.12`, and lifetime `2.5` seconds. Run `/sodiumrust particle renderer provider <count>` to test the Fabric provider path. This is a dedicated opt-in particle type; existing vanilla particle types and providers are not intercepted.


## Comparing Java and Rust rendering

The existing `/sodiumrust particle benchmark rust` path runs the Rust simulation but keeps the particles in Minecraft's normal `ParticleEngine` / `SingleQuadParticle` rendering path. During this mode, Java-side render profiling records `ParticleEngine.extract`, `QuadParticleFeatureRenderer.prepareGroup`, `finishPrepare`, and `executeGroup`. `QuadParticleRenderState.buildLayer` is also reported as a diagnostic subset of `prepareGroup` and must not be added to the total a second time.

Compare that output against `/sodiumrust particle renderer provider 10000`, which uses the Rust custom renderer. Both profiles are CPU-side measurements; they do not directly measure GPU execution or FPS. Keep resolution, camera, shader pack, scene, and particle count fixed, stop the previous run before starting the next, and compare several stable 30-frame windows. The Java baseline still uses per-particle Java objects and the standard particle feature renderer, while the Rust path uses a compact native snapshot and a single custom batch; this measures the complete client-side rendering path, not an isolated GPU-only difference.
