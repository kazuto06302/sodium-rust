package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.kztmc.sodiumrust.particle.RustManagedParticle;

public final class RustParticleProviders {
    private RustParticleProviders() {
    }

    public static void register() {
        ParticleProviderRegistry.getInstance().register(RustParticles.TYPE, sprites ->
                (options, level, x, y, z, velocityX, velocityY, velocityZ, random) ->
                        new RustManagedParticle(level, x, y, z, sprites.get(random), 4.0f)
        );
    }
}
