package net.kztmc.sodiumrust.particle;

/**
 * Built-in sprite choices available to the experimental Rust particle renderer.
 *
 * The ordinal mapping must stay aligned with Rust's PARTICLE_SPRITE_COUNT
 * and RustParticleRenderer's sprite identifier palette.
 */
public enum ParticleSprite {
    GLITTER(0),
    FLAME(1),
    SMOKE(2),
    HEART(3),
    CRIT(4),
    BUBBLE(5);

    private final int index;

    ParticleSprite(int index) {
        this.index = index;
    }

    public int index() {
        return index;
    }
}
