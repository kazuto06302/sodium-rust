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


## Architecture investigation findings — Minecraft 26.3 / Sodium 0.9.4

Inspected the project dependency declaration and the matching Sodium `26.3/stable` source tree. The project pins Sodium `0.9.4+mc26.3` in Gradle; the source inspection below follows Sodium's `26.3/stable` branch. Re-check exact source compatibility against the resolved 0.9.4 artifact before writing any mixin.

### Runtime flow: chunk section rebuild

1. `RenderSectionManager` owns visible render sections, schedules build work, consumes completed build results, and manages render-region integration.
2. `ChunkBuilder` runs queued jobs on dedicated worker threads. Each worker owns a reusable `ChunkBuildContext`; its context contains a `ChunkBuildBuffers` and a `BlockRenderCache`.
3. `ChunkBuilderMeshingTask.execute` initializes per-section output and scratch buffers, initializes a `BlockRenderCache`, and obtains a copied `LevelSlice`.
4. It scans the 16×16×16 section (Y/Z/X loops), skips air blocks without block entities, resolves each model via the block model set, and calls `BlockRenderer.renderModel`. It separately handles fluid rendering, block-entity collection, and opaque-block visibility data.
5. `BlockRenderer` delegates model emission to `PlatformModelEmitter`; after quad transforms and face culling, each quad is tinted, shaded with the light pipeline/AO rules, classified by render material/pass, and written into the appropriate facing/pass buffer. Translucent quads may instead be collected for sorting.
6. The task prepares translucent sorting data, consolidates each render pass into immutable mesh buffers, builds occlusion metadata, and returns `ChunkBuildOutput`.
7. The render-section manager later consumes completed results and integrates/uploads mesh data through Sodium's render-region path. Mesh building is asynchronous; GPU-facing integration is not simply part of the worker's block loop.

### Data ownership and important invariants

- `LevelSlice` is a copied, bounded snapshot of block states, light arrays, biome data, block entities, and model data. Sodium explicitly documents the slice as safe for off-thread use but not safe for concurrent use by multiple threads. It is reset/reused by worker-owned caches.
- The chunk meshing worker still uses Minecraft objects and APIs for `BlockState`, `BlockStateModel`, fluid state, block entity renderer lookup, biome tint providers, model emission, and platform hooks.
- `BlockRenderer` performs model-specific semantics before vertex encoding: model offset, deterministic per-block random seed, face culling, tint, AO/light shading, emissive handling, render-layer/material selection, and translucent collection.
- `ChunkMeshBufferBuilder` already writes into native memory (`MemorySegment` / `MemoryUtil.nmemRealloc`) and calls Sodium's `ChunkVertexEncoder` directly for each quad. Its current push path receives four populated vertex records and material bits.
- Sodium's 26.3 compact encoder is already a tight Java lambda that packs each vertex into a 20-byte format using direct native-memory writes. It calculates texture centroids per quad, quantizes XYZ/UV/light, applies AO to color, and packs material/section metadata. A Rust rewrite of this encoder alone is therefore not automatically promising; JNI/FFM boundary cost and data staging may exceed the work being replaced.
- `ChunkBuildBuffers.createMesh` allocates a final `NativeBuffer` and merges the per-pass/per-facing worker buffers. This consolidation and later upload are separate from the per-quad encoding stage.
- Fluids use a separate renderer and must not be silently bypassed by a block-model-only prototype.
- Translucent sorting, chunk mesh appenders, block entities, and platform model hooks are part of the supported behavior and must remain on the existing path unless explicitly covered.

### Candidate assessment

| Candidate | Potential | Risk | Current decision |
|---|---|---|---|
| Reimplement full block/model meshing in Rust | Potentially large scope of CPU work | Extreme: model APIs, modded models, culling, tint, AO, lighting, fluids, random seeds, reload and cancellation | Reject as first step |
| Replace only Sodium compact vertex encoder | Narrow, measurable hot loop; input is primitive quad data | Medium/high: exact packed format, memory ownership, per-quad centroid, AO, material/section bits, native memory interop | Keep as a later prototype candidate, only after baseline profiling |
| Move section scan and block-state/model lookup to Rust | Broad loop | Extreme: these operations depend on Minecraft Java objects and model registries | Reject |
| Rust-side post-processing of completed primitive mesh data | Could be isolated if a real expensive transform exists | Medium: large data copy, native buffer ownership, ordering and mesh metadata | No evidence yet |
| Visibility/occlusion graph | Potentially measurable | High: neighbor topology and Sodium's visibility scheduling are tightly integrated | Do not target initially |
| Buffer merge/upload | Potentially measurable in some scenes | High: NativeBuffer, render-region lifetime, GPU backend and synchronization | Measure separately; do not replace |

