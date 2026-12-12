package net.kztmc.sodiumrust.compute;

import net.kztmc.sodiumrust.bridge.NativeBridge;

/**
 * Java-side owner of an opaque Rust particle-buffer handle.
 * Particle data remains owned by Rust between upload/download calls.
 */
public final class ParticleBuffer implements AutoCloseable {
    private volatile long handle;
    private volatile int particleCount;
    private volatile int capacity;

    private ParticleBuffer(long handle, int particleCount) {
        this.handle = handle;
        this.particleCount = particleCount;
        this.capacity = particleCount;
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
            throw new IllegalStateException("Rust failed to create the particle buffer.");
        }
        return new ParticleBuffer(handle, ages.length);
    }

    public int particleCount() {
        return particleCount;
    }

    /** Returns the reserved capacity, measured in particles. */
    public int capacity() {
        return capacity;
    }

    /**
     * Reserves storage for at least requiredCapacity particles without
     * changing the current particle count or existing particle data.
     */
    public synchronized void ensureCapacity(int requiredCapacity) {
        if (requiredCapacity < 0 || requiredCapacity < particleCount) {
            throw new IllegalArgumentException(
                    "Capacity must be non-negative and at least the current particle count."
            );
        }
        if (requiredCapacity <= capacity) {
            return;
        }

        int status = NativeBridge.nativeEnsureParticleBufferCapacity(
                requireOpen(), requiredCapacity
        );
        checkStatus("ensure capacity", status);
        capacity = requiredCapacity;
    }

    /** Updates the Rust-owned buffer and returns the number of live particles. */
    public int update(float deltaTime, float gravity) {
        int result = NativeBridge.nativeUpdateParticleBuffer(
                requireOpen(), deltaTime, gravity
        );
        if (result < 0) {
            throw nativeFailure("update", result);
        }
        return result;
    }

    /**
     * Replaces all particle data. The particle count may change; reserved
     * capacity is retained and expanded automatically when needed.
     */
    public synchronized void upload(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    ) {
        validateArrays(positions, velocities, ages, lifetimes);
        int status = NativeBridge.nativeUploadParticles(
                requireOpen(), positions, velocities, ages, lifetimes
        );
        checkStatus("upload", status);
        particleCount = ages.length;
        capacity = Math.max(capacity, particleCount);
    }

    /** Downloads positions, velocities and ages for the current particle count. */
    public void download(float[] positions, float[] velocities, float[] ages) {
        if (positions == null || velocities == null || ages == null) {
            throw new IllegalArgumentException("Output arrays must not be null.");
        }

        int count = particleCount;
        if (positions.length != count * 3
                || velocities.length != count * 3
                || ages.length != count) {
            throw new IllegalArgumentException("Output array lengths do not match the buffer.");
        }

        int status = NativeBridge.nativeDownloadParticles(
                requireOpen(), positions, velocities, ages
        );
        checkStatus("download", status);
    }

    @Override
    public synchronized void close() {
        long currentHandle = handle;
        if (currentHandle == 0L) {
            return;
        }
        handle = 0L;

        int status = NativeBridge.nativeDestroyParticleBuffer(currentHandle);
        // Shutdown clears the registry; closing a Java wrapper afterwards is harmless.
        if (status != 0 && status != -5) {
            throw nativeFailure("destroy", status);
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

    /** Benchmark-only update: [compute time in ns, active particle count]. */
    public long[] benchmarkUpdate(float deltaTime, float gravity) {
        return NativeBridge.nativeBenchmarkParticleBufferUpdate(
                requireOpen(), deltaTime, gravity
        );
    }
}
