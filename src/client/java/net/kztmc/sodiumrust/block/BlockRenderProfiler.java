package net.kztmc.sodiumrust.block;

import com.mojang.brigadier.Command;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.kztmc.sodiumrust.SodiumRustClient;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * Opt-in aggregate profiler for Sodium's chunk rebuild pipeline.
 * The hot path uses thread-local timing state and fixed-size sample arrays.
 */
public final class BlockRenderProfiler {
    private static final int SAMPLE_CAPACITY = 65_536;
    private static final int HOT_PATH_SAMPLE_INTERVAL = 16;
    private static volatile boolean enabled;

    public enum Stage {
        TASK_PREPARE("taskPrepare"),
        MESH_EXECUTE("meshExecute"),
        MAIN_RESULT("mainResult"),
        BLOCK_RENDER("blockRender"),
        BLOCK_MODEL("blockModel"),
        MODEL_PART_EMIT("modelPartEmit"),
        PROCESS_QUAD("processQuad"),
        SHADE_QUAD("shadeQuad"),
        TINT_QUAD("tintQuad"),
        BUFFER_QUAD("bufferQuad"),
        VERTEX_BUFFER_START("vertexBufferStart"),
        VERTEX_BUFFER_PUSH("vertexBufferPush"),
        VERTEX_ENCODER_WRITE("vertexEncoderWrite"),
        VERTEX_BUFFER_CAPACITY_CHECK("vertexBufferCapacityCheck"),
        VERTEX_BUFFER_REALLOCATE("vertexBufferReallocate"),
        VERTEX_BUFFER_INITIAL_RESET("vertexBufferInitialReset"),
        VERTEX_BUFFER_GROW("vertexBufferGrow"),
        VERTEX_BUFFER_RESET_BYTES("vertexBufferResetBytes"),
        VERTEX_BUFFER_GROW_BYTES("vertexBufferGrowBytes"),
        VERTEX_BUFFER_START_NULL("vertexBufferStartNull"),
        VERTEX_BUFFER_START_CAPACITY_MATCH("vertexBufferStartCapacityMatch"),
        VERTEX_BUFFER_START_CAPACITY_MISMATCH("vertexBufferStartCapacityMismatch"),
        LIGHT_PIPELINE_CALCULATE("lightPipelineCalculate"),
        LIGHT_PIPELINE_FLAT_CALCULATE("lightPipelineFlatCalculate"),
        LIGHT_PIPELINE_SMOOTH_CALCULATE("lightPipelineSmoothCalculate"),
        LIGHT_SMOOTH_ALIGNED_FULL("lightSmoothAlignedFull"),
        LIGHT_SMOOTH_ALIGNED_PARTIAL("lightSmoothAlignedPartial"),
        LIGHT_SMOOTH_PARALLEL("lightSmoothParallel"),
        LIGHT_SMOOTH_NON_PARALLEL("lightSmoothNonParallel"),
        LIGHT_SMOOTH_IRREGULAR("lightSmoothIrregular"),
        AO_FACE_CACHE_LOOKUP("aoFaceCacheLookup"),
        AO_FACE_CACHE_HIT("aoFaceCacheHit"),
        AO_FACE_INIT_LIGHT_DATA("aoFaceInitLightData"),
        AO_CACHE_GET("aoCacheGet"),
        AO_CACHE_COMPUTE("aoCacheCompute"),
        AO_INIT_OTHER("aoInitOther"),
        AO_CORNER_BRIGHTNESS("aoCornerBrightness"),
        LIGHT_VERTEX_APPLY("lightVertexApply"),
        COLOR_PROVIDER_GET("colorProviderGet"),
        COLOR_VERTEX_MULTIPLY("colorVertexMultiply"),
        FLUID_RENDER("fluidRender"),
        BLOCK_SCAN_OTHER("blockScanOther"),
        MESH_APPENDERS("meshAppenders"),
        TRANSLUCENCY_SORTING("translucencySorting"),
        MESH_FINALIZE("meshFinalize"),
        MESH_CONSOLIDATION("meshConsolidation"),
        VISIBLE_FACE_CALC("visibleFaceCalc"),
        OCCLUSION_RESOLVE("occlusionResolve"),
        TRANSLUCENT_INDEX_WRITE("translucentIndexWrite"),
        OUTPUT_CONSTRUCTION("outputConstruction"),
        MESH_FINALIZE_OTHER("meshFinalizeOther");

