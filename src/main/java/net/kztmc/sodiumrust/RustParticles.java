package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;

public final class RustParticles {
    public static final SimpleParticleType TYPE = Registry.register(
            BuiltInRegistries.PARTICLE_TYPE,
            Identifier.fromNamespaceAndPath("sodium-rust", "rust_particle"),
            FabricParticleTypes.simple(true)
    );

    public static final SimpleParticleType RENDERED_TYPE = Registry.register(
            BuiltInRegistries.PARTICLE_TYPE,
            Identifier.fromNamespaceAndPath("sodium-rust", "rust_rendered_particle"),
            FabricParticleTypes.simple(true)
    );

    public static final SimpleParticleType JAVA_BENCHMARK_TYPE = Registry.register(
            BuiltInRegistries.PARTICLE_TYPE,
            Identifier.fromNamespaceAndPath("sodium-rust", "java_benchmark_particle"),
            FabricParticleTypes.simple(true)
    );

    private RustParticles() {}

    public static void initialize() {
        // Loading this class triggers particle type registration during common initialization.
    }
}
