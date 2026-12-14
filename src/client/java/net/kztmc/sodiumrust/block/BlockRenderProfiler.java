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
 * The hot path writes into fixed-size sample arrays; it does not log or allocate per task.
 */
public final class BlockRenderProfiler {
    private static final int SAMPLE_CAPACITY = 65_536;
    private static volatile boolean enabled;

    public enum Stage {
        TASK_PREPARE("taskPrepare"),
        MESH_EXECUTE("meshExecute"),
        MAIN_RESULT("mainResult"),
        BLOCK_RENDER("blockRender"),
        MESH_APPENDERS("meshAppenders"),
        TRANSLUCENCY_SORTING("translucencySorting"),
        MESH_FINALIZE("meshFinalize");

        private final String label;
        private final AtomicInteger sampleCount = new AtomicInteger();
        private final LongAdder totalNanos = new LongAdder();
        private final LongAccumulator maxNanos = new LongAccumulator(Long::max, 0L);
        private final long[] samples = new long[SAMPLE_CAPACITY];

        Stage(String label) {
            this.label = label;
        }

        private void reset() {
            sampleCount.set(0);
            totalNanos.reset();
            maxNanos.reset();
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
            if (count == 0) return label + ": samples=0";
            int stored = Math.min(count, SAMPLE_CAPACITY);
            long[] sorted = Arrays.copyOf(samples, stored);
            Arrays.sort(sorted);
            long median = sorted[(stored - 1) / 2];
            long p95 = sorted[Math.max(0, (int) Math.ceil(stored * 0.95) - 1)];
            return String.format(java.util.Locale.ROOT,
                    "%s: samples=%d (stored=%d), avg=%.3f ms, median=%.3f ms, p95=%.3f ms, max=%.3f ms",
                    label, count, stored,
                    totalNanos.sum() / (double) count / 1_000_000.0,
                    median / 1_000_000.0, p95 / 1_000_000.0,
                    maxNanos.get() / 1_000_000.0);
        }
    }

    private static final ThreadLocal<long[]> START_TIMES =
            ThreadLocal.withInitial(() -> new long[Stage.values().length]);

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

    public static void begin(Stage stage) {
        if (!enabled) return;
        START_TIMES.get()[stage.ordinal()] = System.nanoTime();
    }

    public static void end(Stage stage) {
        if (!enabled) return;
        long[] starts = START_TIMES.get();
        long start = starts[stage.ordinal()];
        starts[stage.ordinal()] = 0L;
        if (start != 0L) stage.record(System.nanoTime() - start);
    }

    public static void report() {
        SodiumRustClient.LOGGER.info("========== Sodium-Rust block profile ==========");
        SodiumRustClient.LOGGER.info("enabled={}, sampleCapacityPerStage={}", enabled, SAMPLE_CAPACITY);
        for (Stage stage : Stage.values()) {
            SodiumRustClient.LOGGER.info(stage.format());
        }
        SodiumRustClient.LOGGER.info("Note: meshExecute is worker-thread CPU wall time; mainResult is main-thread result processing, not GPU execution time.");
        SodiumRustClient.LOGGER.info("================================================");
    }
}
