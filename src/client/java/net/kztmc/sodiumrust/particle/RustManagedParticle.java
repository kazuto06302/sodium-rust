package net.kztmc.sodiumrust.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * A renderable particle whose simulation state is owned by the Rust runtime.
 *
 * The normal ParticleEngine tick must not apply vanilla physics to this particle;
 * RustParticleManager synchronizes its state once per batch instead.
 */
public class RustManagedParticle extends SingleQuadParticle {
    private long lastSeenUpdate;

    // Sample one invocation in 256 to estimate the cost of each state-write group
    // without calling nanoTime() for every particle.
    private static int stateProfileCounter;
    private static long sampledPositionNanos;
    private static long sampledVelocityNanos;
    private static long sampledAgeNanos;
    private static long stateProfileSamples;
    public RustManagedParticle(
            ClientLevel level,
            double x,
            double y,
            double z,
            TextureAtlasSprite sprite,
            float lifetimeSeconds
    ) {
        super(level, x, y, z, 0.0, 0.0, 0.0, sprite);
        if (!Float.isFinite(lifetimeSeconds) || lifetimeSeconds <= 0.0f) {
            throw new IllegalArgumentException("Particle lifetime must be finite and positive.");
        }
        this.lifetime = Math.max(1, (int) Math.ceil(lifetimeSeconds * 20.0f));
        this.hasPhysics = false;
    }

    @Override
    public SingleQuadParticle.Layer getLayer() {
        return SingleQuadParticle.Layer.TRANSLUCENT;
    }

    /**
     * Vanilla still visits the particle for lifecycle/render bookkeeping,
     * but its movement, age and expiration are controlled by Rust.
     */
    @Override
    public void tick() {
        // Intentionally empty. RustParticleManager owns simulation updates.
    }

    final void markSeen(long updateSerial) {
        this.lastSeenUpdate = updateSerial;
    }

    final long lastSeenUpdate() {
        return lastSeenUpdate;
    }

    final void resetLastSeenUpdate() {
        this.lastSeenUpdate = 0L;
    }

    static long[] consumeStateApplyProfile() {
        long[] result = {
                sampledPositionNanos,
                sampledVelocityNanos,
                sampledAgeNanos,
                stateProfileSamples
        };
        sampledPositionNanos = 0L;
        sampledVelocityNanos = 0L;
        sampledAgeNanos = 0L;
        stateProfileSamples = 0L;
        return result;
    }

    final void applyRustState(
            double nextX, double nextY, double nextZ,
            float velocityX, float velocityY, float velocityZ,
            float ageSeconds
    ) {
        boolean profile = (++stateProfileCounter & 255) == 0;
        long stageStart = profile ? System.nanoTime() : 0L;

        // Preserve the previous position for normal Minecraft render interpolation.
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;

        // Avoid Particle.setPos(): these Rust-managed particles do not use vanilla
        // physics or collision, so updating the render position does not need a new AABB.
        this.x = nextX;
        this.y = nextY;
        this.z = nextZ;

        if (profile) {
            long now = System.nanoTime();
            sampledPositionNanos += now - stageStart;
            stageStart = now;
        }

        // Particle velocity fields use blocks per tick; Rust stores blocks per second.
        this.xd = velocityX / 20.0;
        this.yd = velocityY / 20.0;
        this.zd = velocityZ / 20.0;

        if (profile) {
            long now = System.nanoTime();
            sampledVelocityNanos += now - stageStart;
            stageStart = now;
        }

        this.age = Math.max(0, Math.min(this.lifetime - 1, (int) (ageSeconds * 20.0f)));

        if (profile) {
            sampledAgeNanos += System.nanoTime() - stageStart;
            stateProfileSamples++;
        }
    }
}
