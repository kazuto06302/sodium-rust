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
    private RustManagedParticle[] particleScratch = new RustManagedParticle[0];
    private float[] positions = new float[0];
    private float[] velocities = new float[0];
    private float[] ages = new float[0];
    private long lastRustComputeNanos;
    private long lastSyncNanos;
    private long lastSnapshotDownloadNanos;
    private long lastObjectApplyNanos;
    private long lastReconcileNanos;
    private long lastMapLookupNanos;
    private long lastMarkSeenNanos;
    private long lastStateApplyNanos;
    private long updateSerial;

    // Aggregate detailed stage timings over 20 client ticks to reduce noise.
    private static final int PROFILE_WINDOW_TICKS = 20;
    private int profileTicks;
    private long profileSnapshotSum, profileMapLookupSum, profileMarkSeenSum;
    private long profileStateApplySum, profileReconcileSum, profileSyncSum, profileObjectApplySum;
    private long profileSnapshotMax, profileMapLookupMax, profileMarkSeenMax;
    private long profileStateApplyMax, profileReconcileMax, profileSyncMax, profileObjectApplyMax;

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

        // Resolve IDs in one complete pass so lookup timing is measured without
        // multiplying a small, noisy sample by the total particle count.
        long stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            particleScratch[i] = particlesById.get(ids[i]);
        }
        lastMapLookupNanos = System.nanoTime() - stageStart;

        stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            RustManagedParticle particle = particleScratch[i];
            if (particle != null) particle.markSeen(currentUpdate);
        }
        lastMarkSeenNanos = System.nanoTime() - stageStart;

        // Apply position, velocity, and age together in one pass over the particle array.
        // This reduces repeated array traversal and particle-reference loads.
        stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            RustManagedParticle particle = particleScratch[i];
            if (particle == null) continue;
            int offset = i * 3;
            particle.applyRustState(
                    positions[offset], positions[offset + 1], positions[offset + 2],
                    velocities[offset], velocities[offset + 1], velocities[offset + 2],
                    ages[i]
            );
        }
        lastStateApplyNanos = System.nanoTime() - stageStart;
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
    public long lastMapLookupNanos() { return lastMapLookupNanos; }
    public long lastMarkSeenNanos() { return lastMarkSeenNanos; }
    public long lastStateApplyNanos() { return lastStateApplyNanos; }

    private void recordDetailedProfile(int activeCount) {
        profileTicks++;
        profileSnapshotSum += lastSnapshotDownloadNanos;
        profileMapLookupSum += lastMapLookupNanos;
        profileMarkSeenSum += lastMarkSeenNanos;
        profileStateApplySum += lastStateApplyNanos;
        profileReconcileSum += lastReconcileNanos;
        profileSyncSum += lastSyncNanos;
        profileObjectApplySum += lastObjectApplyNanos;

        profileSnapshotMax = Math.max(profileSnapshotMax, lastSnapshotDownloadNanos);
        profileMapLookupMax = Math.max(profileMapLookupMax, lastMapLookupNanos);
        profileMarkSeenMax = Math.max(profileMarkSeenMax, lastMarkSeenNanos);
        profileStateApplyMax = Math.max(profileStateApplyMax, lastStateApplyNanos);
        profileReconcileMax = Math.max(profileReconcileMax, lastReconcileNanos);
        profileSyncMax = Math.max(profileSyncMax, lastSyncNanos);
        profileObjectApplyMax = Math.max(profileObjectApplyMax, lastObjectApplyNanos);

        if (profileTicks < PROFILE_WINDOW_TICKS) return;

        double divisor = profileTicks * 1_000_000.0;
        SodiumRustClient.LOGGER.info(
                "Rust particle sync profile: active={}, tracked={}, snapshotAvg={} ms, mapLookupAvg={} ms, markSeenAvg={} ms, stateApplyAvg={} ms, reconcileAvg={} ms, objectApplyAvg={} ms, syncAvg={} ms, snapshotMax={} ms, mapLookupMax={} ms, markSeenMax={} ms, stateApplyMax={} ms, reconcileMax={} ms, objectApplyMax={} ms, syncMax={} ms, samples={} ticks",
                activeCount, particlesById.size(),
                formatMs(profileSnapshotSum / divisor),
                formatMs(profileMapLookupSum / divisor),
                formatMs(profileMarkSeenSum / divisor),
                formatMs(profileStateApplySum / divisor),
                formatMs(profileReconcileSum / divisor),
                formatMs(profileObjectApplySum / divisor),
                formatMs(profileSyncSum / divisor),
                formatMs(profileSnapshotMax / 1_000_000.0),
                formatMs(profileMapLookupMax / 1_000_000.0),
                formatMs(profileMarkSeenMax / 1_000_000.0),
                formatMs(profileStateApplyMax / 1_000_000.0),
                formatMs(profileReconcileMax / 1_000_000.0),
                formatMs(profileObjectApplyMax / 1_000_000.0),
                formatMs(profileSyncMax / 1_000_000.0),
                profileTicks
        );
        resetDetailedProfile();
    }

    private void resetDetailedProfile() {
        profileTicks = 0;
        profileSnapshotSum = profileMapLookupSum = profileMarkSeenSum = 0L;
        profileStateApplySum = profileReconcileSum = profileSyncSum = profileObjectApplySum = 0L;
        profileSnapshotMax = profileMapLookupMax = profileMarkSeenMax = 0L;
        profileStateApplyMax = profileReconcileMax = profileSyncMax = profileObjectApplyMax = 0L;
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
                if (particlesById.isOccupied(i)) particlesById.valueAt(i).markSeen(0L);
            }
            updateSerial = 0L;
        }
        return ++updateSerial;
    }

    private void ensureScratchCapacity(int count) {
        if (ids.length < count) {
            ids = new long[count];
            particleScratch = new RustManagedParticle[count];
            ages = new float[count];
            positions = new float[Math.multiplyExact(count, 3)];
            velocities = new float[Math.multiplyExact(count, 3)];
            return;
        }
        if (particleScratch.length < count) particleScratch = new RustManagedParticle[count];
        int vectorLength = Math.multiplyExact(count, 3);
        if (positions.length < vectorLength) {
            positions = new float[vectorLength];
            velocities = new float[vectorLength];
        }
        if (ages.length < count) ages = new float[count];
    }
}
