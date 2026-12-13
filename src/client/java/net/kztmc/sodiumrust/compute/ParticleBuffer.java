package net.kztmc.sodiumrust.compute;

import net.kztmc.sodiumrust.bridge.NativeBridge;
import net.kztmc.sodiumrust.particle.ParticleSprite;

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

    /** Number of currently live particles in the native buffer. */
    public int particleCount() {
        return particleCount;
    }

    public int activeCount() {
        int count = NativeBridge.nativeGetActiveCount(requireOpen());
        if (count < 0) {
            throw nativeFailure("get active count", count);
        }
        particleCount = count;
        return count;
    }

    /** Appends one particle; lifetime must be greater than zero. */
    public synchronized void spawn(float x, float y, float z,
                                   float velocityX, float velocityY, float velocityZ,
                                   float lifetime) {
        spawnBatch(new float[]{x, y, z}, new float[]{velocityX, velocityY, velocityZ},
                new float[]{lifetime});
    }

    /** Appends a batch. Each particle starts with age zero. */
    public synchronized void spawnBatch(float[] positions, float[] velocities, float[] lifetimes) {
        validateSpawnArrays(positions, velocities, lifetimes);
        int required = Math.addExact(particleCount, lifetimes.length);
        ensureCapacity(required);
        int status = NativeBridge.nativeSpawnParticles(requireOpen(), positions, velocities, lifetimes);
        checkStatus("spawn", status);
        particleCount = required;
    }

    /**
     * Appends a batch and returns the exact stable IDs assigned to those particles.
     *
     * The append and ID snapshot run under the same wrapper lock, preventing
     * another operation through this ParticleBuffer from changing the tail
     * between spawning and retrieving the IDs.
     */
    public synchronized long[] spawnBatchAndGetIds(
            float[] positions,
            float[] velocities,
            float[] lifetimes
    ) {
        validateSpawnArrays(positions, velocities, lifetimes);
        int previousCount = particleCount;
        spawnBatch(positions, velocities, lifetimes);

        long[] allIds = new long[particleCount];
        downloadParticleIds(allIds);
        return java.util.Arrays.copyOfRange(allIds, previousCount, particleCount);
    }

    /**
     * Appends particles with size, packed RGBA, rotation (radians), and sprite index
     * initialized in Rust during the same native call.
     */
    public synchronized void spawnBatch(float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, int[] spriteIndices) {
        validateSpawnArrays(positions, velocities, lifetimes);
        int count = lifetimes.length;
        if (sizes == null || sizes.length != count || rgbaColors == null
                || rgbaColors.length != Math.multiplyExact(count, 4)
                || rotations == null || rotations.length != count
                || spriteIndices == null || spriteIndices.length != count) {
            throw new IllegalArgumentException("Particle render attribute array lengths are inconsistent.");
        }
        int required = Math.addExact(particleCount, count);
        ensureCapacity(required);
        int status = NativeBridge.nativeSpawnParticlesWithAttributes(
                requireOpen(), positions, velocities, lifetimes, sizes, rgbaColors, rotations, spriteIndices);
        checkStatus("spawn with render attributes", status);
        particleCount = required;
    }

    /** Attribute-aware overload accepting the public sprite enum. */
    public synchronized void spawnBatch(float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, ParticleSprite[] sprites) {
        if (lifetimes == null || sprites == null || sprites.length != lifetimes.length) {
            throw new IllegalArgumentException("Sprite count must match the particle batch size.");
        }
        int[] indices = new int[sprites.length];
        for (int i = 0; i < sprites.length; i++) {
            if (sprites[i] == null) throw new IllegalArgumentException("Particle sprite at index " + i + " must not be null.");
            indices[i] = sprites[i].index();
        }
        spawnBatch(positions, velocities, lifetimes, sizes, rgbaColors, rotations, indices);
    }

    private static void validateSpawnArrays(float[] positions, float[] velocities, float[] lifetimes) {
        if (positions == null || velocities == null || lifetimes == null
                || lifetimes.length > Integer.MAX_VALUE / 3
                || positions.length != lifetimes.length * 3
                || velocities.length != lifetimes.length * 3) {
            throw new IllegalArgumentException("Particle spawn array lengths are inconsistent.");
        }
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
    public synchronized int update(float deltaTime, float gravity) {
        int result = NativeBridge.nativeUpdateParticleBuffer(
                requireOpen(), deltaTime, gravity
        );
        if (result < 0) {
            throw nativeFailure("update", result);
        }
        particleCount = result;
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

    /**
     * Downloads positions, velocities and ages into reusable output arrays.
     * Arrays may be larger than the live particle count; only the active prefix is written.
     */
    public synchronized void download(float[] positions, float[] velocities, float[] ages) {
        if (positions == null || velocities == null || ages == null) {
            throw new IllegalArgumentException("Output arrays must not be null.");
        }

        int count = particleCount;
        if (positions.length < count * 3
                || velocities.length < count * 3
                || ages.length < count) {
            throw new IllegalArgumentException("Output arrays are smaller than the active particle count.");
        }

        int status = NativeBridge.nativeDownloadParticles(
                requireOpen(), positions, velocities, ages
        );
        checkStatus("download", status);
    }

    /**
     * Downloads positions, velocities, ages and stable IDs in a single JNI call.
     * Output arrays may be larger than the active count; only their active prefixes are written.
     */
    public synchronized void downloadSnapshot(
            float[] positionsOut,
            float[] velocitiesOut,
            float[] agesOut,
            long[] idsOut
    ) {
        if (positionsOut == null || velocitiesOut == null || agesOut == null || idsOut == null) {
            throw new IllegalArgumentException("Snapshot output arrays must not be null.");
        }
        int count = particleCount;
        int vectorLength = Math.multiplyExact(count, 3);
        if (positionsOut.length < vectorLength
                || velocitiesOut.length < vectorLength
                || agesOut.length < count
                || idsOut.length < count) {
            throw new IllegalArgumentException("Snapshot output arrays are smaller than the active particle count.");
        }
        int status = NativeBridge.nativeDownloadParticleSnapshot(
                requireOpen(), positionsOut, velocitiesOut, agesOut, idsOut
        );
        checkStatus("download snapshot", status);
    }

    /**
     * Downloads only the state required to build particle vertices.
     * Positions are xyz-packed (three floats per particle); ages use one float per particle.
     * Reuse the supplied arrays between frames to avoid per-frame Java allocations.
     */
    public synchronized void downloadRenderSnapshot(
            float[] previousPositionsOut,
            float[] positionsOut,
            float[] agesOut,
            float[] lifetimesOut,
            float[] sizesOut,
            float[] colorsOut,
            float[] rotationsOut,
            int[] spriteIndicesOut
    ) {
        if (previousPositionsOut == null || positionsOut == null || agesOut == null || lifetimesOut == null || sizesOut == null || colorsOut == null || rotationsOut == null || spriteIndicesOut == null) {
            throw new IllegalArgumentException("Render snapshot output arrays must not be null.");
        }
        int count = particleCount;
        int vectorLength = Math.multiplyExact(count, 3);
        if (previousPositionsOut.length < vectorLength || positionsOut.length < vectorLength
                || agesOut.length < count || lifetimesOut.length < count || sizesOut.length < count || colorsOut.length < Math.multiplyExact(count, 4) || rotationsOut.length < count || spriteIndicesOut.length < count) {
            throw new IllegalArgumentException("Render snapshot arrays are smaller than the active particle count.");
        }
        int status = NativeBridge.nativeDownloadParticleRenderSnapshot(
                requireOpen(), previousPositionsOut, positionsOut, agesOut, lifetimesOut, sizesOut, colorsOut, rotationsOut, spriteIndicesOut
        );
        checkStatus("download render snapshot", status);
    }

    /**
     * Replaces the sprite palette index for every active particle.
     * Indices are validated against the renderer's fixed sprite palette.
     */
    public synchronized void setSpriteIndices(int[] spriteIndices) {
        if (spriteIndices == null || spriteIndices.length != particleCount) {
            throw new IllegalArgumentException("Sprite index count must match the active particle count.");
        }
        int status = NativeBridge.nativeSetParticleSpriteIndices(requireOpen(), spriteIndices);
        checkStatus("set particle sprite indices", status);
    }

    /** Replaces the half-size (world units) of every active particle. */
    public synchronized void setSizes(float[] sizes) {
        if (sizes == null || sizes.length != particleCount) {
            throw new IllegalArgumentException("Size count must match the active particle count.");
        }
        int status = NativeBridge.nativeSetParticleSizes(requireOpen(), sizes);
        checkStatus("set particle sizes", status);
    }

    /**
     * Replaces per-particle RGBA colors. The array is packed as four floats
     * per particle in red, green, blue, alpha order; each component is in [0, 1].
     */
    public synchronized void setColors(float[] rgbaColors) {
        int expectedLength = Math.multiplyExact(particleCount, 4);
        if (rgbaColors == null || rgbaColors.length != expectedLength) {
            throw new IllegalArgumentException("RGBA color array must contain exactly four floats per active particle.");
        }
        int status = NativeBridge.nativeSetParticleColors(requireOpen(), rgbaColors);
        checkStatus("set particle colors", status);
    }

    /** Replaces per-particle quad rotations in radians. */
    public synchronized void setRotations(float[] rotations) {
        if (rotations == null || rotations.length != particleCount) {
            throw new IllegalArgumentException("Rotation count must match the active particle count.");
        }
        int status = NativeBridge.nativeSetParticleRotations(requireOpen(), rotations);
        checkStatus("set particle rotations", status);
    }

    /** Sets every active particle's sprite using the public sprite enum. */
    public synchronized void setSprites(ParticleSprite[] sprites) {
        if (sprites == null || sprites.length != particleCount) {
            throw new IllegalArgumentException("Sprite count must match the active particle count.");
        }
        int[] indices = new int[sprites.length];
        for (int i = 0; i < sprites.length; i++) {
            if (sprites[i] == null) {
                throw new IllegalArgumentException("Particle sprite at index " + i + " must not be null.");
            }
            indices[i] = sprites[i].index();
        }
        setSpriteIndices(indices);
    }

    /**
     * Downloads stable particle IDs in the current compacted buffer order.
     * IDs remain unchanged when earlier particles expire and the buffer compacts.
     */
    public long[] downloadParticleIds() {
        long[] ids = new long[particleCount];
        downloadParticleIds(ids);
        return ids;
    }

    /**
     * Downloads stable IDs into a reusable output array. Arrays may be larger
     * than the live count; only the active prefix is written.
     */
    public synchronized void downloadParticleIds(long[] idsOut) {
        if (idsOut == null || idsOut.length < particleCount) {
            throw new IllegalArgumentException("ID output array is smaller than the active particle count.");
        }
        int status = NativeBridge.nativeDownloadParticleIds(requireOpen(), idsOut);
        checkStatus("download particle IDs", status);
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
    public synchronized long[] benchmarkUpdate(float deltaTime, float gravity) {
        long[] result = NativeBridge.nativeBenchmarkParticleBufferUpdate(
                requireOpen(), deltaTime, gravity
        );
        if (result == null || result.length < 2 || result[0] < 0L || result[1] < 0L
                || result[1] > Integer.MAX_VALUE) {
            throw new IllegalStateException("Rust particle buffer benchmark update failed.");
        }
        particleCount = (int) result[1];
        return result;
    }
}