### First profiling target

The best next step is instrumentation, not a Rust implementation.

Add opt-in, low-overhead timing around the worker's `ChunkBuilderMeshingTask.execute` path and its meaningful internal phases, without logging per block or per quad. Prefer thread-local/preallocated sample storage and report aggregates after a sufficiently large sample window.

At minimum separate:
- LevelSlice snapshot/copy time (measured at the cache initialization boundary, not charged to the meshing task if it occurs earlier).
- Section block scan + model emission + fluid rendering.
- Translucent collection/sorting preparation and index generation.
- Final per-pass/per-facing mesh consolidation.
- Worker task queue wait and execution wall time.
- Main-thread result consumption, region buffer integration/upload, and GPU submission where measurable.

Do not double-count nested phases. Keep worker CPU time distinct from main-thread upload/submit time and GPU execution time. Record task count, blocks visited, non-air blocks, model blocks, emitted quads/vertices, fluid blocks, and output bytes as counters where they can be collected without hot-loop logging.

### Baseline protocol proposal

- Use the exact same Minecraft 26.3 + Fabric + Sodium 0.9.4 setup and record the full mod/resource-pack/shader list.
- Capture a fixed, reproducible world area and camera path. Include a cold chunk-load/rebuild pass and a warm steady-state pass.
- Repeat a controlled block-update workload separately; do not mix it with initial chunk loading.
- Fix render distance, simulation distance, graphics settings, resolution, resource packs, shader state, and worker thread settings.
- Warm up before collecting; gather enough chunk build tasks for median/P95 and report counts as well as averages.
- Run several independent passes and compare both worker execution and end-to-end time until visible chunks are ready.
- Report main-thread frame-time impact separately. Do not use FPS alone to infer a meshing optimization.
- Include a vanilla/Sodium-only baseline, then repeat with Iris/shader packs as compatibility validation after a candidate exists.

### Current conclusion

The strongest technically bounded candidate is the compact quad-to-vertex encoder, but it is already highly optimized and writes directly to native memory. There is no evidence yet that replacing it with Rust will improve end-to-end chunk rebuild time. First add profiling and identify whether model emission/shading, quad encoding, translucent processing, buffer consolidation, or upload is actually dominant. No block-rendering code was changed in this investigation.


## Initial opt-in profiling instrumentation

The first instrumentation pass is intentionally broad and does not change Sodium's rendering behavior. It targets the exact Sodium **0.9.4 for Minecraft 26.3** release source (tag commit `270e92a`), rather than the moving development branch.

### Commands

```text
/sodiumrust block profile start
/sodiumrust block profile stop
/sodiumrust block profile report
```

Start profiling before entering an unloaded area or triggering a controlled chunk rebuild. Stop after enough tasks have completed. The report is written to the game log.

### Timed stages

- `taskPrepare`: main-thread `RenderSectionManager.createRebuildTask`; includes `LevelSlice.prepare`, task construction, and Sodium's task-estimation calls. It is not a pure snapshot-only measurement.
- `meshExecute`: worker-thread wall time for the complete `ChunkBuilderMeshingTask.execute`. This includes block/model and fluid meshing, translucent preparation/sorting, mesh consolidation, and index generation performed in this method. These internal phases are not yet split out.
- `mainResult`: main-thread `RenderSectionManager.processChunkBuilds`; includes completed-result processing/integration and result cleanup. It is not GPU execution time.

Each stage reports sample count, average, median, P95, and maximum. The hot path uses fixed-capacity sample arrays and aggregate counters; it does not emit per-task log messages. Percentiles use the first 65,536 recorded samples per stage; average and maximum continue to include all samples.

### Detailed worker phase profiling

The second profiling pass adds per-task aggregates inside the two largest phases. Repeated method calls are accumulated on the worker thread and emitted as one sample per normally returned chunk task, avoiding a sample-array write for every block or mesh pass. A cancellation return closes the block-render timer; finalization samples are only emitted for tasks that reached the final meshing phase.

Additional stages:

