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
    private long[] orderedIds = new long[0];
    private RustManagedParticle[] orderedParticles = new RustManagedParticle[0];
    private int[] nativeIndexScratch = new int[0];
    private int orderedCount;
    private boolean orderedIndexValid = true;

    private float[] positions = new float[0];
    private float[] velocities = new float[0];
    private float[] ages = new float[0];
    private long lastRustComputeNanos;
    private long lastSyncNanos;
    private long lastSnapshotDownloadNanos;
    private long lastObjectApplyNanos;
    private long lastReconcileNanos;
    private long lastMapLookupNanos;
    private long lastStateApplyNanos;
    private long updateSerial;

    // Aggregate detailed stage timings over 20 client ticks to reduce noise.
    private static final int PROFILE_WINDOW_TICKS = 20;
    private int profileTicks;
    private long profileSnapshotSum, profileMapLookupAndMarkSeenSum;
    private long profileStateApplySum, profileReconcileSum, profileSyncSum, profileObjectApplySum;
    private long profileSnapshotMax, profileMapLookupAndMarkSeenMax;
    private long profileStateApplyMax, profileReconcileMax, profileSyncMax, profileObjectApplyMax;
    private long profileSampledPositionNanos, profileSampledVelocityNanos, profileSampledAgeNanos;
    private long profileStateApplySamples;

    public void registerSpawned(long[] spawnedIds, List<? extends RustManagedParticle> spawned) {
        if (spawnedIds == null || spawned == null || spawnedIds.length != spawned.size()) {
            throw new IllegalArgumentException("Spawned IDs and particles must have matching lengths.");
        }
        if (spawned.isEmpty()) return;

        Set<Long> uniqueIds = new HashSet<>();
        boolean canAppendToOrderedIndex = orderedIndexValid;
        long previousId = orderedCount == 0 ? 0L : orderedIds[orderedCount - 1];

        for (int i = 0; i < spawnedIds.length; i++) {
            long id = spawnedIds[i];
            RustManagedParticle particle = spawned.get(i);
            if (id <= 0L || particle == null || !uniqueIds.add(id)) {
                throw new IllegalArgumentException("Spawned IDs must be unique and positive; particles must not be null.");
            }
            if (particlesById.containsKey(id)) {
                throw new IllegalStateException("Rust particle ID is already registered: " + id);
            }
            if (id <= previousId) canAppendToOrderedIndex = false;
            previousId = id;
        }

        if (canAppendToOrderedIndex) {
            ensureOrderedCapacity(orderedCount + spawnedIds.length);
        } else {
            orderedIndexValid = false;
        }

        for (int i = 0; i < spawnedIds.length; i++) {
            long id = spawnedIds[i];
            RustManagedParticle particle = spawned.get(i);
            particlesById.put(id, particle);
            if (canAppendToOrderedIndex) {
                orderedIds[orderedCount] = id;
                orderedParticles[orderedCount] = particle;
                orderedCount++;
            }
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
        ensureOrderedCapacity(orderedCount);
        long snapshotStart = System.nanoTime();
        buffer.downloadSnapshot(positions, velocities, ages, ids);
        lastSnapshotDownloadNanos = System.nanoTime() - snapshotStart;

        long applyStart = System.nanoTime();
        long currentUpdate = nextUpdateSerial();

        if (orderedIndexValid) {
            // Both sequences are ascending: Rust appends monotonically allocated IDs
            // and compaction preserves survivor order. Merge them linearly instead of
            // performing one segmented-map lookup for every particle.
            long stageStart = System.nanoTime();
            int nativeIndex = 0;
            for (int trackedIndex = 0; trackedIndex < orderedCount; trackedIndex++) {
                long trackedId = orderedIds[trackedIndex];
                while (nativeIndex < count && ids[nativeIndex] < trackedId) {
                    nativeIndex++;
                }

                if (nativeIndex < count && ids[nativeIndex] == trackedId) {
                    // Ordered reconciliation uses nativeIndexScratch directly, so
                    // the fallback path's last-seen serial is unnecessary here.
                    nativeIndexScratch[trackedIndex] = nativeIndex;
                    nativeIndex++;
                } else {
                    nativeIndexScratch[trackedIndex] = -1;
                }
            }
            lastMapLookupNanos = System.nanoTime() - stageStart;

            stageStart = System.nanoTime();
            for (int trackedIndex = 0; trackedIndex < orderedCount; trackedIndex++) {
                int snapshotIndex = nativeIndexScratch[trackedIndex];
                if (snapshotIndex < 0) continue;

                RustManagedParticle particle = orderedParticles[trackedIndex];
                int offset = snapshotIndex * 3;
                particle.applyRustState(
                        positions[offset], positions[offset + 1], positions[offset + 2],
                        velocities[offset], velocities[offset + 1], velocities[offset + 2],
                        ages[snapshotIndex]
                );
            }
            lastStateApplyNanos = System.nanoTime() - stageStart;
            lastObjectApplyNanos = System.nanoTime() - applyStart;

            long reconcileStart = System.nanoTime();
            int writeIndex = 0;
            for (int trackedIndex = 0; trackedIndex < orderedCount; trackedIndex++) {
                RustManagedParticle particle = orderedParticles[trackedIndex];
                if (nativeIndexScratch[trackedIndex] < 0) {
                    particle.remove();
                    particlesById.remove(orderedIds[trackedIndex]);
                    continue;
                }

                if (writeIndex != trackedIndex) {
                    orderedIds[writeIndex] = orderedIds[trackedIndex];
                    orderedParticles[writeIndex] = particle;
                }
                writeIndex++;
            }
            for (int i = writeIndex; i < orderedCount; i++) {
                orderedIds[i] = 0L;
                orderedParticles[i] = null;
            }
            orderedCount = writeIndex;
            lastReconcileNanos = System.nanoTime() - reconcileStart;
        } else {
            // Compatibility fallback for a non-monotonic registration sequence.
            long stageStart = System.nanoTime();
            for (int i = 0; i < count; i++) {
                RustManagedParticle particle = particlesById.get(ids[i]);
                particleScratch[i] = particle;
                if (particle != null) particle.markSeen(currentUpdate);
            }
            lastMapLookupNanos = System.nanoTime() - stageStart;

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
            for (int pageIndex = particlesById.activePageCount() - 1; pageIndex >= 0; pageIndex--) {
                LongParticleMap.Page page = particlesById.activePageAt(pageIndex);
                for (int particleIndex = 0; particleIndex < LongParticleMap.PAGE_SIZE; particleIndex++) {
                    RustManagedParticle particle = particlesById.valueAt(page, particleIndex);
                    if (particle != null && particle.lastSeenUpdate() != currentUpdate) {
                        particle.remove();
                        particlesById.removeAt(page, particleIndex);
                    }
                }
            }
            lastReconcileNanos = System.nanoTime() - reconcileStart;
        }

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
    public long lastStateApplyNanos() { return lastStateApplyNanos; }

    private void recordDetailedProfile(int activeCount) {
        profileTicks++;
        profileSnapshotSum += lastSnapshotDownloadNanos;
        profileMapLookupAndMarkSeenSum += lastMapLookupNanos;
        profileStateApplySum += lastStateApplyNanos;
        profileReconcileSum += lastReconcileNanos;
        profileSyncSum += lastSyncNanos;
        profileObjectApplySum += lastObjectApplyNanos;

        profileSnapshotMax = Math.max(profileSnapshotMax, lastSnapshotDownloadNanos);
        profileMapLookupAndMarkSeenMax = Math.max(profileMapLookupAndMarkSeenMax, lastMapLookupNanos);
        profileStateApplyMax = Math.max(profileStateApplyMax, lastStateApplyNanos);
        profileReconcileMax = Math.max(profileReconcileMax, lastReconcileNanos);
        profileSyncMax = Math.max(profileSyncMax, lastSyncNanos);
        profileObjectApplyMax = Math.max(profileObjectApplyMax, lastObjectApplyNanos);

        if (profileTicks < PROFILE_WINDOW_TICKS) return;

        long[] stateProfile = RustManagedParticle.consumeStateApplyProfile();
        profileSampledPositionNanos = stateProfile[0];
        profileSampledVelocityNanos = stateProfile[1];
        profileSampledAgeNanos = stateProfile[2];
        profileStateApplySamples = stateProfile[3];
        double sampledDivisor = Math.max(1L, profileStateApplySamples) * 1_000.0;
        double divisor = profileTicks * 1_000_000.0;
        SodiumRustClient.LOGGER.info(
                "Rust particle sync profile: active={}, tracked={}, snapshotAvg={} ms, mapLookupAndMarkSeenAvg={} ms, stateApplyAvg={} ms, statePositionAvg={} us, stateVelocityAvg={} us, stateAgeAvg={} us, reconcileAvg={} ms, objectApplyAvg={} ms, syncAvg={} ms, snapshotMax={} ms, mapLookupAndMarkSeenMax={} ms, stateApplyMax={} ms, reconcileMax={} ms, objectApplyMax={} ms, syncMax={} ms, stateProfileSamples={}, samples={} ticks",
                activeCount, particlesById.size(),
                formatMs(profileSnapshotSum / divisor),
                formatMs(profileMapLookupAndMarkSeenSum / divisor),
                formatMs(profileStateApplySum / divisor),
                formatUs(profileSampledPositionNanos / sampledDivisor),
                formatUs(profileSampledVelocityNanos / sampledDivisor),
                formatUs(profileSampledAgeNanos / sampledDivisor),
                formatMs(profileReconcileSum / divisor),
                formatMs(profileObjectApplySum / divisor),
                formatMs(profileSyncSum / divisor),
                formatMs(profileSnapshotMax / 1_000_000.0),
                formatMs(profileMapLookupAndMarkSeenMax / 1_000_000.0),
                formatMs(profileStateApplyMax / 1_000_000.0),
                formatMs(profileReconcileMax / 1_000_000.0),
                formatMs(profileObjectApplyMax / 1_000_000.0),
                formatMs(profileSyncMax / 1_000_000.0),
                profileStateApplySamples,
                profileTicks
        );
        resetDetailedProfile();
    }

    private void resetDetailedProfile() {
        profileTicks = 0;
        profileSnapshotSum = profileMapLookupAndMarkSeenSum = 0L;
        profileStateApplySum = profileReconcileSum = profileSyncSum = profileObjectApplySum = 0L;
        profileSnapshotMax = profileMapLookupAndMarkSeenMax = 0L;
        profileStateApplyMax = profileReconcileMax = profileSyncMax = profileObjectApplyMax = 0L;
        profileSampledPositionNanos = profileSampledVelocityNanos = profileSampledAgeNanos = 0L;
        profileStateApplySamples = 0L;
    }

    private static String formatMs(double value) {
        return String.format(java.util.Locale.ROOT, "%.4f", value);
    }

    private static String formatUs(double value) {
        return String.format(java.util.Locale.ROOT, "%.3f", value);
    }

    public void clear() {
        for (int pageIndex = particlesById.activePageCount() - 1; pageIndex >= 0; pageIndex--) {
            LongParticleMap.Page page = particlesById.activePageAt(pageIndex);
            for (int particleIndex = 0; particleIndex < LongParticleMap.PAGE_SIZE; particleIndex++) {
                RustManagedParticle particle = particlesById.valueAt(page, particleIndex);
                if (particle != null) particle.remove();
            }
        }
        particlesById.clear();
        for (int i = 0; i < orderedCount; i++) {
            orderedIds[i] = 0L;
            orderedParticles[i] = null;
        }
        orderedCount = 0;
        orderedIndexValid = true;
    }

    public int trackedParticleCount() { return particlesById.size(); }

    private long nextUpdateSerial() {
        if (updateSerial == Long.MAX_VALUE) {
            for (int pageIndex = particlesById.activePageCount() - 1; pageIndex >= 0; pageIndex--) {
                LongParticleMap.Page page = particlesById.activePageAt(pageIndex);
                for (int particleIndex = 0; particleIndex < LongParticleMap.PAGE_SIZE; particleIndex++) {
                    RustManagedParticle particle = particlesById.valueAt(page, particleIndex);
                    if (particle != null) particle.resetLastSeenUpdate();
                }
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

    private void ensureOrderedCapacity(int required) {
        if (orderedIds.length >= required) return;
        int capacity = Math.max(required, Math.max(16, orderedIds.length + (orderedIds.length >> 1)));
        orderedIds = java.util.Arrays.copyOf(orderedIds, capacity);
        orderedParticles = java.util.Arrays.copyOf(orderedParticles, capacity);
        nativeIndexScratch = java.util.Arrays.copyOf(nativeIndexScratch, capacity);
    }
}
