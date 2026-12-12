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
import java.util.Locale;

public final class RustParticleClientRuntime {
    private static final RustParticleManager MANAGER = new RustParticleManager();
    private static ClientLevel activeLevel;
    private static ParticleBuffer buffer;
    private static boolean demoParticleSpawned;
    private static long rustComputeNanos;
    private static long maxRustComputeNanos;
    private static long javaSyncNanos;
    private static long maxJavaSyncNanos;
    private static long snapshotDownloadNanos;
    private static long maxSnapshotDownloadNanos;
    private static long objectApplyNanos;
    private static long maxObjectApplyNanos;
    private static long reconcileNanos;
    private static long maxReconcileNanos;
    private static long mapLookupNanos;
    private static long markSeenNanos;
    private static long stateApplyNanos;
    private static long positionApplyNanos;
    private static long velocityApplyNanos;
    private static long ageApplyNanos;
    private static int syncSamples;

    private RustParticleClientRuntime() {}

    public static void initialize() {
        RustParticleProviders.register();
        ClientTickEvents.END_CLIENT_TICK.register(RustParticleClientRuntime::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> release());
    }

    private static void tick(Minecraft client) {
        if (!SodiumRustClient.isRuntimeReady()) return;

        ClientLevel level = client.level;
        if (level != activeLevel) {
            release();
            activeLevel = level;
            if (level == null) return;
            buffer = ParticleBuffer.create(new float[0], new float[0], new float[0], new float[0]);
            demoParticleSpawned = false;
            resetMetrics();
            SodiumRustClient.LOGGER.info("Rust particle simulation attached to the current client world.");
        }
        if (level == null || buffer == null) return;

        if (!demoParticleSpawned && client.player != null) spawnDemoParticle(client, client.player);

        try {
            int activeCount = MANAGER.updateAndSync(buffer, 1.0f / 20.0f, 9.81f);
            recordMetrics(activeCount);
        } catch (RuntimeException error) {
            SodiumRustClient.LOGGER.error("Rust particle simulation failed; disabling it for this world.", error);
            release();
        }
    }

    private static void spawnDemoParticle(Minecraft client, Player player) {
        final int batchSize = 10_000;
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

            Particle created = client.particleEngine.createParticle(type, originX, originY, originZ,
                    velocities[offset], velocities[offset + 1], velocities[offset + 2]);
            if (created instanceof RustManagedParticle particle) particles.add(particle);
            else SodiumRustClient.LOGGER.warn("Minecraft failed to create Rust demonstration particle {}/{}.", i + 1, batchSize);
        }

        if (particles.isEmpty()) {
            demoParticleSpawned = true;
            return;
        }
        if (particles.size() != batchSize) {
            positions = java.util.Arrays.copyOf(positions, particles.size() * 3);
            velocities = java.util.Arrays.copyOf(velocities, particles.size() * 3);
            lifetimes = java.util.Arrays.copyOf(lifetimes, particles.size());
        }

