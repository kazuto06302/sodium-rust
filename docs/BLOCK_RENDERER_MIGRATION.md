# Block Rendering Optimization Roadmap

Minecraft 26.3 / Fabric / Sodium-Rust — branch `26.3`

## Goal

Investigate whether CPU-heavy block/chunk mesh preparation can be accelerated with Rust while keeping Minecraft/Sodium responsible for GPU resource ownership, render scheduling, render passes, and shader integration.

This is an investigation plan, not a commitment to replace the entire block renderer. The existing Sodium block renderer is a mature, highly optimized system; replacing it wholesale would create substantial compatibility and maintenance risk.

## Non-goals and constraints

- Do not replace Sodium's renderer wholesale as the first step.
- Do not call OpenGL directly or introduce a private framebuffer/custom shader path.
- Do not bypass Minecraft/Sodium buffer allocation, upload, render-pass, or resource-reload lifecycle.
- Do not assume that moving code to Rust makes it faster; benchmark each boundary and include JNI transfer costs.
- Preserve block model semantics: block states, model variants, rotations, UVs, tint, ambient occlusion, lighting, culling, render layers, fluids, and block entities.
- Validate Iris and shader-pack behavior experimentally; standard pipeline use is not a compatibility guarantee.
- Keep a working vanilla/Sodium fallback at every stage.

## Stage 0 — Understand and measure the existing path

Before changing rendering code:

1. Map the Minecraft 26.3 + Sodium chunk rebuild pipeline and identify supported extension points.
2. Identify which work is actually CPU-bound: block-state/model lookup, occlusion/culling, quad generation, lighting/tint, mesh sorting, buffer packing, upload, or scheduling.
3. Capture repeatable baseline timings and counters for chunk rebuilds and visible chunk rendering.
4. Separate CPU wall time from GPU/frame time; do not infer FPS gains from CPU-only measurements.
5. Use a fixed world/seed, camera position, render distance, graphics settings, resource packs, shader pack, and warm-up period.
6. Include both static scenes and scenes with frequent block updates, since rebuild cost and steady-state draw cost are different workloads.

Do not start Rust implementation until a specific expensive stage and a stable measurement method are identified.

## Stage 1 — Build a renderer compatibility map

Document the exact ownership and data contracts for:

- Chunk section data and block-state palette access.
- Baked block models and model variant resolution.
- Model quad attributes and vertex formats.
- Face visibility / occlusion and neighbor-section dependencies.
- Biome tint and block color providers.
- Light / AO sampling.
- Render-layer selection, cutout/translucent ordering, and fluids.
- Block entities and special renderers.
- Chunk rebuild task scheduling, cancellation, and resource reload.
- Sodium's mesh storage, buffer upload, and draw submission lifecycle.

Prefer public APIs or narrow, version-pinned integration points. Avoid broad mixins into hot paths until the call graph and invariants are understood.

## Stage 2 — Select one isolated Rust candidate

Potential candidates, ordered by how safely they may be isolated:

1. **Pure data transforms after Java has resolved Minecraft semantics** — compacting, sorting, indexing, or transforming primitive vertex/quad data.
2. **Mesh-data packing** — converting already-resolved primitive quad data into a target vertex layout, if transfer and allocation overhead do not erase the gain.
3. **Visibility/occlusion calculations** — only if the exact neighbor and block-state rules can be represented without duplicating fragile Minecraft behavior.
4. **Full block model meshing** — highest risk; requires reproducing model lookup, block-state variants, tint, AO, lighting, render layers, and resource reload behavior. Do not choose this as the first prototype.

The first prototype should process a bounded, deterministic chunk-section dataset and produce byte-for-byte or semantically equivalent output against the Java reference path.

## Stage 3 — Rust/Java boundary

If a Rust candidate is justified:

- Java remains responsible for Minecraft object access and resolving Minecraft-specific model/resource semantics unless a stable data contract is proven.
- Transfer compact primitive arrays or packed records in batches, not one JNI call per block or quad.
- Avoid copying large object graphs into Rust.
- Keep chunk rebuild cancellation and thread ownership explicit.
- Never access Minecraft objects or GPU resources from an unmanaged Rust thread.
- Use reusable buffers and measure snapshot, JNI transfer, Rust compute, Java integration, upload, and submit separately.
- Preserve the existing Sodium path as the fallback.

## Stage 4 — Rendering and compatibility validation

Validate in controlled steps:

1. Vanilla (without Sodium) if the integration supports it.
2. Sodium without Iris.
3. Iris with default shaders.
4. Representative shader packs, including terrain, cutout, translucent blocks, water, fog, shadows, and depth effects.
5. Resource reload, world changes, dimension changes, chunk unload/reload, rapid block updates, and cancellation during chunk rebuild.
6. Resource packs with custom block models, CTM, connected textures, and modded blocks where practical.

A prototype must not silently omit unsupported models or render layers. If a safe fallback cannot be guaranteed, keep the feature opt-in and disabled for unsupported cases.

## Stage 5 — Acceptance criteria

A candidate is accepted only when all are true:

- Repeatable CPU-side improvement in the targeted stage across multiple runs.
- No regression in total chunk rebuild time or frame time.
- No visible mismatch in geometry, UVs, tint, lighting, AO, culling, transparency, or fluids.
- No stale mesh or crash during cancellation, reload, dimension change, or chunk unload.
- Sodium/Iris compatibility has been tested on the supported configurations.
- JNI transfer and integration costs are included in the reported end-to-end result.

If a focused prototype does not improve the complete measured path, revert it and retain the existing Sodium renderer.

## Initial next action

Perform a read-only architecture and profiling investigation of Minecraft 26.3 + Sodium's chunk rendering path. Produce:

- A call-flow map from chunk rebuild request to mesh upload and draw.
- The available extension points and relevant mixin targets.
- A list of candidate CPU bottlenecks with evidence.
- A benchmark protocol and a minimal baseline command/instrumentation proposal.

No block-rendering implementation should be committed until this investigation identifies a bounded target with measurable potential.