        private final String label;
        private final AtomicInteger sampleCount = new AtomicInteger();
        private final LongAdder totalNanos = new LongAdder();
        private final LongAccumulator maxNanos = new LongAccumulator(Long::max, 0L);
        private final LongAdder invocationCount = new LongAdder();
        private final LongAdder valueTotal = new LongAdder();
        private final LongAccumulator maxValue = new LongAccumulator(Long::max, 0L);
        private final long[] samples = new long[SAMPLE_CAPACITY];

        Stage(String label) {
            this.label = label;
        }

        private void reset() {
            sampleCount.set(0);
            totalNanos.reset();
            maxNanos.reset();
            invocationCount.reset();
            valueTotal.reset();
            maxValue.reset();
        }

        private void recordValue(long value) {
            if (value < 0L) return;
            valueTotal.add(value);
            maxValue.accumulate(value);
        }

        private void recordInvocations(int count) {
            if (count > 0) invocationCount.add(count);
        }

        private void record(long nanos) {
            if (nanos < 0L) return;
            int index = sampleCount.getAndIncrement();
            totalNanos.add(nanos);
            maxNanos.accumulate(nanos);
            if (index < SAMPLE_CAPACITY) {
                samples[index] = nanos;
            }
        }

        private String format() {
            int count = sampleCount.get();
            if (count == 0) return label + ": samples=0, calls=" + invocationCount.sum()
                    + (valueTotal.sum() > 0L ? String.format(java.util.Locale.ROOT, ", valueTotal=%d, valueMax=%d", valueTotal.sum(), maxValue.get()) : "");
            int stored = Math.min(count, SAMPLE_CAPACITY);
            long[] sorted = Arrays.copyOf(samples, stored);
            Arrays.sort(sorted);
            long median = sorted[(stored - 1) / 2];
            long p95 = sorted[Math.max(0, (int) Math.ceil(stored * 0.95) - 1)];
            return String.format(java.util.Locale.ROOT,
                    "%s: samples=%d (stored=%d), calls=%d, avg=%.3f ms, median=%.3f ms, p95=%.3f ms, max=%.3f ms",
                    label, count, stored, invocationCount.sum(),
                    totalNanos.sum() / (double) count / 1_000_000.0,
                    median / 1_000_000.0, p95 / 1_000_000.0,
                    maxNanos.get() / 1_000_000.0)
                    + (valueTotal.sum() > 0L ? String.format(java.util.Locale.ROOT, ", valueTotal=%d, valueMax=%d", valueTotal.sum(), maxValue.get()) : "");
        }
    }

    private static final class TaskTiming {
        private final long[] starts = new long[Stage.values().length];
        private final long[] accumulated = new long[Stage.values().length];
        private final int[] sampledCalls = new int[Stage.values().length];
        private final int[] sampledCount = new int[Stage.values().length];
        private final long[] sampledNanos = new long[Stage.values().length];
        private final boolean[] sampledActive = new boolean[Stage.values().length];
        private long blockRenderNanos;
        private long meshFinalizeNanos;
    }

    private static final ThreadLocal<TaskTiming> TASK_TIMING =
            ThreadLocal.withInitial(TaskTiming::new);

    private BlockRenderProfiler() {}

