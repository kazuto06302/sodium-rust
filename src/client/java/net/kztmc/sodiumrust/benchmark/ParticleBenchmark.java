package net.kztmc.sodiumrust.benchmark;

import net.kztmc.sodiumrust.bridge.NativeBridge;

import java.util.Arrays;

public final class ParticleBenchmark {

    private static final float DELTA_TIME = 0.05f;
    private static final float GRAVITY = 9.81f;

    private static final int WARMUP = 20;
    private static final int ITERATIONS = 100;

    private ParticleBenchmark() {
    }

    public static void run(int count) {
        float[] basePositions = new float[count * 3];
        float[] baseVelocities = new float[count * 3];
        float[] baseAges = new float[count];
        float[] lifetimes = new float[count];

        Arrays.fill(baseVelocities, 1.0f);
        Arrays.fill(lifetimes, 1000.0f);

        System.out.println("========== Sodium-Rust Benchmark ==========");
        System.out.println("Particles: " + count);
        System.out.println("Warmup: " + WARMUP);
        System.out.println("Iterations: " + ITERATIONS);

        benchmarkJava(
                basePositions,
                baseVelocities,
                baseAges,
                lifetimes
        );

        benchmarkRust(
                basePositions,
                baseVelocities,
                baseAges,
                lifetimes,
                0,
                "Rust Sequential"
        );

        benchmarkRust(
                basePositions,
                baseVelocities,
                baseAges,
                lifetimes,
                1,
                "Rust Rayon"
        );

        System.out.println("============================================");
    }

    private static void benchmarkJava(
            float[] basePositions,
            float[] baseVelocities,
            float[] baseAges,
            float[] lifetimes
    ) {
        float[] positions = new float[basePositions.length];
        float[] velocities = new float[baseVelocities.length];
        float[] ages = new float[baseAges.length];

        for (int i = 0; i < WARMUP; i++) {
            reset(positions, velocities, ages,
                    basePositions, baseVelocities, baseAges);

            updateJava(positions, velocities, ages, lifetimes);
        }

        long total = 0;

        for (int i = 0; i < ITERATIONS; i++) {
            reset(positions, velocities, ages,
                    basePositions, baseVelocities, baseAges);

            long start = System.nanoTime();

            updateJava(positions, velocities, ages, lifetimes);

            total += System.nanoTime() - start;
        }

        printResult("Java Sequential", total);
    }

    private static void benchmarkRust(
            float[] basePositions,
            float[] baseVelocities,
            float[] baseAges,
            float[] lifetimes,
            int mode,
            String name
    ) {
        float[] positions = new float[basePositions.length];
        float[] velocities = new float[baseVelocities.length];
        float[] ages = new float[baseAges.length];

        // Warmup
        for (int i = 0; i < WARMUP; i++) {
            reset(positions, velocities, ages,
                    basePositions, baseVelocities, baseAges);

            NativeBridge.nativeBenchmarkParticleUpdate(
                    positions,
                    velocities,
                    ages,
                    lifetimes,
                    DELTA_TIME,
                    GRAVITY,
                    mode
            );
        }

        long totalJni = 0;
        long totalRust = 0;

        for (int i = 0; i < ITERATIONS; i++) {
            reset(positions, velocities, ages,
                    basePositions, baseVelocities, baseAges);

            long start = System.nanoTime();

            long[] result = NativeBridge.nativeBenchmarkParticleUpdate(
                    positions,
                    velocities,
                    ages,
                    lifetimes,
                    DELTA_TIME,
                    GRAVITY,
                    mode
            );

            long elapsed = System.nanoTime() - start;

            if (result == null || result.length != 2 || result[0] < 0) {
                throw new IllegalStateException(
                        name + " benchmark failed"
                );
            }

            totalJni += elapsed;
            totalRust += result[0];
        }

        printResult(name + " (Rust compute)", totalRust);
        printResult(name + " (JNI total)", totalJni);
    }

    private static void updateJava(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] lifetimes
    ) {
        for (int i = 0; i < ages.length; i++) {
            if (ages[i] >= lifetimes[i]) {
                continue;
            }

            int offset = i * 3;

            velocities[offset + 1] -= GRAVITY * DELTA_TIME;

            positions[offset] += velocities[offset] * DELTA_TIME;
            positions[offset + 1] += velocities[offset + 1] * DELTA_TIME;
            positions[offset + 2] += velocities[offset + 2] * DELTA_TIME;

            ages[i] += DELTA_TIME;
        }
    }

    private static void reset(
            float[] positions,
            float[] velocities,
            float[] ages,
            float[] basePositions,
            float[] baseVelocities,
            float[] baseAges
    ) {
        System.arraycopy(basePositions, 0, positions, 0, positions.length);
        System.arraycopy(baseVelocities, 0, velocities, 0, velocities.length);
        System.arraycopy(baseAges, 0, ages, 0, ages.length);
    }

    private static void printResult(String name, long totalNs) {
        double averageUs = totalNs / (double) ITERATIONS / 1000.0;

        System.out.printf(
                "%-30s %.3f us/update%n",
                name,
                averageUs
        );
    }
}