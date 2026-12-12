package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.kztmc.sodiumrust.compute.ParticleBuffer;
import net.kztmc.sodiumrust.particle.RustManagedParticle;
import net.kztmc.sodiumrust.particle.RustParticleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * First in-world integration of the Rust simulation with Minecraft's standard
 * ParticleEngine. The demonstration emits a small batch in one Rust spawn call;
 * high-count rendering will use a separate batched renderer later.
 */
public final class RustParticleClientRuntime {
    private static final RustParticleManager MANAGER = new RustParticleManager();

    private static ClientLevel activeLevel;
    private static ParticleBuffer buffer;
    private static boolean demoParticleSpawned;
    private static long syncTimeNanos;
    private static long maxSyncTimeNanos;
    private static int syncSamples;

    private RustParticleClientRuntime() {
    }

    public static void initialize() {
        RustParticleProviders.register();
        ClientTickEvents.END_CLIENT_TICK.register(RustParticleClientRuntime::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> release());
    }

    private static void tick(Minecraft client) {
        if (!SodiumRustClient.isRuntimeReady()) {
            return;
        }

        ClientLevel level = client.level;
        if (level != activeLevel) {
            release();
            activeLevel = level;
            if (level == null) {
                return;
            }
            buffer = ParticleBuffer.create(new float[0], new float[0], new float[0], new float[0]);
            demoParticleSpawned = false;
            resetSyncMetrics();
            SodiumRustClient.LOGGER.info("Rust particle simulation attached to the current client world.");
        }

        if (level == null || buffer == null) {
            return;
        }

        if (!demoParticleSpawned && client.player != null) {
            spawnDemoParticle(client, client.player);
        }

        try {
            long syncStart = System.nanoTime();
            int activeCount = MANAGER.updateAndSync(buffer, 1.0f / 20.0f, 9.81f);
            recordSyncMetrics(System.nanoTime() - syncStart, activeCount);
        } catch (RuntimeException error) {
            SodiumRustClient.LOGGER.error("Rust particle simulation failed; disabling it for this world.", error);
            release();
        }
    }

    private static void spawnDemoParticle(Minecraft client, Player player) {
        final int batchSize = 10_000;

        // Spawn clearly in front of the player. Spawning at the player's
        // position puts the quads inside the player model in first-person view.
        double yaw = Math.toRadians(player.getYRot());
        float originX = (float) (player.getX() - Math.sin(yaw) * 2.0);
        float originY = (float) (player.getY() + 1.0);
        float originZ = (float) (player.getZ() + Math.cos(yaw) * 2.0);

        float[] positions = new float[batchSize * 3];
        float[] velocities = new float[batchSize * 3];
        float[] lifetimes = new float[batchSize];
        List<RustManagedParticle> particles = new ArrayList<>(batchSize);

        SimpleParticleType type = RustParticles.TYPE;
        for (int i = 0; i < batchSize; i++) {
            double angle = (Math.PI * 2.0 * i) / batchSize;
            float speed = 1.0f + (i % 4) * 0.35f;
            int offset = i * 3;

            positions[offset] = originX;
            positions[offset + 1] = originY;
            positions[offset + 2] = originZ;

            velocities[offset] = (float) Math.cos(angle) * speed;
            velocities[offset + 1] = 2.5f + (i % 5) * 0.35f;
            velocities[offset + 2] = (float) Math.sin(angle) * speed;
            lifetimes[i] = 4.0f;

            Particle created = client.particleEngine.createParticle(
                    type, originX, originY, originZ,
                    velocities[offset], velocities[offset + 1], velocities[offset + 2]
            );
            if (created instanceof RustManagedParticle particle) {
                particles.add(particle);
            } else {
                SodiumRustClient.LOGGER.warn(
                        "Minecraft failed to create Rust demonstration particle {}/{}.", i + 1, batchSize
                );
            }
        }

        if (particles.isEmpty()) {
            demoParticleSpawned = true;
            return;
        }

        // Keep the Rust batch and Java render-object arrays exactly aligned.
        if (particles.size() != batchSize) {
            float[] compactPositions = new float[particles.size() * 3];
            float[] compactVelocities = new float[particles.size() * 3];
            float[] compactLifetimes = new float[particles.size()];
            System.arraycopy(positions, 0, compactPositions, 0, compactPositions.length);
            System.arraycopy(velocities, 0, compactVelocities, 0, compactVelocities.length);
            System.arraycopy(lifetimes, 0, compactLifetimes, 0, compactLifetimes.length);
            positions = compactPositions;
            velocities = compactVelocities;
            lifetimes = compactLifetimes;
        }

        long[] ids = buffer.spawnBatchAndGetIds(positions, velocities, lifetimes);
        MANAGER.registerSpawned(ids, particles);
        for (RustManagedParticle particle : particles) {
            client.particleEngine.add(particle);
        }

        demoParticleSpawned = true;
        SodiumRustClient.LOGGER.info(
                "Spawned Rust-managed demonstration batch (count={}, firstId={}, lastId={}).",
                ids.length, ids[0], ids[ids.length - 1]
        );
    }

    /**
     * Measures the complete Rust update + JNI download + Java particle sync path.
     * Rendering is performed later by Minecraft and is intentionally not included.
     */
    private static void recordSyncMetrics(long elapsedNanos, int activeCount) {
        if (activeCount <= 0) {
            return;
        }

        syncTimeNanos += elapsedNanos;
        maxSyncTimeNanos = Math.max(maxSyncTimeNanos, elapsedNanos);
        syncSamples++;

        if (syncSamples >= 20) {
            double averageMs = syncTimeNanos / (double) syncSamples / 1_000_000.0;
            double maxMs = maxSyncTimeNanos / 1_000_000.0;
            SodiumRustClient.LOGGER.info(
                    "Rust particle sync benchmark: active={}, tracked={}, avg={} ms, max={} ms, samples={}",
                    activeCount, MANAGER.trackedParticleCount(),
                    String.format(java.util.Locale.ROOT, "%.4f", averageMs),
                    String.format(java.util.Locale.ROOT, "%.4f", maxMs),
                    syncSamples
            );
            resetSyncMetrics();
        }
    }

    private static void resetSyncMetrics() {
        syncTimeNanos = 0L;
        maxSyncTimeNanos = 0L;
        syncSamples = 0;
    }

    private static void release() {
        MANAGER.clear();
        if (buffer != null) {
            try {
                buffer.close();
            } catch (RuntimeException error) {
                SodiumRustClient.LOGGER.warn("Failed to release the Rust particle buffer.", error);
            }
            buffer = null;
        }
        activeLevel = null;
        demoParticleSpawned = false;
    }
}
