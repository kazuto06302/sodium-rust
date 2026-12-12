package net.kztmc.sodiumrust.benchmark;

import net.kztmc.sodiumrust.compute.ParticleBuffer;

import java.util.Arrays;

public final class NativeParticleBufferBenchmark {

    private static final float DELTA_TIME = 0.05f;
    private static final float GRAVITY = 9.81f;

    private static final int WARMUP = 20;
    private static final int ITERATIONS = 100;

    private NativeParticleBufferBenchmark() {
    }

    public static void run(int count) {
        float[] positions = new float[count * 3];
        float[] velocities = new float[count * 3];
        float[] ages = new float[count];
        float[] lifetimes = new float[count];

        Arrays.fill(velocities, 1.0f);
        Arrays.fill(lifetimes, 1000.0f);

        long createStart = System.nanoTime();

        try (ParticleBuffer buffer = ParticleBuffer.create(
                positions,
                velocities,
                ages,
                lifetimes
        )) {
            long createTime = System.nanoTime() - createStart;

            // Warmup
            for (int i = 0; i < WARMUP; i++) {
                buffer.benchmarkUpdate(DELTA_TIME, GRAVITY);
            }

            long totalJavaTime = 0;
            long totalRustTime = 0;

            for (int i = 0; i < ITERATIONS; i++) {
                long start = System.nanoTime();

                long[] result = buffer.benchmarkUpdate(
                        DELTA_TIME,
                        GRAVITY
                );

                totalJavaTime += System.nanoTime() - start;
                totalRustTime += result[0];
            }

            double javaUs =
                    totalJavaTime / (double) ITERATIONS / 1000.0;

            double rustUs =
                    totalRustTime / (double) ITERATIONS / 1000.0;

            System.out.println(
                    "========== Native Buffer Benchmark =========="
            );

            System.out.println("Particles: " + count);
            System.out.println("Warmup: " + WARMUP);
            System.out.println("Iterations: " + ITERATIONS);

            System.out.printf(
                    "Native Buffer Create + Upload  %.3f us%n",
                    createTime / 1000.0
            );

            System.out.printf(
                    "Rust Native Buffer (compute)   %.3f us/update%n",
                    rustUs
            );

            System.out.printf(
                    "Rust Native Buffer (JNI total) %.3f us/update%n",
                    javaUs
            );

            System.out.println(
                    "=============================================="
            );
        }
    }
}