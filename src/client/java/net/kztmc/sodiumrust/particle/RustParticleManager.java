package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.SodiumRustClient;
import net.kztmc.sodiumrust.compute.ParticleBuffer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Maintains Java render objects corresponding to stable Rust particle IDs.
 * All methods are intended to run on the Minecraft client thread.
 */
public final class RustParticleManager {
    private final LongParticleMap particlesById = new LongParticleMap();

    private long[] ids = new long[0];
    private float[] positions = new float[0];
    private float[] velocities = new float[0];
    private float[] ages = new float[0];
    private long lastRustComputeNanos;
    private long lastSyncNanos;
    private long lastSnapshotDownloadNanos;
    private long lastObjectApplyNanos;
    private long lastReconcileNanos;
    private long lastLookupAndApplyNanos;
    private long updateSerial;

    // Aggregate detailed stage timings over 20 client ticks to reduce noise.
    private static final int PROFILE_WINDOW_TICKS = 20;
    private int profileTicks;
    private long profileSnapshotSum, profileLookupAndApplySum;
    private long profileReconcileSum, profileSyncSum, profileObjectApplySum;
    private long profileSnapshotMax, profileLookupAndApplyMax;
    private long profileReconcileMax, profileSyncMax, profileObjectApplyMax;

    public void registerSpawned(long[] spawnedIds, List<? extends RustManagedParticle> spawned) {
        if (spawnedIds == null || spawned == null || spawnedIds.length != spawned.size()) {
            throw new IllegalArgumentException("Spawned IDs and particles must have matching lengths.");
        }
        if (spawned.isEmpty()) return;

        Set<Long> uniqueIds = new HashSet<>();
        for (int i = 0; i < spawnedIds.length; i++) {
            long id = spawnedIds[i];
            RustManagedParticle particle = spawned.get(i);
            if (id <= 0L || particle == null || !uniqueIds.add(id)) {
                throw new IllegalArgumentException("Spawned IDs must be unique and positive; particles must not be null.");
            }
            if (particlesById.containsKey(id)) {
                throw new IllegalStateException("Rust particle ID is already registered: " + id);
            }
        }
        for (int i = 0; i < spawnedIds.length; i++) {
            particlesById.put(spawnedIds[i], spawned.get(i));
        }
    }

    /**
     * Measures Rust's in-buffer update independently from JNI downloads and
     * Java-side object synchronization.
     *
     * @return number of active particles in the native buffer
     */
    public int updateAndSync(ParticleBuffer buffer, float deltaTime, float gravity) {
        if (buffer == null) throw new IllegalArgumentException("Particle buffer must not be null.");

        long[] computeResult = buffer.benchmarkUpdate(deltaTime, gravity);
        if (computeResult == null || computeResult.length < 2 || computeResult[0] < 0L || computeResult[1] < 0L) {
            throw new IllegalStateException("Rust particle compute benchmark failed.");
        }
        lastRustComputeNanos = computeResult[0];
        int count = Math.toIntExact(computeResult[1]);

        long syncStart = System.nanoTime();
        ensureScratchCapacity(count);
        long snapshotStart = System.nanoTime();
        buffer.downloadSnapshot(positions, velocities, ages, ids);
        lastSnapshotDownloadNanos = System.nanoTime() - snapshotStart;

        long applyStart = System.nanoTime();
        long currentUpdate = nextUpdateSerial();

        // Resolve each stable ID and apply its state in the same pass.
        // The state application also marks the particle as seen, eliminating
        // the temporary reference array and the separate mark-seen traversal.
        long stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            RustManagedParticle particle = particlesById.get(ids[i]);
            if (particle == null) continue;
            int offset = i * 3;
            particle.applyRustState(
                    positions[offset], positions[offset + 1], positions[offset + 2],
                    velocities[offset], velocities[offset + 1], velocities[offset + 2],
                    ages[i], currentUpdate
            );
        }
        lastLookupAndApplyNanos = System.nanoTime() - stageStart;
        lastObjectApplyNanos = System.nanoTime() - applyStart;

