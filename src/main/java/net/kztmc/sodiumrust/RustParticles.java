package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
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
        // Loading this class triggers registration during common initialization.
    }
}
