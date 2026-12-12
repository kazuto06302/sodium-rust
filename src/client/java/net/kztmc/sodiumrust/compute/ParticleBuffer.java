package net.kztmc.sodiumrust.compute;

import net.kztmc.sodiumrust.bridge.NativeBridge;

/**
 * Java-side owner of an opaque Rust particle-buffer handle.
 *
 * The particle data itself remains owned by Rust between upload/download calls.
 */
public final class ParticleBuffer implements AutoCloseable {
    private volatile long handle;
    private final int particleCount;

    private ParticleBuffer(long handle, int particleCount) {
        this.handle = handle;
        this.particleCount = particleCount;
    }

    public static ParticleBuffer create(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    ) {
        validateArrays(positions, velocities, ages, lifetimes);

        long handle = NativeBridge.nativeCreateParticleBuffer(
                positions, velocities, ages, lifetimes
        );

        if (handle <= 0L) {
            throw new IllegalStateException(
                    "Rust failed to create the particle buffer."
            );
        }

        return new ParticleBuffer(handle, ages.length);
    }

    public int particleCount() {
        return particleCount;
    }

    /**
     * Updates the Rust-owned buffer. Returns the number of particles updated.
     */
    public int update(float deltaTime, float gravity) {
        long currentHandle = requireOpen();
        int result = NativeBridge.nativeUpdateParticleBuffer(
                currentHandle, deltaTime, gravity
        );

        if (result < 0) {
            throw nativeFailure("update", result);
        }

        return result;
    }

    /**
     * Replaces the complete Rust-side data. The particle count may change.
     * This ParticleBuffer's particleCount remains the original count, so create
     * a new ParticleBuffer if the count changes.
     */
    public void upload(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    ) {
        validateArrays(positions, velocities, ages, lifetimes);

        if (ages.length != particleCount) {
            throw new IllegalArgumentException(
                    "Particle count cannot change through this wrapper. Create a new buffer."
            );
        }

        int result = NativeBridge.nativeUploadParticles(
                requireOpen(), positions, velocities, ages, lifetimes
        );

        checkStatus("upload", result);
    }

    /**
     * Downloads positions, velocities and ages from Rust into Java arrays.
     * Output arrays must have exactly the buffer's expected lengths.
     */
    public void download(
            float[] positions,
            float[] velocities,
            float[] ages
    ) {
        if (positions == null || velocities == null || ages == null) {
            throw new IllegalArgumentException("Output arrays must not be null.");
        }

        if (positions.length != particleCount * 3
                || velocities.length != particleCount * 3
                || ages.length != particleCount) {
            throw new IllegalArgumentException("Output array lengths do not match the buffer.");
        }

        int result = NativeBridge.nativeDownloadParticles(
                requireOpen(), positions, velocities, ages
        );

        checkStatus("download", result);
    }

    @Override
    public synchronized void close() {
        long currentHandle = handle;
        if (currentHandle == 0L) {
            return;
        }

        // Mark closed first, making repeated close() calls harmless.
        handle = 0L;

        int result = NativeBridge.nativeDestroyParticleBuffer(currentHandle);
        if (result != 0) {
            throw nativeFailure("destroy", result);
        }
    }

    private long requireOpen() {
        long currentHandle = handle;
        if (currentHandle == 0L) {
            throw new IllegalStateException("ParticleBuffer is already closed.");
        }
        return currentHandle;
    }

    private static void validateArrays(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    ) {
        if (positions == null || velocities == null || ages == null || lifetimes == null) {
            throw new IllegalArgumentException("Particle arrays must not be null.");
        }

        if (ages.length > Integer.MAX_VALUE / 3
                || positions.length != ages.length * 3
                || velocities.length != ages.length * 3
                || lifetimes.length != ages.length) {
            throw new IllegalArgumentException("Particle array lengths are inconsistent.");
        }
    }

    private static void checkStatus(String operation, int status) {
        if (status != 0) {
            throw nativeFailure(operation, status);
        }
    }

    private static IllegalStateException nativeFailure(String operation, int status) {
        return new IllegalStateException(
                "Rust particle buffer " + operation + " failed (status=" + status + ")."
        );
    }

    /**
     * Benchmark-only update.
     *
     * Returns:
     * [0] Rust computation time in nanoseconds
     * [1] Active particle count
     */
    public long[] benchmarkUpdate(float deltaTime, float gravity) {
        return NativeBridge.nativeBenchmarkParticleBufferUpdate(
                requireOpen(),
                deltaTime,
                gravity
        );
    }
}
