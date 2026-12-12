package net.kztmc.sodiumrust.particle;

/**
 * Small primitive-long to particle hash table.
 *
 * Uses open addressing to avoid boxing stable particle IDs into Long objects.
 * All operations are intended to run on the Minecraft client thread.
 */
final class LongParticleMap {
    private static final byte EMPTY = 0;
    private static final byte OCCUPIED = 1;
    private static final byte DELETED = 2;
    private static final int MIN_CAPACITY = 16;
    private static final float LOAD_FACTOR = 0.65f;

    private long[] keys = new long[MIN_CAPACITY];
    private RustManagedParticle[] values = new RustManagedParticle[MIN_CAPACITY];
    private byte[] states = new byte[MIN_CAPACITY];
    private int size;
    private int deleted;
    private int threshold = (int) (MIN_CAPACITY * LOAD_FACTOR);

    int size() {
        return size;
    }

    int capacity() {
        return states.length;
    }

    boolean containsKey(long key) {
        return findIndex(key) >= 0;
    }

    RustManagedParticle get(long key) {
        int index = findIndex(key);
        return index < 0 ? null : values[index];
    }

    void put(long key, RustManagedParticle value) {
        if (key <= 0L) {
            throw new IllegalArgumentException("Particle IDs must be positive.");
        }
        if (value == null) {
            throw new IllegalArgumentException("Particle value must not be null.");
        }

        int existing = findIndex(key);
        if (existing >= 0) {
            values[existing] = value;
            return;
        }

        if (size + deleted + 1 > threshold) {
            rehash(keys.length << 1);
        }

        int mask = keys.length - 1;
        int index = hash(key) & mask;
        int firstDeleted = -1;
        while (states[index] != EMPTY) {
            if (states[index] == DELETED && firstDeleted < 0) {
                firstDeleted = index;
            }
            index = (index + 1) & mask;
        }
        if (firstDeleted >= 0) {
            index = firstDeleted;
            deleted--;
        }

        keys[index] = key;
        values[index] = value;
        states[index] = OCCUPIED;
        size++;
    }

    boolean isOccupied(int index) {
        return states[index] == OCCUPIED;
    }

    RustManagedParticle valueAt(int index) {
        return values[index];
    }

    void removeAt(int index) {
        if (states[index] != OCCUPIED) {
            return;
        }
        values[index] = null;
        states[index] = DELETED;
        size--;
        deleted++;
    }

    void clear() {
        java.util.Arrays.fill(values, null);
        java.util.Arrays.fill(states, EMPTY);
        size = 0;
        deleted = 0;
    }

    private int findIndex(long key) {
        int mask = keys.length - 1;
        int index = hash(key) & mask;
        while (states[index] != EMPTY) {
            if (states[index] == OCCUPIED && keys[index] == key) {
                return index;
            }
            index = (index + 1) & mask;
        }
        return -1;
    }

    private void rehash(int requestedCapacity) {
        if (requestedCapacity <= 0) {
            throw new IllegalStateException("Particle map capacity limit reached.");
        }
        int capacity = MIN_CAPACITY;
        while (capacity < requestedCapacity) {
            if (capacity > (1 << 29)) {
                throw new IllegalStateException("Particle map capacity limit reached.");
            }
            capacity <<= 1;
        }

        long[] oldKeys = keys;
        RustManagedParticle[] oldValues = values;
        byte[] oldStates = states;

        keys = new long[capacity];
        values = new RustManagedParticle[capacity];
        states = new byte[capacity];
        size = 0;
        deleted = 0;
        threshold = (int) (capacity * LOAD_FACTOR);

        for (int i = 0; i < oldStates.length; i++) {
            if (oldStates[i] == OCCUPIED) {
                insertRehashed(oldKeys[i], oldValues[i]);
            }
        }
    }

    private void insertRehashed(long key, RustManagedParticle value) {
        int mask = keys.length - 1;
        int index = hash(key) & mask;
        while (states[index] == OCCUPIED) {
            index = (index + 1) & mask;
        }
        keys[index] = key;
        values[index] = value;
        states[index] = OCCUPIED;
        size++;
    }

    private static int hash(long key) {
        // Native particle IDs are positive and monotonically allocated. An odd
        // multiplicative hash permutes the low bits, which are used by the
        // power-of-two table, without the cost of a full 64-bit avalanche mix.
        // Linear probing still handles gaps and collisions; IDs are never
        // assumed to be contiguous or reused.
        return (int) (key * 0x9E3779B97F4A7C15L);
    }
}
