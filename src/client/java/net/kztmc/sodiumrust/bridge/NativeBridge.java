package net.kztmc.sodiumrust.bridge;

public final class NativeBridge {
    public static final int PROTOCOL_VERSION = 1;
    public static final int STATUS_OK = 0;

    private NativeBridge() {
    }

    public static native int nativeInitialize(int protocolVersion);

    /**
     * Returns:
     * [protocol, cameraX, cameraY, cameraZ, forwardX, forwardY, forwardZ]
     *
     * This is a JNI/compute smoke test, not a rendering call.
     */
    public static native float[] nativeProbe(
            float cameraX,
            float cameraY,
            float cameraZ,
            float yawDegrees,
            float pitchDegrees
    );

    public static native void nativeShutdown();

    public static native int nativeUpdateParticles(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes,
            float deltaTime,
            float gravity
    );

    public static native long[] nativeBenchmarkParticleUpdate(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes,
            float deltaTime,
            float gravity,
            int mode
    );

    public static native long nativeCreateParticleBuffer(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    );

    public static native int nativeUploadParticles(
            long handle,
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    );

    public static native int nativeEnsureParticleBufferCapacity(
            long handle,
            int requiredCapacity
    );

    public static native int nativeSpawnParticles(long handle, float[] positions, float[] velocities, float[] lifetimes);

    public static native int nativeSpawnParticlesWithAttributes(
            long handle, float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, int[] spriteIndices
    );

    public static native int nativeGetActiveCount(long handle);

    public static native int nativeUpdateParticleBuffer(
            long handle,
            float deltaTime,
            float gravity
    );

    public static native int nativeDownloadParticles(
            long handle,
            float[] positionsOut,
            float[] velocitiesOut,
            float[] agesOut
    );

    /**
     * Downloads particle state and stable IDs in one JNI call.
     * All output arrays may be larger than the active particle count.
     */
    public static native int nativeDownloadParticleSnapshot(
            long handle,
            float[] positionsOut,
            float[] velocitiesOut,
            float[] agesOut,
            long[] idsOut
    );

    /**
     * Downloads render-relevant state: previous/current packed xyz positions, ages, lifetimes, sizes, colors, rotations and sprite palette indices.
     * Output arrays may be larger than the active count; only active prefixes are written.
     */
    public static native int nativeDownloadParticleRenderSnapshot(
            long handle,
            float[] previousPositionsOut,
            float[] positionsOut,
            float[] agesOut,
            float[] lifetimesOut,
            float[] sizesOut,
            float[] colorsOut,
            float[] rotationsOut,
            int[] spriteIndicesOut
    );

    public static native int nativeSetParticleSpriteIndices(long handle, int[] spriteIndices);

    public static native int nativeSetParticleSizes(long handle, float[] sizes);

    public static native int nativeSetParticleColors(long handle, float[] rgbaColors);

    public static native int nativeSetParticleRotations(long handle, float[] rotations);

    /** Downloads stable particle IDs in the same order as the particle data arrays. */
    public static native int nativeDownloadParticleIds(long handle, long[] idsOut);

    public static native int nativeDestroyParticleBuffer(long handle);

    public static native long[] nativeBenchmarkParticleBufferUpdate(
            long handle,
            float deltaTime,
            float gravity
    );
}