- `blockModel`: total time spent in Sodium `BlockRenderer.renderModel` calls for one chunk section. Includes model emission, culling, tint, lighting/AO, material selection, and quad buffering performed by that method.
- `fluidRender`: total time spent in Fabric Sodium's `FluidRendererImpl.render` calls for one section. Includes Fabric fluid-handler dispatch and the selected fluid renderer path.
- `blockScanOther`: residual calculated as `blockRender - blockModel - fluidRender`. It includes the 4096-position scan, block-state and model lookup, block-entity handling, occlusion graph updates, loop/control overhead, and any work not covered by the two method probes. Small negative residuals are clamped to zero.
- `meshConsolidation`: accumulated time in `ChunkBuildBuffers.createMesh` and `createModifiedTranslucentMesh`, including per-pass buffer merging and final native-buffer allocation/copy.
- `meshFinalizeOther`: residual calculated as `meshFinalize - meshConsolidation`. It includes visible-face selection, render-pass bookkeeping, occlusion output, `ChunkBuildOutput` construction, and translucent index-buffer generation.

The original `blockRender` and `meshFinalize` samples remain available as parent totals. Do not add a parent total to its sub-stages when calculating total cost. The residual stages are useful for locating the remaining work but are not direct measurements of one individual Sodium method.
The latest finalization pass further decomposes `meshFinalizeOther`:

- `visibleFaceCalc`: `DefaultChunkRenderer.getVisibleFaces`.
- `occlusionResolve`: `DirectionalVisGraph.resolve`.
- `translucentIndexWrite`: `DynamicSorter.writeIndexBuffer`.
- `outputConstruction`: `ChunkBuildOutput` constructor.
- `meshFinalizeOther` is now the residual after subtracting those stages and `meshConsolidation` from `meshFinalize`.

These probes identify several distinct finalization costs without adding hooks to the unsafe render-section-manager path. They are aggregated per worker task. The translucent index stage can be zero when the tested chunks do not require a fresh translucent index buffer.

### BlockRenderer internal phase profiling

The next profiling pass keeps the existing per-section `blockModel` total and adds internal inclusive timings:

- `modelPartEmit`: `AbstractBlockRenderContext.bufferDefaultModel`, covering the vanilla baked-quad retrieval/emission loop and its nested quad processing.
- `processQuad`: `BlockRenderer.processQuad`, including material selection, tint, lighting/shading, and buffer output.
- `shadeQuad`: `AbstractBlockRenderContext.shadeQuad`, including the selected light pipeline calculation and lightmap/emissive handling.
- `tintQuad`: `BlockRenderer.tintQuad`, including color-provider lookup/use and per-vertex tint multiplication.
- `bufferQuad`: `BlockRenderer.bufferQuad`, including conversion into Sodium vertex records, translucent collection or vertex-buffer push, and sprite tracking.

The per-quad methods are sampled at 1-in-16 invocations. The measured durations are averaged and scaled by the actual invocation count divided by the number of sampled calls, estimating aggregate per-section cost while reducing profiler overhead. These values are estimates, not exact totals. `modelPartEmit` is timed on every method call.

A further detail pass separates the work inside shading and tinting. These detail stages use the same 1-in-16 sampled-call estimator and are recorded once per completed chunk task:
- `lightPipelineCalculate`: the `LightPipeline.calculate` call inside `shadeQuad`; this is the AO/light sampling and interpolation path.
- `lightVertexApply`: the remaining `shadeQuad` work after light calculation, including emissive handling and applying the resulting light values to quad vertices.
- `colorProviderGet`: the `ColorProvider.getColors` call inside `tintQuad`; this includes the selected vanilla/platform color provider work.
- `colorVertexMultiply`: individual `ColorMixer.mulComponentWise` calls used to multiply each vertex tint by its base color. This is sampled per multiply invocation, not per quad.
 
The new detail timings are nested within their parent stages: `lightPipelineCalculate` and `lightVertexApply` are within `shadeQuad`; `colorProviderGet` and `colorVertexMultiply` are within `tintQuad`. Do not add parent and child timings. `colorProviderGet` may be zero for untinted quads or when no provider is available. All four values are estimates, and the 1-in-16 deterministic sampling can be affected by workload ordering.

These stages are nested and inclusive: `modelPartEmit` can include `processQuad`; `processQuad` includes `tintQuad`, `shadeQuad`, and `bufferQuad`. Do not add these values together. Compare them to identify which inner operation dominates, not as independent costs. The existing `blockModel` remains the authoritative total for the full `renderModel` call.

