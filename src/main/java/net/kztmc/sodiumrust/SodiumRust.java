package net.kztmc.sodiumrust;

import net.fabricmc.api.ModInitializer;

/**
 * Registers the particle type during the common initialization phase,
 * before the client particle provider is installed.
 */
public final class SodiumRust implements ModInitializer {
    @Override
    public void onInitialize() {
        // Trigger static particle type registration.
        RustParticles.initialize();
    }
}
