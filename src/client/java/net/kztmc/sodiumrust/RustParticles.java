package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.kztmc.sodiumrust.particle.RustManagedParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;

public final class RustParticles {
    public static final SimpleParticleType TYPE = Registry.register(
            BuiltInRegistries.PARTICLE_TYPE,
            Identifier.fromNamespaceAndPath(SodiumRustClient.MOD_ID, "rust_particle"),
            FabricParticleTypes.simple(true)
    );

    private RustParticles() {
    }

    public static void initialize() {
        // Loading this class registers TYPE during common initialization.
    }

    public static void registerProvider() {
        ParticleProviderRegistry.getInstance().register(TYPE, sprites ->
                (options, level, x, y, z, velocityX, velocityY, velocityZ, random) ->
                        new RustManagedParticle(level, x, y, z, sprites.get(random), 4.0f)
        );
    }
}
