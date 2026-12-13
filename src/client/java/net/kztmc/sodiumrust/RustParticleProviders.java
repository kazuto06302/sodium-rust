package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry;
import net.kztmc.sodiumrust.particle.JavaBenchmarkParticle;
import net.kztmc.sodiumrust.particle.RustManagedParticle;

public final class RustParticleProviders {
    private RustParticleProviders() {}

    public static void register() {
        ParticleProviderRegistry registry = ParticleProviderRegistry.getInstance();
        registry.register(RustParticles.TYPE, sprites ->
                (options, level, x, y, z, velocityX, velocityY, velocityZ, random) ->
                        new RustManagedParticle(level, x, y, z, sprites.get(random), 60.0f)
        );
        registry.register(RustParticles.RENDERED_TYPE, sprites ->
                (options, level, x, y, z, velocityX, velocityY, velocityZ, random) -> {
                    RustParticleClientRuntime.enqueueRenderedParticle(
                            level, x, y, z, velocityX, velocityY, velocityZ);
                    return null;
                }
        );
        registry.register(RustParticles.JAVA_BENCHMARK_TYPE, sprites ->
                (options, level, x, y, z, velocityX, velocityY, velocityZ, random) ->
                        new JavaBenchmarkParticle(level, x, y, z, velocityX, velocityY, velocityZ,
                                sprites.get(random), 1_200,
                                RustParticleClientRuntime.isStaticJavaRenderBenchmarkActive())
        );
    }
}