        long[] ids = buffer.spawnBatchAndGetIds(positions, velocities, lifetimes);
        MANAGER.registerSpawned(ids, particles);
        for (RustManagedParticle particle : particles) client.particleEngine.add(particle);
        demoParticleSpawned = true;
        SodiumRustClient.LOGGER.info("Spawned Rust-managed demonstration batch (count={}, firstId={}, lastId={}).",
                ids.length, ids[0], ids[ids.length - 1]);
    }

    private static void recordMetrics(int activeCount) {
        if (activeCount <= 0) return;
        long compute = MANAGER.lastRustComputeNanos();
        long sync = MANAGER.lastSyncNanos();
        rustComputeNanos += compute;
        maxRustComputeNanos = Math.max(maxRustComputeNanos, compute);
        javaSyncNanos += sync;
        maxJavaSyncNanos = Math.max(maxJavaSyncNanos, sync);
        long snapshot = MANAGER.lastSnapshotDownloadNanos();
        long apply = MANAGER.lastObjectApplyNanos();
        long reconcile = MANAGER.lastReconcileNanos();
        snapshotDownloadNanos += snapshot;
        maxSnapshotDownloadNanos = Math.max(maxSnapshotDownloadNanos, snapshot);
        objectApplyNanos += apply;
        maxObjectApplyNanos = Math.max(maxObjectApplyNanos, apply);
        reconcileNanos += reconcile;
        maxReconcileNanos = Math.max(maxReconcileNanos, reconcile);
        mapLookupNanos += MANAGER.lastMapLookupNanos();
        markSeenNanos += MANAGER.lastMarkSeenNanos();
        stateApplyNanos += MANAGER.lastStateApplyNanos();
        positionApplyNanos += MANAGER.lastPositionApplyNanos();
        velocityApplyNanos += MANAGER.lastVelocityApplyNanos();
        ageApplyNanos += MANAGER.lastAgeApplyNanos();
        syncSamples++;

        if (syncSamples >= 20) {
            double avgComputeMs = rustComputeNanos / (double) syncSamples / 1_000_000.0;
            double avgSyncMs = javaSyncNanos / (double) syncSamples / 1_000_000.0;
            SodiumRustClient.LOGGER.info(
                    "Rust particle benchmark: active={}, tracked={}, rustComputeAvg={} ms, rustComputeMax={} ms, javaSyncAvg={} ms, javaSyncMax={} ms, snapshotAvg={} ms, snapshotMax={} ms, objectApplyAvg={} ms, objectApplyMax={} ms, mapLookupAvg={} ms, markSeenAvg={} ms, stateApplyAvg={} ms, positionApplyAvg={} ms, velocityApplyAvg={} ms, ageApplyAvg={} ms, reconcileAvg={} ms, reconcileMax={} ms, samples={}",
                    activeCount, MANAGER.trackedParticleCount(),
                    formatMs(avgComputeMs), formatMs(maxRustComputeNanos / 1_000_000.0),
                    formatMs(avgSyncMs), formatMs(maxJavaSyncNanos / 1_000_000.0),
                    formatMs(snapshotDownloadNanos / (double) syncSamples / 1_000_000.0), formatMs(maxSnapshotDownloadNanos / 1_000_000.0),
                    formatMs(objectApplyNanos / (double) syncSamples / 1_000_000.0), formatMs(maxObjectApplyNanos / 1_000_000.0),
                    formatMs(mapLookupNanos / (double) syncSamples / 1_000_000.0),
                    formatMs(markSeenNanos / (double) syncSamples / 1_000_000.0),
                    formatMs(stateApplyNanos / (double) syncSamples / 1_000_000.0),
                    formatMs(positionApplyNanos / (double) syncSamples / 1_000_000.0),
                    formatMs(velocityApplyNanos / (double) syncSamples / 1_000_000.0),
                    formatMs(ageApplyNanos / (double) syncSamples / 1_000_000.0),
                    formatMs(reconcileNanos / (double) syncSamples / 1_000_000.0), formatMs(maxReconcileNanos / 1_000_000.0), syncSamples
            );
            resetMetrics();
        }
    }

    private static String formatMs(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private static void resetMetrics() {
        rustComputeNanos = 0L;
        maxRustComputeNanos = 0L;
        javaSyncNanos = 0L;
        maxJavaSyncNanos = 0L;
        snapshotDownloadNanos = 0L;
        maxSnapshotDownloadNanos = 0L;
        objectApplyNanos = 0L;
        maxObjectApplyNanos = 0L;
        reconcileNanos = 0L;
        maxReconcileNanos = 0L;
        mapLookupNanos = 0L;
        markSeenNanos = 0L;
        stateApplyNanos = 0L;
        positionApplyNanos = 0L;
        velocityApplyNanos = 0L;
        ageApplyNanos = 0L;
        syncSamples = 0;
    }

    private static void release() {
        MANAGER.clear();
        if (buffer != null) {
            try { buffer.close(); }
            catch (RuntimeException error) { SodiumRustClient.LOGGER.warn("Failed to release the Rust particle buffer.", error); }
            buffer = null;
        }
        activeLevel = null;
        demoParticleSpawned = false;
    }
}
