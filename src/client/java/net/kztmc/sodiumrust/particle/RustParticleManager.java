package net.kztmc.sodiumrust.particle;

import net.kztmc.sodiumrust.compute.ParticleBuffer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maintains the Java Particle instances corresponding to stable Rust particle IDs.
 *
 * All methods are intended to be called on the Minecraft client thread. This
 * class does not insert particles into ParticleEngine yet; that is the next
 * integration step.
 */
public final class RustParticleManager {
    private final Map<Long, RustManagedParticle> particlesById = new LinkedHashMap<>();

    private long[] ids = new long[0];
    private float[] positions = new float[0];
    private float[] velocities = new float[0];
    private float[] ages = new float[0];

    /**
     * Associates the most recently spawned Rust particles with their Java render objects.
     * The supplied list must correspond to the last N particles appended to the buffer.
     */
    public void registerSpawned(ParticleBuffer buffer, List<? extends RustManagedParticle> spawned) {
        if (buffer == null || spawned == null) {
            throw new IllegalArgumentException("Buffer and spawned particles must not be null.");
        }
        if (spawned.isEmpty()) {
            return;
        }

        long[] currentIds = buffer.downloadParticleIds();
        if (spawned.size() > currentIds.length) {
            throw new IllegalArgumentException("More Java particles were supplied than exist in the Rust buffer.");
        }

        int firstNewIndex = currentIds.length - spawned.size();
        for (int i = 0; i < spawned.size(); i++) {
            long id = currentIds[firstNewIndex + i];
            RustManagedParticle particle = spawned.get(i);
            if (id <= 0L || particle == null) {
                throw new IllegalArgumentException("Particle IDs must be positive and particle instances non-null.");
            }
            if (particlesById.putIfAbsent(id, particle) != null) {
                throw new IllegalStateException("Rust particle ID is already registered: " + id);
            }
        }
    }

    /**
     * Advances the native simulation once, downloads one compacted snapshot,
     * updates registered Java particles by stable ID, and removes expired ones.
     *
     * @return number of active particles in the native buffer
     */
    public int updateAndSync(ParticleBuffer buffer, float deltaTime, float gravity) {
        if (buffer == null) {
            throw new IllegalArgumentException("Particle buffer must not be null.");
        }

        int count = buffer.update(deltaTime, gravity);
        ensureScratchCapacity(count);

        buffer.download(positions, velocities, ages);
        buffer.downloadParticleIds(ids);

        Set<Long> activeIds = new HashSet<>(Math.max(16, count * 2));
        for (int i = 0; i < count; i++) {
            long id = ids[i];
            activeIds.add(id);

            RustManagedParticle particle = particlesById.get(id);
            if (particle == null) {
                continue;
            }

            int offset = i * 3;
            particle.applyRustState(
                    positions[offset],
                    positions[offset + 1],
                    positions[offset + 2],
                    velocities[offset],
                    velocities[offset + 1],
                    velocities[offset + 2],
                    ages[i]
            );
        }

        Iterator<Map.Entry<Long, RustManagedParticle>> iterator = particlesById.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, RustManagedParticle> entry = iterator.next();
            if (!activeIds.contains(entry.getKey())) {
                entry.getValue().remove();
                iterator.remove();
            }
        }

        return count;
    }

    /** Removes all tracked Java particles and releases their ID associations. */
    public void clear() {
        for (RustManagedParticle particle : particlesById.values()) {
            particle.remove();
        }
        particlesById.clear();
    }

    public int trackedParticleCount() {
        return particlesById.size();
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
        if (ages.length < count) {
            ages = new float[count];
        }
    }
}
