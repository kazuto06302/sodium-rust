package net.kztmc.sodiumrust;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.kztmc.sodiumrust.benchmark.NativeParticleBufferBenchmark;
import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import net.kztmc.sodiumrust.benchmark.ParticleBenchmark;
import net.kztmc.sodiumrust.bridge.NativeBridge;
import net.kztmc.sodiumrust.bridge.NativeLibraryLoader;
import net.kztmc.sodiumrust.compute.ParticleCompute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SodiumRustClient implements ClientModInitializer {
    public static final String MOD_ID = "sodium-rust";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final AtomicBoolean RUNTIME_READY = new AtomicBoolean(false);

    @Override
    public void onInitializeClient() {
        if (!FabricLoader.getInstance().isModLoaded("sodium")) {
            LOGGER.warn("Sodium was not found. Sodium-Rust remains disabled.");
            return;
        }

        // Block profiling is independent of the optional native Rust runtime.
        BlockRenderProfiler.initialize();

        try {
            NativeLibraryLoader.load();
            int status = NativeBridge.nativeInitialize(NativeBridge.PROTOCOL_VERSION);

            if (status != NativeBridge.STATUS_OK) {
                throw new IllegalStateException("Rust runtime initialization failed with status " + status);
            }

            RUNTIME_READY.set(true);

            float[] result = NativeBridge.nativeProbe(12.0f, 64.0f, -8.0f, 90.0f, 0.0f);
            if (result == null || result.length != 7) {
                throw new IllegalStateException("Rust probe returned an invalid result.");
            }
            LOGGER.info("Rust runtime initialized. Probe result: {}", Arrays.toString(result));

            float[] positions = {0.0f, 1.0f, 2.0f};
            float[] velocities = {1.0f, 2.0f, 3.0f};
            float[] ages = {0.0f};
            float[] lifetimes = {10.0f};
            int activeParticles = ParticleCompute.update(positions, velocities, ages, lifetimes, 0.5f, 9.81f);
            LOGGER.info(
                    "Rust particle batch test: active={}, position={}, velocity={}, age={}",
                    activeParticles, Arrays.toString(positions), Arrays.toString(velocities), Arrays.toString(ages)
            );

            // Benchmarks are intentionally opt-in; running million-particle tests on every launch
            // would stall the render thread before the game becomes usable.
            if (Boolean.getBoolean("sodiumrust.benchmark")) {
                ParticleBenchmark.run(100);
                ParticleBenchmark.run(1_000);
                ParticleBenchmark.run(4_096);
                ParticleBenchmark.run(10_000);
                ParticleBenchmark.run(100_000);
                ParticleBenchmark.run(1_000_000);
                NativeParticleBufferBenchmark.run(100);
                NativeParticleBufferBenchmark.run(1_000);
                NativeParticleBufferBenchmark.run(4_096);
                NativeParticleBufferBenchmark.run(10_000);
                NativeParticleBufferBenchmark.run(100_000);
                NativeParticleBufferBenchmark.run(1_000_000);
            }

            RustParticleClientRuntime.initialize();

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                if (RUNTIME_READY.compareAndSet(true, false)) {
                    try {
                        NativeBridge.nativeShutdown();
                    } catch (Throwable error) {
                        LOGGER.warn("Failed to shut down the Rust runtime cleanly.", error);
                    }
                }
            }, "sodium-rust-shutdown"));
        } catch (Exception | LinkageError error) {
            RUNTIME_READY.set(false);
            LOGGER.error("Sodium-Rust native runtime could not be initialized. "
                    + "Sodium itself will continue to run.", error);
        }
    }

    public static boolean isRuntimeReady() {
        return RUNTIME_READY.get();
    }
}
