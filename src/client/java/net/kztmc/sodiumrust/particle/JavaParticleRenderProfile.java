package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.RustParticleClientRuntime;
import net.kztmc.sodiumrust.SodiumRustClient;

/**
 * CPU-side timings for the vanilla ParticleEngine renderer while the Rust
 * simulation is displayed through Minecraft's normal particle path.
 *
 * buildLayer is a subset of prepareGroup and is reported separately for
 * diagnosis; do not add it again when comparing the total.
 */
public final class JavaParticleRenderProfile {
    private static final int PROFILE_INTERVAL_FRAMES = 30;

    private static long extractStarted;
    private static long prepareStarted;
    private static long finishPrepareStarted;
    private static long executeStarted;

    private static long extractNanos;
    private static long prepareNanos;
    private static long finishPrepareNanos;
    private static long buildLayerNanos;
    private static long executeNanos;

    private static long maxExtractNanos;
    private static long maxPrepareNanos;
    private static long maxFinishPrepareNanos;
    private static long maxBuildLayerNanos;
    private static long maxExecuteNanos;
    private static int frames;

    private JavaParticleRenderProfile() {}

    public static void reset() {
        extractStarted = 0L;
        prepareStarted = 0L;
        finishPrepareStarted = 0L;
        executeStarted = 0L;
        extractNanos = 0L;
        prepareNanos = 0L;
        finishPrepareNanos = 0L;
        buildLayerNanos = 0L;
        executeNanos = 0L;
        maxExtractNanos = 0L;
        maxPrepareNanos = 0L;
        maxFinishPrepareNanos = 0L;
        maxBuildLayerNanos = 0L;
        maxExecuteNanos = 0L;
        frames = 0;
    }

    private static boolean active() {
        return RustParticleClientRuntime.isJavaRendererBenchmarkActive();
    }

    public static void beginExtract() { if (active()) extractStarted = System.nanoTime(); }
    public static void endExtract() { if (extractStarted != 0L) { long n = System.nanoTime() - extractStarted; extractNanos += n; maxExtractNanos = Math.max(maxExtractNanos, n); extractStarted = 0L; } }

    public static void beginPrepare() { if (active()) prepareStarted = System.nanoTime(); }
    public static void endPrepare() { if (prepareStarted != 0L) { long n = System.nanoTime() - prepareStarted; prepareNanos += n; maxPrepareNanos = Math.max(maxPrepareNanos, n); prepareStarted = 0L; } }

    public static void beginFinishPrepare() { if (active()) finishPrepareStarted = System.nanoTime(); }
    public static void endFinishPrepare() { if (finishPrepareStarted != 0L) { long n = System.nanoTime() - finishPrepareStarted; finishPrepareNanos += n; maxFinishPrepareNanos = Math.max(maxFinishPrepareNanos, n); finishPrepareStarted = 0L; } }

    public static void recordBuildLayer(long elapsedNanos) {
        if (!active()) return;
        buildLayerNanos += elapsedNanos;
        maxBuildLayerNanos = Math.max(maxBuildLayerNanos, elapsedNanos);
    }

    public static void beginExecute() { if (active()) executeStarted = System.nanoTime(); }
    public static void endExecute() { if (executeStarted != 0L) { long n = System.nanoTime() - executeStarted; executeNanos += n; maxExecuteNanos = Math.max(maxExecuteNanos, n); executeStarted = 0L; } }

    public static void endFrame() {
        if (!active()) return;
        frames++;
        if (frames < PROFILE_INTERVAL_FRAMES) return;

        double divisor = frames;
        double total = extractNanos + prepareNanos + finishPrepareNanos + executeNanos;
        SodiumRustClient.LOGGER.info(
                "Java ParticleEngine render profile: frames={}, extractAvg={} ms (max={} ms), prepareGroupAvg={} ms (max={} ms), finishPrepareAvg={} ms (max={} ms), buildLayerAvg={} ms (max={} ms, included in prepareGroup), executeGroupAvg={} ms (max={} ms), measuredTotalAvg={} ms",
                frames,
                formatMs(extractNanos / divisor), formatMs(maxExtractNanos),
                formatMs(prepareNanos / divisor), formatMs(maxPrepareNanos),
                formatMs(finishPrepareNanos / divisor), formatMs(maxFinishPrepareNanos),
                formatMs(buildLayerNanos / divisor), formatMs(maxBuildLayerNanos),
                formatMs(executeNanos / divisor), formatMs(maxExecuteNanos),
                formatMs(total / divisor)
        );
        reset();
    }

    private static String formatMs(double nanos) {
        return String.format(java.util.Locale.ROOT, "%.4f", nanos / 1_000_000.0);
    }
}
