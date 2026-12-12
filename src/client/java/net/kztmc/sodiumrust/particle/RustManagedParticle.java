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

    final void applyRustPosition(double nextX, double nextY, double nextZ) {
        // Preserve the previous position for normal Minecraft render interpolation.
        this.xo = this.x;
        this.yo = this.y;
        this.zo = this.z;

        // This particle is Rust-simulated, hasPhysics=false, and has an empty tick().
        // Minecraft 26.3's quad renderer and frustum test read x/y/z directly.
        // Avoid Particle.setPos(), which allocates a new AABB every update.
        this.x = nextX;
        this.y = nextY;
        this.z = nextZ;
    }

    final void applyRustVelocity(float velocityX, float velocityY, float velocityZ) {
        // Particle velocity fields use blocks per tick; Rust stores blocks per second.
        this.xd = velocityX / 20.0;
        this.yd = velocityY / 20.0;
        this.zd = velocityZ / 20.0;
    }

    final void applyRustAge(float ageSeconds) {
        this.age = Math.max(0, Math.min(this.lifetime - 1, (int) (ageSeconds * 20.0f)));
    }
}