        long reconcileStart = System.nanoTime();
        for (int i = 0; i < particlesById.capacity(); i++) {
            if (!particlesById.isOccupied(i)) continue;
            RustManagedParticle particle = particlesById.valueAt(i);
            if (particle.lastSeenUpdate() != currentUpdate) {
                particle.remove();
                particlesById.removeAt(i);
            }
        }
        lastReconcileNanos = System.nanoTime() - reconcileStart;
        lastSyncNanos = System.nanoTime() - syncStart;
        recordDetailedProfile(count);
        return count;
    }

    public long lastRustComputeNanos() { return lastRustComputeNanos; }
    public long lastSyncNanos() { return lastSyncNanos; }
    public long lastSnapshotDownloadNanos() { return lastSnapshotDownloadNanos; }
    public long lastObjectApplyNanos() { return lastObjectApplyNanos; }
    public long lastReconcileNanos() { return lastReconcileNanos; }
    public long lastLookupAndApplyNanos() { return lastLookupAndApplyNanos; }

    private void recordDetailedProfile(int activeCount) {
        profileTicks++;
        profileSnapshotSum += lastSnapshotDownloadNanos;
        profileLookupAndApplySum += lastLookupAndApplyNanos;
        profileReconcileSum += lastReconcileNanos;
        profileSyncSum += lastSyncNanos;
        profileObjectApplySum += lastObjectApplyNanos;

        profileSnapshotMax = Math.max(profileSnapshotMax, lastSnapshotDownloadNanos);
        profileLookupAndApplyMax = Math.max(profileLookupAndApplyMax, lastLookupAndApplyNanos);
        profileReconcileMax = Math.max(profileReconcileMax, lastReconcileNanos);
        profileSyncMax = Math.max(profileSyncMax, lastSyncNanos);
        profileObjectApplyMax = Math.max(profileObjectApplyMax, lastObjectApplyNanos);

        if (profileTicks < PROFILE_WINDOW_TICKS) return;

        double divisor = profileTicks * 1_000_000.0;
        SodiumRustClient.LOGGER.info(
                "Rust particle sync profile: active={}, tracked={}, snapshotAvg={} ms, lookupAndApplyAvg={} ms, reconcileAvg={} ms, objectApplyAvg={} ms, syncAvg={} ms, snapshotMax={} ms, lookupAndApplyMax={} ms, reconcileMax={} ms, objectApplyMax={} ms, syncMax={} ms, samples={} ticks",
                activeCount, particlesById.size(),
                formatMs(profileSnapshotSum / divisor),
                formatMs(profileLookupAndApplySum / divisor),
                formatMs(profileReconcileSum / divisor),
                formatMs(profileObjectApplySum / divisor),
                formatMs(profileSyncSum / divisor),
                formatMs(profileSnapshotMax / 1_000_000.0),
                formatMs(profileLookupAndApplyMax / 1_000_000.0),
                formatMs(profileReconcileMax / 1_000_000.0),
                formatMs(profileObjectApplyMax / 1_000_000.0),
                formatMs(profileSyncMax / 1_000_000.0),
                profileTicks
        );
        resetDetailedProfile();
    }

    private void resetDetailedProfile() {
        profileTicks = 0;
        profileSnapshotSum = profileLookupAndApplySum = 0L;
        profileReconcileSum = profileSyncSum = profileObjectApplySum = 0L;
        profileSnapshotMax = profileLookupAndApplyMax = 0L;
        profileReconcileMax = profileSyncMax = profileObjectApplyMax = 0L;
    }

    private static String formatMs(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }

    public void clear() {
        for (int i = 0; i < particlesById.capacity(); i++) {
            if (particlesById.isOccupied(i)) particlesById.valueAt(i).remove();
        }
        particlesById.clear();
    }

    public int trackedParticleCount() { return particlesById.size(); }

    private long nextUpdateSerial() {
        if (updateSerial == Long.MAX_VALUE) {
            for (int i = 0; i < particlesById.capacity(); i++) {
                if (particlesById.isOccupied(i)) particlesById.valueAt(i).resetLastSeenUpdate();
            }
            updateSerial = 0L;
        }
        return ++updateSerial;
    }

    private void ensureScratchCapacity(int count) {
        if (ids.length < count) {
            ids = new long[count];
            ages = new float[count];
            positions = new float[Math.multiplyExact(count, 3)];
            velocities = new float[Math.multiplyExact(count, 3)];
            return;
        }
        int vectorLength = Math.multiplyExact(count, 3);
        if (positions.length < vectorLength) {
            positions = new float[vectorLength];
            velocities = new float[vectorLength];
        }
        if (ages.length < count) ages = new float[count];
    }
}