### Current limitations

- Queue wait time is not measured yet. Sodium's task creation frame is not a nanosecond timestamp, so it cannot be used as queue latency.
- `taskPrepare` and `mainResult` remain at zero because the manager mixin was disabled after it caused a world-entry crash. Do not re-enable it without a separate safe implementation.
- `mainResult`, when later measured safely, would represent CPU-side result processing, not GPU execution or frame time.
- The detailed model/fluid/consolidation probes are opt-in and add a small timing cost around each measured method call. Compare repeated runs and treat very small differences cautiously.
- Only normally completed worker tasks produce per-task samples. A task that exits through cancellation or an exception before the normal return may not contribute a complete sample.

Use the same world, camera path, render distance, graphics settings, and workload across repeated runs. Record cold chunk loading separately from block-update rebuilds. Do not compare only FPS; compare stage distributions and task counts, and keep the mod/resource-pack/shader configuration fixed.

### Flat / Smooth light pipeline profiling

The lighting detail pass distinguishes the concrete Sodium implementations and the major dispatch branches in `SmoothLightPipeline`:

- `lightPipelineFlatCalculate`: sampled duration of `FlatLightPipeline.calculate`.
- `lightPipelineSmoothCalculate`: sampled duration of `SmoothLightPipeline.calculate`, including its branch selection and selected branch body.
- `lightSmoothAlignedFull`: `applyAlignedFullFace`.
- `lightSmoothAlignedPartial`: `applyAlignedPartialFace`.
- `lightSmoothParallel`: `applyParallelFace`.
- `lightSmoothNonParallel`: `applyNonParallelFace`.
- `lightSmoothIrregular`: `applyIrregularFace`.

Each sampled stage reports `calls`, the actual number of method invocations observed across completed chunk tasks, alongside the scaled duration estimate. Durations use the existing deterministic 1-in-16 sampling policy. A branch with zero calls was not used by the measured workload; a branch with calls but a zero duration should be treated as a possible Mixin target mismatch until verified.

The concrete Flat/Smooth totals overlap the existing `lightPipelineCalculate` interface-call timing and must not be added to it. The five Smooth branch timings are nested inside `lightPipelineSmoothCalculate` and must not be added to that parent. The branch stages are intended to show workload distribution and identify which path merits deeper inspection, not to provide independent additive costs.

The profiling hooks are opt-in and use `require=0` because Sodium is an optional integration target. Verify nonzero call counts for the expected Flat/Smooth paths in the actual runtime before interpreting zero values as absence of work.


### AO face-cache and lighting calculation profiling

The next detail pass separates SmoothLightPipeline face-cache access from the expensive cache-miss initialization:

- `aoFaceCacheLookup`: sampled time spent in `SmoothLightPipeline.getCachedFaceData`, including both cache hits and cache misses.
- `aoFaceInitLightData`: sampled time spent in `AoFaceData.initLightData`; this is the cache-miss initialization path and is nested inside cache lookup.
- `aoFaceCacheHit`: actual cache-hit count, derived per completed chunk task as cache lookup calls minus initialization calls. It reports calls only, not a separate timing.
- `aoCornerBrightness`: sampled time spent in `AoFaceData.calculateCornerBrightness`, the four-corner lightmap normalization/emissive calculation.

The three timed stages use deterministic 1-in-16 sampling and are recorded per completed task. `aoFaceInitLightData` includes Java-side LightDataAccess cache reads and any underlying LevelSlice/block-state/light-property work on a miss. `aoCornerBrightness` is nested inside `aoFaceInitLightData`; do not add it to the parent. `aoFaceCacheLookup` also includes `aoFaceInitLightData`; do not add those values. Cache hit counts are exact invocation-count differences, assuming the two Mixin targets attach successfully. Verify nonzero calls before interpreting the result. All timings are CPU wall-time estimates, not GPU time.


### AO face initialization decomposition

The next profiling pass separates the cache-backed data path from the remaining AO-face calculations:

