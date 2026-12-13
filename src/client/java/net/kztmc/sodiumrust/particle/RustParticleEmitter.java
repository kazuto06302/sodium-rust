package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.RustParticleClientRuntime;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Opt-in API for spawning particles directly into Sodium-Rust's experimental
 * Rust simulation and custom renderer. This does not intercept vanilla particle
 * providers or create Minecraft Particle objects.
 *
 * All methods must be called on the Minecraft client thread.
 */
public final class RustParticleEmitter {
    private RustParticleEmitter() {}

    /**
     * Appends a batch to the current client world.
     *
     * @param positions packed XYZ positions (three floats per particle)
     * @param velocities packed XYZ velocities in blocks per second
     * @param lifetimes lifetime in seconds, one per particle
     * @param sizes half-size in world units, one per particle
     * @param rgbaColors packed red, green, blue, alpha floats (four per particle)
     * @param rotations quad rotation in radians, one per particle
     * @param spriteIndices indices from the fixed built-in particle sprite palette
     */
    public static void spawnBatch(ClientLevel level,
            float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, int[] spriteIndices) {
        RustParticleClientRuntime.spawnRenderedBatch(
                level, positions, velocities, lifetimes, sizes, rgbaColors, rotations, spriteIndices);
    }

    /** Same as {@link #spawnBatch}, accepting the built-in sprite enum. */
    public static void spawnBatch(ClientLevel level,
            float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, ParticleSprite[] sprites) {
        RustParticleClientRuntime.spawnRenderedBatch(
                level, positions, velocities, lifetimes, sizes, rgbaColors, rotations, sprites);
    }
}
