package net.kztmc.sodiumrust.particle;

/**
 * Render-thread timings captured around internal StagedVertexBuffer phases.
 */
public final class StagedVertexBufferProfile {
    private static long finalizeStarted;
    private static long transferStarted;
    private static long finalizeNanos;
    private static long transferNanos;

    private StagedVertexBufferProfile() {}

    public static void beginFinalize() {
        finalizeStarted = System.nanoTime();
    }

    public static void endFinalize() {
        if (finalizeStarted != 0L) {
            finalizeNanos += System.nanoTime() - finalizeStarted;
            finalizeStarted = 0L;
        }
    }

    public static void beginTransfer() {
        transferStarted = System.nanoTime();
    }

    public static void endTransfer() {
        if (transferStarted != 0L) {
            transferNanos += System.nanoTime() - transferStarted;
            transferStarted = 0L;
        }
    }

    public static long consumeFinalizeNanos() {
        long value = finalizeNanos;
        finalizeNanos = 0L;
        return value;
    }

    public static long consumeTransferNanos() {
        long value = transferNanos;
        transferNanos = 0L;
        return value;
    }
}