- `aoCacheGet`: sampled time in `ArrayLightDataCache.get(int, int, int)`, including array-index calculation, cached-word lookup, and cache-miss computation.
- `aoCacheCompute`: sampled time in `LightDataAccess.compute(int, int, int)`, which runs only when the packed light-data cache misses. This includes Minecraft/LevelSlice block-state, opacity, emission, light, and shade-brightness access. It is nested inside `aoCacheGet`.
- `aoInitOther`: residual estimate calculated as `aoFaceInitLightData - aoCacheGet - aoCornerBrightness`. It represents the remaining unpacking, AO averaging, branch logic, and method overhead; because the component timings use independent 1-in-16 sampling, treat this residual as an estimate rather than an exact exclusive measurement.
- `aoFaceInitLightData`: unchanged parent timing for the complete cache-miss initialization.
- `aoCornerBrightness`: unchanged nested four-corner lightmap normalization/emissive calculation.

Do not add `aoCacheCompute` to `aoCacheGet`, or add `aoCacheGet` and `aoCornerBrightness` to `aoFaceInitLightData`; all are nested. `aoInitOther` is intended to approximate the exclusive remainder. These probes use the same opt-in 1-in-16 sampling policy and report actual invocation counts separately from scaled duration estimates. The cache-compute stage is especially important: a high value means Minecraft data resolution on cache misses dominates, which should remain Java-side rather than being moved wholesale into Rust.


### Vertex encoding and native-buffer profiling

This pass decomposes the existing `bufferQuad` cost without changing Sodium's encoder or buffer behavior. It targets Sodium 0.9.4 at pinned source commit `270e92a`.

- `vertexBufferStart`: sampled time in `ChunkMeshBufferBuilder.start(int)`, including per-build buffer reset and its initial native-memory reallocation.
- `vertexBufferPush`: sampled time in `ChunkMeshBufferBuilder.push(Vertex[], int)`; includes capacity checking, any growth/reallocation, and the encoder call.
- `vertexEncoderWrite`: sampled time around the `ChunkVertexEncoder.write(long, int, Vertex[], int)` interface call inside `push`. This is the compact 20-byte-per-vertex encoder on the default 26.3 Sodium vertex type.
- `vertexBufferCapacityCheck`: sampled time in `ensureCapacity(int)`, including any growth path.
- `vertexBufferReallocate`: sampled time in `reallocate(int)`, including native memory realloc and MemorySegment recreation. It can be called both by buffer start and capacity growth.

All these stages use deterministic 1-in-16 sampling and are accumulated per chunk task. They are nested: `vertexBufferPush` includes `vertexEncoderWrite` and `vertexBufferCapacityCheck`; `vertexBufferStart` and `vertexBufferCapacityCheck` may include `vertexBufferReallocate`. Do not sum nested stages. `bufferQuad` remains the parent stage and also includes quad-to-vertex record conversion, translucent collection, and sprite tracking, so its exclusive remainder can help identify work outside the buffer builder.

The encoder timing is a measurement of the existing Java lambda, not evidence that Rust will be faster. If encoder time is small relative to `vertexBufferPush`, investigate buffer growth/allocation or other surrounding work. If `vertexBufferStart` or `vertexBufferReallocate` is material, inspect allocation churn before considering a language port. No vertex format, buffer lifecycle, or rendering behavior is changed by this instrumentation.


### Native vertex-buffer reset versus growth profiling

The follow-up pass separates the two distinct reasons Sodium calls `ChunkMeshBufferBuilder.reallocate`:

- `vertexBufferInitialReset`: sampled duration of `start(int)`, which resets the builder for a new section and allocates/resizes to its configured initial capacity. This is not a capacity-overflow event.
- `vertexBufferGrow`: sampled duration of `grow(int)`, which is reached only when `ensureCapacity` detects that the next quad will exceed the current vertex capacity.
- `vertexBufferResetBytes`: total requested initial-buffer bytes across actual `start` calls, computed as `initialCapacity * stride`.
- `vertexBufferGrowBytes`: total requested capacity bytes across actual `grow` calls, computed using Sodium's doubling rule `max(capacity * 2, capacity + requestedVertices) * stride`.
- `vertexBufferReallocate`: unchanged aggregate time in the lower-level native-memory reallocation method, regardless of whether called by reset or growth.

The reset/grow byte metrics are invocation totals, not allocations confirmed by the native allocator. `nmemRealloc` may extend or move an allocation; these counters report requested capacity, not bytes copied or physical allocation traffic. `vertexBufferStart` and `vertexBufferInitialReset` measure the same enclosing method window and must not be added. `vertexBufferGrow` is nested in `ensureCapacity` / `push`; do not add parent and child timings.
