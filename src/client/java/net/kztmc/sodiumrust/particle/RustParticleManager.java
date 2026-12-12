package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.compute.ParticleBuffer;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maintains Java render objects corresponding to stable Rust particle IDs.
 * All methods are intended to run on the Minecraft client thread.
 */
public final class RustParticleManager {
    private final Map<Long, RustManagedParticle> particlesById = new LinkedHashMap<>();

    private long[] ids = new long[0];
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

        // Sample one particle in every 256 entries to keep profiling overhead low.
        long sampledMapLookupNanos = 0L;
        long sampledMarkSeenNanos = 0L;
        long sampledStateApplyNanos = 0L;
        int mapSamples = 0;
        int particleSamples = 0;

        for (int i = 0; i < count; i++) {
            boolean sample = (i & 255) == 0;
            long id = ids[i];
            RustManagedParticle particle;
            if (sample) {
                long stageStart = System.nanoTime();
                particle = particlesById.get(id);
                sampledMapLookupNanos += System.nanoTime() - stageStart;
                mapSamples++;
            } else {
                particle = particlesById.get(id);
            }
            if (particle == null) continue;

            if (sample) {
                long stageStart = System.nanoTime();
                particle.markSeen(currentUpdate);
                sampledMarkSeenNanos += System.nanoTime() - stageStart;
                particleSamples++;
            } else {
                particle.markSeen(currentUpdate);
            }

            int offset = i * 3;
            if (sample) {
                long stageStart = System.nanoTime();
                particle.applyRustState(
                        positions[offset], positions[offset + 1], positions[offset + 2],
                        velocities[offset], velocities[offset + 1], velocities[offset + 2],
                        ages[i]
                );
                sampledStateApplyNanos += System.nanoTime() - stageStart;
            } else {
                particle.applyRustState(
                        positions[offset], positions[offset + 1], positions[offset + 2],
                        velocities[offset], velocities[offset + 1], velocities[offset + 2],
                        ages[i]
                );
            }
        }

        lastMapLookupNanos = estimateSampledNanos(sampledMapLookupNanos, mapSamples, count);
        lastMarkSeenNanos = estimateSampledNanos(sampledMarkSeenNanos, particleSamples, count);
        lastStateApplyNanos = estimateSampledNanos(sampledStateApplyNanos, particleSamples, count);
        lastObjectApplyNanos = System.nanoTime() - applyStart;

        long reconcileStart = System.nanoTime();
        Iterator<Map.Entry<Long, RustManagedParticle>> iterator = particlesById.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, RustManagedParticle> entry = iterator.next();
            if (entry.getValue().lastSeenUpdate() != currentUpdate) {
                entry.getValue().remove();
                iterator.remove();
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

    public void clear() {
        for (RustManagedParticle particle : particlesById.values()) particle.remove();
        particlesById.clear();
    }

    public int trackedParticleCount() { return particlesById.size(); }

    private long nextUpdateSerial() {
        if (updateSerial == Long.MAX_VALUE) {
            for (RustManagedParticle particle : particlesById.values()) {
                particle.markSeen(0L);
            }
            updateSerial = 0L;
        }
        return ++updateSerial;
    }

    private static long estimateSampledNanos(long sampledNanos, int sampleCount, int totalCount) {
        if (sampleCount == 0 || totalCount == 0) return 0L;
        return sampledNanos * totalCount / sampleCount;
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
