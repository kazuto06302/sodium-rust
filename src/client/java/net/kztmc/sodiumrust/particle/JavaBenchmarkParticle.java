package net.kztmc.sodiumrust.particle;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * Java-side Euler simulation baseline. It deliberately uses the same
 * SingleQuadParticle rendering path and texture atlas as RustManagedParticle.
 */
public final class JavaBenchmarkParticle extends SingleQuadParticle {
    private static final double DELTA_TIME = 1.0 / 20.0;
    private static final double GRAVITY = 9.81;
    private static long accumulatedTickNanos;

    private double velocityX;
    private double velocityY;
    private double velocityZ;

    public JavaBenchmarkParticle(
            ClientLevel level,
            double x, double y, double z,
            double velocityX, double velocityY, double velocityZ,
            TextureAtlasSprite sprite,
            int lifetimeTicks
    ) {
        super(level, x, y, z, 0.0, 0.0, 0.0, sprite);
        this.velocityX = velocityX;
        this.velocityY = velocityY;
        this.velocityZ = velocityZ;
        this.lifetime = Math.max(1, lifetimeTicks);
        this.hasPhysics = false;
    }

    @Override
    public SingleQuadParticle.Layer getLayer() {
        return SingleQuadParticle.Layer.TRANSLUCENT;
    }

    @Override
    public void tick() {
        long start = System.nanoTime();
        try {
            if (++this.age >= this.lifetime) {
                this.remove();
                return;
            }

            this.xo = this.x;
            this.yo = this.y;
            this.zo = this.z;

            this.velocityY -= GRAVITY * DELTA_TIME;
            this.x += this.velocityX * DELTA_TIME;
            this.y += this.velocityY * DELTA_TIME;
            this.z += this.velocityZ * DELTA_TIME;

            // Keep the public Particle velocity fields in blocks per tick, matching
            // the conversion used by RustManagedParticle for the same blocks/sec data.
            this.xd = this.velocityX / 20.0;
            this.yd = this.velocityY / 20.0;
            this.zd = this.velocityZ / 20.0;
        } finally {
            accumulatedTickNanos += System.nanoTime() - start;
        }
    }

    public static long takeAccumulatedTickNanos() {
        long result = accumulatedTickNanos;
        accumulatedTickNanos = 0L;
        return result;
    }
}
