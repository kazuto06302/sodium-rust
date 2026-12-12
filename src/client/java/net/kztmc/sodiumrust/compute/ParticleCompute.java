package net.kztmc.sodiumrust.compute;

import net.kztmc.sodiumrust.bridge.NativeBridge;

import java.util.Objects;

public final class ParticleCompute {

    private ParticleCompute() {
    }

    /**
     * Updates a batch of particles using the Rust compute engine.
     *
     * @param positions XYZ coordinates, length = particleCount * 3
     * @param velocities XYZ velocities, length = particleCount * 3
     * @param ages particle ages
     * @param lifetimes particle lifetimes
     * @param deltaTime elapsed time in seconds
     * @param gravity gravity acceleration in blocks/s²
     * @return number of alive particles, or a negative status code
     */
    public static int update(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes,
            float deltaTime,
            float gravity
    ) {
        Objects.requireNonNull(positions);
        Objects.requireNonNull(velocities);
        Objects.requireNonNull(ages);
        Objects.requireNonNull(lifetimes);

        if (positions.length % 3 != 0
                || positions.length != velocities.length
                || ages.length != lifetimes.length
                || positions.length / 3 != ages.length) {
            throw new IllegalArgumentException("Invalid particle batch dimensions.");
        }

        if (!Float.isFinite(deltaTime)
                || !Float.isFinite(gravity)
                || deltaTime < 0.0f
                || gravity < 0.0f) {
            throw new IllegalArgumentException("Invalid particle simulation parameters.");
        }

        return NativeBridge.nativeUpdateParticles(
                positions,
                velocities,
                ages,
                lifetimes,
                deltaTime,
                gravity
        );
    }
}