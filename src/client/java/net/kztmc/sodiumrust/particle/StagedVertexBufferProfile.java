package net.kztmc.sodiumrust.particle;

/** Render-thread timings and buffer-pool diagnostics for StagedVertexBuffer. */
public final class StagedVertexBufferProfile {
    private static long finalizeStarted;
    private static long transferStarted;
    private static long finalizeNanos;
    private static long transferNanos;
    private static long poolAcquireStarted;
    private static long poolAcquireNanos;
    private static long writeToBufferStarted;
    private static long writeToBufferNanos;
    private static long copyToBufferStarted;
    private static long copyToBufferNanos;
    private static long uploadDrawsStarted;
    private static long uploadDrawsNanos;
    private static long encoderSubmitStarted;
    private static long encoderSubmitNanos;
    private static int writeToBufferCalls;
    private static int copyToBufferCalls;
    private static boolean transferActive;
    private static boolean uploadActive;
    private static long acquireCount;
    private static long reusedCount;
    private static long requestedBytes;
    private static long acquiredBytes;

    private StagedVertexBufferProfile() {}

    public static void beginFinalize() { finalizeStarted = System.nanoTime(); }
    public static void endFinalize() {
        if (finalizeStarted != 0L) {
            finalizeNanos += System.nanoTime() - finalizeStarted;
            finalizeStarted = 0L;
        }
    }
    public static void beginTransfer() {
        transferStarted = System.nanoTime();
        transferActive = true;
    }
    public static void endTransfer() {
        transferActive = false;
        if (transferStarted != 0L) {
            transferNanos += System.nanoTime() - transferStarted;
            transferStarted = 0L;
        }
    }
    public static void beginUpload() { uploadActive = true; }
    public static void endUpload() { uploadActive = false; }
    public static void beginPoolAcquire() { if (uploadActive) poolAcquireStarted = System.nanoTime(); }
    public static void endPoolAcquire() {
        if (poolAcquireStarted != 0L) { poolAcquireNanos += System.nanoTime() - poolAcquireStarted; poolAcquireStarted = 0L; }
    }
    public static void beginUploadDraws() { if (transferActive) uploadDrawsStarted = System.nanoTime(); }
    public static void endUploadDraws() {
        if (uploadDrawsStarted != 0L) { uploadDrawsNanos += System.nanoTime() - uploadDrawsStarted; uploadDrawsStarted = 0L; }
    }
    public static void beginEncoderSubmit() { if (transferActive) encoderSubmitStarted = System.nanoTime(); }
    public static void endEncoderSubmit() {
        if (encoderSubmitStarted != 0L) { encoderSubmitNanos += System.nanoTime() - encoderSubmitStarted; encoderSubmitStarted = 0L; }
    }
    public static void beginWriteToBuffer() { if (transferActive) writeToBufferStarted = System.nanoTime(); }
    public static void endWriteToBuffer() {
        if (writeToBufferStarted != 0L) { writeToBufferNanos += System.nanoTime() - writeToBufferStarted; writeToBufferCalls++; writeToBufferStarted = 0L; }
    }
    public static void beginCopyToBuffer() { if (transferActive) copyToBufferStarted = System.nanoTime(); }
    public static void endCopyToBuffer() {
        if (copyToBufferStarted != 0L) { copyToBufferNanos += System.nanoTime() - copyToBufferStarted; copyToBufferCalls++; copyToBufferStarted = 0L; }
    }
    public static void recordAcquireRequest(int minSize) {
        acquireCount++;
        requestedBytes += Math.max(0, minSize);
    }
    public static void recordReuse(boolean reused) { if (reused) reusedCount++; }
    public static void recordAcquiredBuffer(long size) { acquiredBytes += Math.max(0L, size); }
    public static long consumeFinalizeNanos() { long v=finalizeNanos; finalizeNanos=0L; return v; }
    public static long consumeTransferNanos() { long v=transferNanos; transferNanos=0L; return v; }
    public static long consumePoolAcquireNanos() { long v=poolAcquireNanos; poolAcquireNanos=0L; return v; }
    public static long consumeWriteToBufferNanos() { long v=writeToBufferNanos; writeToBufferNanos=0L; return v; }
    public static long consumeUploadDrawsNanos() { long v=uploadDrawsNanos; uploadDrawsNanos=0L; return v; }
    public static long consumeEncoderSubmitNanos() { long v=encoderSubmitNanos; encoderSubmitNanos=0L; return v; }
    public static long consumeCopyToBufferNanos() { long v=copyToBufferNanos; copyToBufferNanos=0L; return v; }
    public static int consumeWriteToBufferCalls() { int v=writeToBufferCalls; writeToBufferCalls=0; return v; }
    public static int consumeCopyToBufferCalls() { int v=copyToBufferCalls; copyToBufferCalls=0; return v; }
    public static long consumeAcquireCount() { long v=acquireCount; acquireCount=0L; return v; }
    public static long consumeReusedCount() { long v=reusedCount; reusedCount=0L; return v; }
    public static long consumeRequestedBytes() { long v=requestedBytes; requestedBytes=0L; return v; }
    public static long consumeAcquiredBytes() { long v=acquiredBytes; acquiredBytes=0L; return v; }
}