    public static void initialize() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(literal("sodiumrust")
                        .then(literal("block")
                                .then(literal("profile")
                                        .then(literal("start").executes(context -> {
                                            start();
                                            context.getSource().sendFeedback(Component.literal(
                                                    "Sodium chunk profiling started. Rebuild chunks or move to an unloaded area, then run /sodiumrust block profile stop."
                                            ));
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                        .then(literal("stop").executes(context -> {
                                            stop();
                                            report();
                                            context.getSource().sendFeedback(Component.literal(
                                                    "Sodium chunk profiling stopped. Results were written to the game log."
                                            ));
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                        .then(literal("report").executes(context -> {
                                            report();
                                            context.getSource().sendFeedback(Component.literal(
                                                    "Sodium chunk profiling report written to the game log."
                                            ));
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                )
                        )
                )
        );
        SodiumRustClient.LOGGER.info("Sodium-Rust block profiler commands registered.");
    }

    public static void start() {
        for (Stage stage : Stage.values()) stage.reset();
        enabled = true;
        SodiumRustClient.LOGGER.info("Sodium-Rust block profiler started.");
    }

    public static void stop() {
        enabled = false;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** Starts a new task-local measurement window. Called at execute() HEAD. */
    public static void beginTask() {
        if (!enabled) return;
        TaskTiming timing = TASK_TIMING.get();
        Arrays.fill(timing.starts, 0L);
        Arrays.fill(timing.accumulated, 0L);
        Arrays.fill(timing.sampledCalls, 0);
        Arrays.fill(timing.sampledCount, 0);
        Arrays.fill(timing.sampledNanos, 0L);
        Arrays.fill(timing.sampledActive, false);
        timing.blockRenderNanos = 0L;
        timing.meshFinalizeNanos = 0L;
        begin(Stage.MESH_EXECUTE);
    }

    /** Records per-call timings as one sample per completed chunk task. */
    public static void finishTask() {
        if (!enabled) return;
        // A cancellation return can leave Sodium's "render blocks" profiler section open.
        // Close our matching timer here; on the normal path it has already been closed.
        end(Stage.BLOCK_RENDER);
        end(Stage.MESH_EXECUTE);

        TaskTiming timing = TASK_TIMING.get();
        recordAccumulated(Stage.BLOCK_MODEL, timing);
        recordAccumulated(Stage.MODEL_PART_EMIT, timing);
        recordSampledAccumulated(Stage.PROCESS_QUAD, timing);
        recordSampledAccumulated(Stage.SHADE_QUAD, timing);
        recordSampledAccumulated(Stage.TINT_QUAD, timing);
        recordSampledAccumulated(Stage.BUFFER_QUAD, timing);
        recordSampledAccumulated(Stage.VERTEX_BUFFER_START, timing);
        recordSampledAccumulated(Stage.VERTEX_BUFFER_PUSH, timing);
        recordSampledAccumulated(Stage.VERTEX_ENCODER_WRITE, timing);
        recordSampledAccumulated(Stage.VERTEX_BUFFER_CAPACITY_CHECK, timing);
        recordSampledAccumulated(Stage.VERTEX_BUFFER_REALLOCATE, timing);
        recordSampledAccumulated(Stage.VERTEX_BUFFER_INITIAL_RESET, timing);
        recordSampledAccumulated(Stage.VERTEX_BUFFER_GROW, timing);
        recordSampledAccumulated(Stage.LIGHT_PIPELINE_CALCULATE, timing);
        recordSampledAccumulated(Stage.LIGHT_PIPELINE_FLAT_CALCULATE, timing);
        recordSampledAccumulated(Stage.LIGHT_PIPELINE_SMOOTH_CALCULATE, timing);
        recordSampledAccumulated(Stage.LIGHT_SMOOTH_ALIGNED_FULL, timing);
        recordSampledAccumulated(Stage.LIGHT_SMOOTH_ALIGNED_PARTIAL, timing);
        recordSampledAccumulated(Stage.LIGHT_SMOOTH_PARALLEL, timing);
        recordSampledAccumulated(Stage.LIGHT_SMOOTH_NON_PARALLEL, timing);
        recordSampledAccumulated(Stage.LIGHT_SMOOTH_IRREGULAR, timing);
        recordSampledAccumulated(Stage.AO_FACE_CACHE_LOOKUP, timing);
        recordSampledAccumulated(Stage.AO_FACE_INIT_LIGHT_DATA, timing);
        recordSampledAccumulated(Stage.AO_CACHE_GET, timing);
        recordSampledAccumulated(Stage.AO_CACHE_COMPUTE, timing);
        recordSampledAccumulated(Stage.AO_CORNER_BRIGHTNESS, timing);
        long aoInitOther = estimateSampledNanos(Stage.AO_FACE_INIT_LIGHT_DATA, timing)
                - estimateSampledNanos(Stage.AO_CACHE_GET, timing)
                - estimateSampledNanos(Stage.AO_CORNER_BRIGHTNESS, timing);
        Stage.AO_INIT_OTHER.record(Math.max(0L, aoInitOther));
        Stage.AO_FACE_CACHE_HIT.recordInvocations(Math.max(0,
                timing.sampledCalls[Stage.AO_FACE_CACHE_LOOKUP.ordinal()]
                        - timing.sampledCalls[Stage.AO_FACE_INIT_LIGHT_DATA.ordinal()]));
        recordSampledAccumulated(Stage.LIGHT_VERTEX_APPLY, timing);
        recordSampledAccumulated(Stage.COLOR_PROVIDER_GET, timing);
        recordSampledAccumulated(Stage.COLOR_VERTEX_MULTIPLY, timing);
        recordAccumulated(Stage.FLUID_RENDER, timing);

        if (timing.blockRenderNanos > 0L) {
            long blockOther = timing.blockRenderNanos
                    - timing.accumulated[Stage.BLOCK_MODEL.ordinal()]
                    - timing.accumulated[Stage.FLUID_RENDER.ordinal()];
            Stage.BLOCK_SCAN_OTHER.record(Math.max(0L, blockOther));
        }

        // Only tasks which reached Sodium's final meshing phase contribute these samples.
        if (timing.meshFinalizeNanos > 0L) {
            recordAccumulated(Stage.MESH_CONSOLIDATION, timing);
            recordAccumulated(Stage.VISIBLE_FACE_CALC, timing);
            recordAccumulated(Stage.OCCLUSION_RESOLVE, timing);
            recordAccumulated(Stage.TRANSLUCENT_INDEX_WRITE, timing);
            recordAccumulated(Stage.OUTPUT_CONSTRUCTION, timing);
            long finalizeOther = timing.meshFinalizeNanos
                    - timing.accumulated[Stage.MESH_CONSOLIDATION.ordinal()]
                    - timing.accumulated[Stage.VISIBLE_FACE_CALC.ordinal()]
                    - timing.accumulated[Stage.OCCLUSION_RESOLVE.ordinal()]
                    - timing.accumulated[Stage.TRANSLUCENT_INDEX_WRITE.ordinal()]
                    - timing.accumulated[Stage.OUTPUT_CONSTRUCTION.ordinal()];
            Stage.MESH_FINALIZE_OTHER.record(Math.max(0L, finalizeOther));
        }
    }

    private static void recordAccumulated(Stage stage, TaskTiming timing) {
        stage.record(timing.accumulated[stage.ordinal()]);
    }

    private static long estimateSampledNanos(Stage stage, TaskTiming timing) {
        int index = stage.ordinal();
        int sampled = timing.sampledCount[index];
        int calls = timing.sampledCalls[index];
        if (sampled == 0 || calls == 0) return 0L;
        return (long) (timing.sampledNanos[index] * (calls / (double) sampled));
    }

    private static void recordSampledAccumulated(Stage stage, TaskTiming timing) {
        stage.recordInvocations(timing.sampledCalls[stage.ordinal()]);
        stage.record(estimateSampledNanos(stage, timing));
    }

    public static void recordCounter(Stage stage) {
        if (!enabled) return;
        stage.recordInvocations(1);
    }

    public static void recordMetric(Stage stage, long value) {
        if (!enabled) return;
        stage.recordInvocations(1);
        stage.recordValue(value);
    }

    public static void begin(Stage stage) {
        if (!enabled) return;
        TASK_TIMING.get().starts[stage.ordinal()] = System.nanoTime();
    }

    public static void end(Stage stage) {
        if (!enabled) return;
        TaskTiming timing = TASK_TIMING.get();
        int index = stage.ordinal();
        long start = timing.starts[index];
        timing.starts[index] = 0L;
        if (start == 0L) return;

        long elapsed = System.nanoTime() - start;
        stage.record(elapsed);
        if (stage == Stage.BLOCK_RENDER) timing.blockRenderNanos = elapsed;
        if (stage == Stage.MESH_FINALIZE) timing.meshFinalizeNanos = elapsed;
    }

    /** Adds a repeated method's elapsed time to the current chunk task. */
    public static void beginAccumulated(Stage stage) {
        if (!enabled) return;
        TASK_TIMING.get().starts[stage.ordinal()] = System.nanoTime();
    }

    public static void endAccumulated(Stage stage) {
        if (!enabled) return;
        TaskTiming timing = TASK_TIMING.get();
        int index = stage.ordinal();
        long start = timing.starts[index];
        timing.starts[index] = 0L;
        if (start != 0L) timing.accumulated[index] += System.nanoTime() - start;
    }

    /** Samples one in every N invocations of a hot per-quad method. */
    public static void beginSampledAccumulated(Stage stage) {
        if (!enabled) return;
        TaskTiming timing = TASK_TIMING.get();
        int index = stage.ordinal();
        int call = timing.sampledCalls[index]++;
        if (call % HOT_PATH_SAMPLE_INTERVAL == 0) {
            timing.starts[index] = System.nanoTime();
            timing.sampledActive[index] = true;
        } else {
            timing.sampledActive[index] = false;
        }
    }

    /** Stores a sampled duration; the per-task estimate is scaled by actual call/sample counts. */
    public static void endSampledAccumulated(Stage stage) {
        if (!enabled) return;
        TaskTiming timing = TASK_TIMING.get();
        int index = stage.ordinal();
        if (!timing.sampledActive[index]) return;
        timing.sampledActive[index] = false;
        timing.sampledNanos[index] += System.nanoTime() - timing.starts[index];
        timing.sampledCount[index]++;
        timing.starts[index] = 0L;
    }

    public static void report() {
        SodiumRustClient.LOGGER.info("========== Sodium-Rust block profile ==========");
        SodiumRustClient.LOGGER.info("enabled={}, sampleCapacityPerStage={}", enabled, SAMPLE_CAPACITY);
        for (Stage stage : Stage.values()) {
            SodiumRustClient.LOGGER.info(stage.format());
        }
        SodiumRustClient.LOGGER.info("Note: meshExecute is worker-thread CPU wall time; phase timings are CPU wall time, not GPU execution time.");
        SodiumRustClient.LOGGER.info("Hot-path stages use 1-in-{} sampling with scaled estimates.", HOT_PATH_SAMPLE_INTERVAL);
        SodiumRustClient.LOGGER.info("Hot-path stages overlap and are inclusive; do not sum them. modelPartEmit includes nested quad processing.");
        SodiumRustClient.LOGGER.info("shadeQuad contains lightPipelineCalculate and lightVertexApply; tintQuad contains colorProviderGet and colorVertexMultiply. These detail stages are sampled estimates.");
        SodiumRustClient.LOGGER.info("AO cache stages are nested: aoCacheGet includes aoCacheCompute; aoFaceInitLightData includes aoCacheGet and aoCornerBrightness. aoInitOther is a residual estimate.");
        SodiumRustClient.LOGGER.info("Vertex buffer stages are nested: vertexBufferPush includes vertexEncoderWrite; vertexBufferStart includes vertexBufferInitialReset; vertexBufferCapacityCheck may include vertexBufferGrow and vertexBufferReallocate. Grow/reset requested-byte metrics are totals across actual invocations.");
        SodiumRustClient.LOGGER.info("blockScanOther = blockRender - blockModel - fluidRender; meshFinalizeOther = meshFinalize minus measured finalization sub-stages.");
        SodiumRustClient.LOGGER.info("================================================");
    }
}
