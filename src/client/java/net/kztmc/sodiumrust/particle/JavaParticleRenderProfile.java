package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.RustParticleClientRuntime;
import net.kztmc.sodiumrust.SodiumRustClient;

/**
 * CPU-side timings for the vanilla ParticleEngine renderer.
 *
 * The comparable total is the sum of extract, prepareGroup, finishPrepare,
 * and executeGroup. buildLayer is a diagnostic subset of prepareGroup.
 */
public final class JavaParticleRenderProfile {
    private static final int PROFILE_WARMUP_FRAMES = 60;
    private static final int PROFILE_SAMPLE_FRAMES = 120;
    // extract, prepareGroup, finishPrepare, buildLayer, executeGroup, comparable total
    private static final long[][] PROFILE_SAMPLES = new long[6][PROFILE_SAMPLE_FRAMES];

    private static long extractStarted;
    private static long prepareStarted;
    private static long finishPrepareStarted;
    private static long executeStarted;

    private static long extractNanos;
    private static long prepareNanos;
    private static long finishPrepareNanos;
    private static long buildLayerNanos;
    private static long executeNanos;

    private static int warmupFrames;
    private static int profileFrames;

    private JavaParticleRenderProfile() {}

    public static void reset() {
        extractStarted = prepareStarted = finishPrepareStarted = executeStarted = 0L;
        clearFrameMetrics();
        warmupFrames = 0;
        profileFrames = 0;
        for (long[] samples : PROFILE_SAMPLES) {
            java.util.Arrays.fill(samples, 0L);
        }
    }

    private static boolean active() {
        return RustParticleClientRuntime.isJavaRendererBenchmarkActive();
    }

    public static void beginExtract() { if (active()) extractStarted = System.nanoTime(); }
    public static void endExtract() {
        if (extractStarted != 0L) {
            extractNanos += System.nanoTime() - extractStarted;
            extractStarted = 0L;
        }
    }

    public static void beginPrepare() { if (active()) prepareStarted = System.nanoTime(); }
    public static void endPrepare() {
        if (prepareStarted != 0L) {
            prepareNanos += System.nanoTime() - prepareStarted;
            prepareStarted = 0L;
        }
    }

    public static void beginFinishPrepare() { if (active()) finishPrepareStarted = System.nanoTime(); }
    public static void endFinishPrepare() {
        if (finishPrepareStarted != 0L) {
            finishPrepareNanos += System.nanoTime() - finishPrepareStarted;
            finishPrepareStarted = 0L;
        }
    }

    public static void recordBuildLayer(long elapsedNanos) {
        if (active()) buildLayerNanos += elapsedNanos;
    }

    public static void beginExecute() { if (active()) executeStarted = System.nanoTime(); }
    public static void endExecute() {
        if (executeStarted != 0L) {
            executeNanos += System.nanoTime() - executeStarted;
            executeStarted = 0L;
        }
    }

    /** Called once at END_MAIN, after this frame's particle render work. */
    public static void endFrame() {
        if (!active()) return;

        if (warmupFrames < PROFILE_WARMUP_FRAMES) {
            warmupFrames++;
            clearFrameMetrics();
            if (warmupFrames == PROFILE_WARMUP_FRAMES) {
                SodiumRustClient.LOGGER.info(
                        "Java particle render profile: warmup complete ({} frames); collecting {} measured frames.",
                        PROFILE_WARMUP_FRAMES, PROFILE_SAMPLE_FRAMES);
            }
            return;
        }

        int index = profileFrames;
        PROFILE_SAMPLES[0][index] = extractNanos;
        PROFILE_SAMPLES[1][index] = prepareNanos;
        PROFILE_SAMPLES[2][index] = finishPrepareNanos;
        PROFILE_SAMPLES[3][index] = buildLayerNanos;
        PROFILE_SAMPLES[4][index] = executeNanos;
        // buildLayer is already included in prepareGroup; do not add it again.
        PROFILE_SAMPLES[5][index] = extractNanos + prepareNanos + finishPrepareNanos + executeNanos;

        profileFrames++;
        clearFrameMetrics();
        if (profileFrames < PROFILE_SAMPLE_FRAMES) return;

        SodiumRustClient.LOGGER.info(
                "Java particle render profile: warmupFrames={}, measuredFrames={}, "
                        + "extract={}, prepareGroup={}, finishPrepare={}, buildLayer={} (included in prepareGroup), "
                        + "executeGroup={}, measuredTotal={}",
                warmupFrames, profileFrames,
                formatStats(PROFILE_SAMPLES[0]), formatStats(PROFILE_SAMPLES[1]),
                formatStats(PROFILE_SAMPLES[2]), formatStats(PROFILE_SAMPLES[3]),
                formatStats(PROFILE_SAMPLES[4]), formatStats(PROFILE_SAMPLES[5])
        );

        reset();
    }

    private static void clearFrameMetrics() {
        extractNanos = prepareNanos = finishPrepareNanos = buildLayerNanos = executeNanos = 0L;
    }

    private static String formatStats(long[] source) {
        long[] sorted = java.util.Arrays.copyOf(source, PROFILE_SAMPLE_FRAMES);
        java.util.Arrays.sort(sorted);
        long total = 0L;
        for (long value : sorted) total += value;
        double average = total / (double) sorted.length;
        double median = percentile(sorted, 0.50);
        double p95 = percentile(sorted, 0.95);
        long max = sorted[sorted.length - 1];
        return String.format(java.util.Locale.ROOT,
                "[avg=%.4f, median=%.4f, p95=%.4f, max=%.4f]",
                average / 1_000_000.0, median / 1_000_000.0,
                p95 / 1_000_000.0, max / 1_000_000.0);
    }

    private static double percentile(long[] sorted, double percentile) {
        int index = Math.max(0, (int) Math.ceil(percentile * sorted.length) - 1);
        return sorted[Math.min(index, sorted.length - 1)];
    }
}
