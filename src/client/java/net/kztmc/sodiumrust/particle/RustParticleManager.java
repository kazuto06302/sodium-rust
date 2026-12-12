package net.kztmc.sodiumrust.particle;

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
    private long lastPositionApplyNanos;
    private long lastVelocityApplyNanos;
    private long lastAgeApplyNanos;
    private long updateSerial;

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

        // Measure each state mutation as a full pass to avoid per-particle timer overhead.
        stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            RustManagedParticle particle = particleScratch[i];
            if (particle == null) continue;
            int offset = i * 3;
            particle.applyRustPosition(
                    positions[offset], positions[offset + 1], positions[offset + 2]
            );
        }
        lastPositionApplyNanos = System.nanoTime() - stageStart;

        stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            RustManagedParticle particle = particleScratch[i];
            if (particle == null) continue;
            int offset = i * 3;
            particle.applyRustVelocity(
                    velocities[offset], velocities[offset + 1], velocities[offset + 2]
            );
        }
        lastVelocityApplyNanos = System.nanoTime() - stageStart;

        stageStart = System.nanoTime();
        for (int i = 0; i < count; i++) {
            RustManagedParticle particle = particleScratch[i];
            if (particle != null) particle.applyRustAge(ages[i]);
        }
        lastAgeApplyNanos = System.nanoTime() - stageStart;
        lastStateApplyNanos = lastPositionApplyNanos + lastVelocityApplyNanos + lastAgeApplyNanos;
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
    public long lastPositionApplyNanos() { return lastPositionApplyNanos; }
    public long lastVelocityApplyNanos() { return lastVelocityApplyNanos; }
    public long lastAgeApplyNanos() { return lastAgeApplyNanos; }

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
