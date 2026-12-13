package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.compute.ParticleBuffer;

/**
 * Reusable Java-side snapshot containing only the data needed to build particle vertices.
 *
 * This is the handoff boundary for the experimental custom renderer. It deliberately
 * contains no Minecraft Particle instances and performs no per-particle allocations.
 * All methods are intended to run on the client/render thread.
 */
public final class RustParticleRenderSnapshot {
    private float[] previousPositions = new float[0];
    private float[] positions = new float[0];
    private float[] ages = new float[0];
    private float[] lifetimes = new float[0];
    private float[] sizes = new float[0];
    private float[] colors = new float[0];
    private float[] rotations = new float[0];
    private int[] spriteIndices = new int[0];
    private int count;

    /**
     * Downloads the current native render state into reusable arrays.
     *
     * @return number of particles represented by this snapshot
     */
    public int capture(ParticleBuffer buffer) {
        if (buffer == null) {
            throw new IllegalArgumentException("Particle buffer must not be null.");
        }

        int requiredCount = buffer.particleCount();
        ensureCapacity(requiredCount);
        buffer.downloadRenderSnapshot(previousPositions, positions, ages, lifetimes, sizes, colors, rotations, spriteIndices);
        count = requiredCount;
        return count;
    }

    /** XYZ-packed previous-tick positions for interpolation. */
    public float[] previousPositions() {
        return previousPositions;
    }

    /** XYZ-packed current positions; only the first {@code count() * 3} values are active. */
    public float[] positions() {
        return positions;
    }

    /** Particle ages in seconds; only the first {@code count()} values are active. */
    public float[] ages() {
        return ages;
    }

    /** Particle lifetimes in seconds; only the first {@code count()} values are active. */
    public float[] lifetimes() {
        return lifetimes;
    }

    /** Per-particle quad half-size in world units. */
    public float[] sizes() {
        return sizes;
    }

    /** RGBA colors, four floats per particle. */
    public float[] colors() {
        return colors;
    }

    /** Per-particle quad rotation in radians. */
    public float[] rotations() {
        return rotations;
    }

    /** Per-particle index into the renderer's sprite palette. */
    public int[] spriteIndices() {
        return spriteIndices;
    }

    public int count() {
        return count;
    }

    private void ensureCapacity(int requiredCount) {
        if (requiredCount < 0 || requiredCount > Integer.MAX_VALUE / 3) {
            throw new IllegalArgumentException("Invalid particle count: " + requiredCount);
        }
        int requiredPositions = requiredCount * 3;
        if (previousPositions.length < requiredPositions) {
            previousPositions = new float[growCapacity(previousPositions.length, requiredPositions)];
        }
        if (positions.length < requiredPositions) {
            positions = new float[growCapacity(positions.length, requiredPositions)];
        }
        if (lifetimes.length < requiredCount) {
            lifetimes = new float[growCapacity(lifetimes.length, requiredCount)];
        }
        int requiredColors = Math.multiplyExact(requiredCount, 4);
        if (colors.length < requiredColors) {
            colors = new float[growCapacity(colors.length, requiredColors)];
        }
        if (sizes.length < requiredCount) {
            sizes = new float[growCapacity(sizes.length, requiredCount)];
        }
        if (rotations.length < requiredCount) {
            rotations = new float[growCapacity(rotations.length, requiredCount)];
        }
        if (spriteIndices.length < requiredCount) {
            spriteIndices = new int[growCapacity(spriteIndices.length, requiredCount)];
        }
        if (ages.length < requiredCount) {
            ages = new float[growCapacity(ages.length, requiredCount)];
        }
    }

    private static int growCapacity(int current, int required) {
        int grown = Math.max(16, current);
        while (grown < required) {
            int next = grown + (grown >> 1);
            if (next <= grown) {
                return required;
            }
            grown = next;
        }
        return grown;
    }
}
