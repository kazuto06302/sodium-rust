package net.kztmc.sodiumrust;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.kztmc.sodiumrust.compute.ParticleBuffer;
import net.kztmc.sodiumrust.particle.RustManagedParticle;
import net.kztmc.sodiumrust.particle.RustParticleManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.world.entity.player.Player;

import java.util.List;

/**
 * First in-world integration of the Rust simulation with Minecraft's standard
 * ParticleEngine. This deliberately creates only one demonstration particle;
 * high-count rendering will use a separate batched renderer later.
 */
public final class RustParticleClientRuntime {
    private static final RustParticleManager MANAGER = new RustParticleManager();

    private static ClientLevel activeLevel;
    private static ParticleBuffer buffer;
    private static boolean demoParticleSpawned;

    private RustParticleClientRuntime() {
    }

    public static void initialize() {
        RustParticleProviders.register();
        ClientTickEvents.END_CLIENT_TICK.register(RustParticleClientRuntime::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> release());
    }

    private static void tick(Minecraft client) {
        if (!SodiumRustClient.isRuntimeReady()) {
            return;
        }

        ClientLevel level = client.level;
        if (level != activeLevel) {
            release();
            activeLevel = level;
            if (level == null) {
                return;
            }
            buffer = ParticleBuffer.create(new float[0], new float[0], new float[0], new float[0]);
            demoParticleSpawned = false;
            SodiumRustClient.LOGGER.info("Rust particle simulation attached to the current client world.");
        }

        if (level == null || buffer == null) {
            return;
        }

        if (!demoParticleSpawned && client.player != null) {
            spawnDemoParticle(client, client.player);
        }

        try {
            MANAGER.updateAndSync(buffer, 1.0f / 20.0f, 9.81f);
        } catch (RuntimeException error) {
            SodiumRustClient.LOGGER.error("Rust particle simulation failed; disabling it for this world.", error);
            release();
        }
    }

    private static void spawnDemoParticle(Minecraft client, Player player) {
        // Spawn clearly in front of the player. Spawning at the player's
        // position puts the quad inside the player model in first-person view.
        double yaw = Math.toRadians(player.getYRot());
        double x = player.getX() - Math.sin(yaw) * 2.0;
        double y = player.getY() + 1.0;
        double z = player.getZ() + Math.cos(yaw) * 2.0;

        SimpleParticleType type = RustParticles.TYPE;
        Particle created = client.particleEngine.createParticle(type, x, y, z, 0.0, 3.0, 0.0);
        if (!(created instanceof RustManagedParticle particle)) {
            SodiumRustClient.LOGGER.warn("Minecraft did not create the Rust demonstration particle.");
            demoParticleSpawned = true;
            return;
        }

        long[] ids = buffer.spawnBatchAndGetIds(
                new float[]{(float) x, (float) y, (float) z},
                new float[]{0.0f, 3.0f, 0.0f},
                new float[]{4.0f}
        );
        MANAGER.registerSpawned(ids, List.of(particle));
        client.particleEngine.add(particle);
        demoParticleSpawned = true;
        SodiumRustClient.LOGGER.info("Spawned Rust-managed demonstration particle (id={}).", ids[0]);
    }

    private static void release() {
        MANAGER.clear();
        if (buffer != null) {
            try {
                buffer.close();
            } catch (RuntimeException error) {
                SodiumRustClient.LOGGER.warn("Failed to release the Rust particle buffer.", error);
            }
            buffer = null;
        }
        activeLevel = null;
        demoParticleSpawned = false;
    }
}
