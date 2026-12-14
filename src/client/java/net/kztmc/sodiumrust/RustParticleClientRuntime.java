package net.kztmc.sodiumrust;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.kztmc.sodiumrust.compute.ParticleBuffer;
import net.kztmc.sodiumrust.particle.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class RustParticleClientRuntime {
    private static final int DEFAULT_BATCH_SIZE = 10_000;
    private static final int DEFAULT_SAMPLE_TICKS = 20;
    private static final float DELTA_TIME = 1.0f / 20.0f;
    private static final float GRAVITY = 9.81f;

    private static final RustParticleManager MANAGER = new RustParticleManager();
    private static final List<Particle> javaBenchmarkParticles = new ArrayList<>();

    private static ClientLevel activeLevel;
    private static ParticleBuffer buffer;
    private static BenchmarkMode benchmarkMode = BenchmarkMode.IDLE;
    private static long rustComputeNanos;
    private static long rustSyncNanos;
    private static long javaTickNanos;
    private static long maxRustComputeNanos;
    private static long maxRustSyncNanos;
    private static long maxJavaTickNanos;
    private static int samples;
    private static float[] queuedPositions = new float[0];
    private static float[] queuedVelocities = new float[0];
    private static int queuedParticleCount;

    private enum BenchmarkMode { IDLE, JAVA, JAVA_RENDER, RUST, RENDER_TEST, RENDERED, COMPARE_RENDER }

    private RustParticleClientRuntime() {}

    public static void initialize() {
        RustParticleProviders.register();
        RustParticleRenderer.initialize();
        net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.END_MAIN.register(ignored -> JavaParticleRenderProfile.endFrame());
        registerCommands();
        ClientTickEvents.END_CLIENT_TICK.register(RustParticleClientRuntime::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> release());
    }

    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(literal("sodiumrust")
                        .then(literal("particle")
                                .then(literal("stop").executes(context -> {
                                    stopBenchmark();
                                    context.getSource().sendFeedback(Component.literal("Sodium-Rust particle test stopped."));
                                    return 1;
                                }))
                                .then(literal("benchmark")
                                        .then(literal("vanilla").executes(context ->
                                                startBenchmark(context.getSource().getClient(), BenchmarkMode.JAVA, DEFAULT_BATCH_SIZE)))
                                        .then(literal("rust").executes(context ->
                                                startBenchmark(context.getSource().getClient(), BenchmarkMode.RUST, DEFAULT_BATCH_SIZE)))
                                        .then(literal("render").executes(context ->
                                                startBenchmark(context.getSource().getClient(), BenchmarkMode.JAVA_RENDER, DEFAULT_BATCH_SIZE)))
                                        .then(literal("compare").executes(context ->
                                                startCompareRenderBenchmark(context.getSource().getClient(), DEFAULT_BATCH_SIZE)))
                                        .then(argument("count", IntegerArgumentType.integer(1, 100_000))
                                                .then(literal("vanilla").executes(context ->
                                                        startBenchmark(context.getSource().getClient(), BenchmarkMode.JAVA,
                                                                IntegerArgumentType.getInteger(context, "count"))))
                                                .then(literal("rust").executes(context ->
                                                        startBenchmark(context.getSource().getClient(), BenchmarkMode.RUST,
                                                                IntegerArgumentType.getInteger(context, "count"))))
                                                .then(literal("render").executes(context ->
                                                        startBenchmark(context.getSource().getClient(), BenchmarkMode.JAVA_RENDER,
                                                                IntegerArgumentType.getInteger(context, "count"))))
                                                .then(literal("compare").executes(context ->
                                                        startCompareRenderBenchmark(context.getSource().getClient(),
                                                                IntegerArgumentType.getInteger(context, "count"))))
                                        )
                                )
                                .then(literal("renderer")
                                        .then(literal("test")
                                                .then(argument("count", IntegerArgumentType.integer(1, 100_000))
                                                        .executes(context -> startRenderTest(
                                                                context.getSource().getClient(),
                                                                IntegerArgumentType.getInteger(context, "count")
                                                        ))
                                                )
                                        )
                                        .then(literal("provider")
                                                .then(argument("count", IntegerArgumentType.integer(1, 100_000))
                                                        .executes(context -> startProviderTest(
                                                                context.getSource().getClient(),
                                                                IntegerArgumentType.getInteger(context, "count")
                                                        ))
                                                )
                                        )
                                )
                        )
                )
        );
    }
    private static int startBenchmark(Minecraft client, BenchmarkMode mode, int count) {
        if (!SodiumRustClient.isRuntimeReady()) {
            client.player.sendOverlayMessage(Component.literal("Sodium-Rust native runtime is not ready."));
            return 0;
        }
        if (client.level == null || client.player == null) {
            return 0;
        }
        if (client.level != activeLevel || buffer == null) {
            resetForLevel(client.level);
        }

        clearBenchmarkParticles();
        resetRustBuffer();
        resetMetrics();
        JavaParticleRenderProfile.reset();
        benchmarkMode = mode;

        if (mode == BenchmarkMode.RUST) {
            spawnRustBatch(client, client.player, count);
            client.player.sendOverlayMessage(Component.literal(
                    "Started Rust particle benchmark: " + count + " particles. Check the game log after each 20-tick sample."
            ));
        } else if (mode == BenchmarkMode.JAVA_RENDER) {
            spawnJavaBatch(client, client.player, count, true);
            client.player.sendOverlayMessage(Component.literal(
                    "Started static Java render baseline: " + count + " particles. They remain in view until /sodiumrust particle stop."
            ));
        } else {
            spawnJavaBatch(client, client.player, count, false);
            client.player.sendOverlayMessage(Component.literal(
                    "Started Java/ParticleEngine simulation baseline: " + count + " particles. Check the game log after each 20-tick sample."
            ));
        }
        return 1;
    }

    private static void tick(Minecraft client) {
        if (!SodiumRustClient.isRuntimeReady()) return;

        ClientLevel level = client.level;
        if (level != activeLevel) {
            releaseWorldResources();
            activeLevel = level;
            if (level == null) return;
            buffer = createEmptyBuffer();
            resetMetrics();
            SodiumRustClient.LOGGER.info("Rust particle benchmark runtime attached to the current client world.");
        }
        if (level == null) return;

        flushQueuedParticles(level);

        if ((benchmarkMode == BenchmarkMode.RENDER_TEST || benchmarkMode == BenchmarkMode.RENDERED
                || benchmarkMode == BenchmarkMode.COMPARE_RENDER) && buffer != null) {
            try {
                float gravity = benchmarkMode == BenchmarkMode.COMPARE_RENDER ? 0.0f : GRAVITY;
                int activeCount = buffer.update(DELTA_TIME, gravity);
                if (activeCount == 0) {
                    benchmarkMode = BenchmarkMode.IDLE;
                    SodiumRustClient.LOGGER.info("Rust-managed particle rendering stopped: no active particles remain.");
                }
            } catch (RuntimeException error) {
                SodiumRustClient.LOGGER.error("Rust-managed particle update failed; stopping rendering.", error);
                stopBenchmark();
            }
        } else if (benchmarkMode == BenchmarkMode.RUST && buffer != null) {
            try {
                int activeCount = MANAGER.updateAndSync(buffer, DELTA_TIME, GRAVITY);
                recordRustMetrics(activeCount);
            } catch (RuntimeException error) {
                SodiumRustClient.LOGGER.error("Rust particle benchmark failed; stopping the benchmark.", error);
                stopBenchmark();
            }
        } else if (benchmarkMode == BenchmarkMode.JAVA) {
            recordJavaMetrics();
        }
    }

    private static int startCompareRenderBenchmark(Minecraft client, int count) {
        if (!SodiumRustClient.isRuntimeReady() || client.level == null || client.player == null) {
            return 0;
        }
        if (client.level != activeLevel || buffer == null) {
            resetForLevel(client.level);
        }

        clearBenchmarkParticles();
        resetRustBuffer();
        resetMetrics();
        JavaParticleRenderProfile.reset();

        float[][] data = createStaticRenderBatchData(client.player, count);
        float[] positions = data[0];
        float[] velocities = data[1];
        float[] lifetimes = new float[count];
        java.util.Arrays.fill(lifetimes, 3600.0f);

        benchmarkMode = BenchmarkMode.COMPARE_RENDER;
        spawnJavaBatch(client, client.player, count, true);
        buffer.spawnBatchAndGetIds(positions, velocities, lifetimes);

        client.player.sendOverlayMessage(Component.literal(
                "Started parallel Java/Rust render comparison: " + count
                        + " particles per renderer (20,000 total at default). Use /sodiumrust particle stop to finish."
        ));
        SodiumRustClient.LOGGER.info(
                "Started parallel Java/Rust render comparison: javaParticles={}, rustParticles={}.",
                javaBenchmarkParticles.size(), count
        );
        return 1;
    }

    private static int startRenderTest(Minecraft client, int count) {
        if (!SodiumRustClient.isRuntimeReady()) {
            client.player.sendOverlayMessage(Component.literal("Sodium-Rust native runtime is not ready."));
            return 0;
        }
        if (client.level == null || client.player == null) {
            return 0;
        }
        if (client.level != activeLevel || buffer == null) {
            resetForLevel(client.level);
        }

        clearBenchmarkParticles();
        resetRustBuffer();
        resetMetrics();

        float[][] data = createBatchData(client.player, count);
        ParticleSprite[] palette = ParticleSprite.values();
        int[] spriteIndices = new int[count];
        float[] sizes = new float[count];
        float[] colors = new float[Math.multiplyExact(count, 4)];
        float[] rotations = new float[count];
        float[][] paletteColors = {
                {1.0f, 0.35f, 0.25f, 1.0f},
                {1.0f, 0.75f, 0.2f, 1.0f},
                {0.45f, 1.0f, 0.45f, 1.0f},
                {0.3f, 0.75f, 1.0f, 1.0f},
                {0.7f, 0.45f, 1.0f, 1.0f},
                {1.0f, 0.45f, 0.8f, 1.0f}
        };
        for (int i = 0; i < count; i++) {
            spriteIndices[i] = palette[i % palette.length].index();
            sizes[i] = 0.06f + (i % 5) * 0.035f;
            rotations[i] = (float) (i % 16) * ((float) Math.PI / 8.0f);
            float[] color = paletteColors[i % paletteColors.length];
            System.arraycopy(color, 0, colors, i * 4, 4);
        }
        RustParticleEmitter.spawnBatch(client.level, data[0], data[1], data[2], sizes, colors, rotations, spriteIndices);
        client.player.sendOverlayMessage(Component.literal(
                "Started experimental Rust renderer test: " + count
                        + " particles with spawn-time sprites, sizes, colors, and rotations; use /sodiumrust particle stop to stop."
        ));
        SodiumRustClient.LOGGER.info("Started experimental Rust renderer test: count={}.", count);
        return 1;
    }

    private static int startProviderTest(Minecraft client, int count) {
        if (!SodiumRustClient.isRuntimeReady() || client.level == null || client.player == null) {
            return 0;
        }
        if (client.level != activeLevel || buffer == null) {
            resetForLevel(client.level);
        }
        stopBenchmark();

        double yaw = Math.toRadians(client.player.getYRot());
        double originX = client.player.getX() - Math.sin(yaw) * 2.0;
        double originY = client.player.getY() + 1.0;
        double originZ = client.player.getZ() + Math.cos(yaw) * 2.0;
        for (int i = 0; i < count; i++) {
            double angle = Math.PI * 2.0 * i / count;
            double speed = 1.0 + (i % 4) * 0.35;
            client.level.addParticle(RustParticles.RENDERED_TYPE,
                    originX, originY, originZ,
                    Math.cos(angle) * speed, 2.0 + (i % 5) * 0.25, Math.sin(angle) * speed);
        }
        client.player.sendOverlayMessage(Component.literal(
                "Queued " + count + " Fabric particle-provider requests for the Rust renderer."
        ));
        return 1;
    }

    /**
     * Queues one particle requested through the registered Fabric particle type.
     * Particles are flushed to Rust as one batch at the end of the client tick.
     */
    public static boolean enqueueRenderedParticle(ClientLevel level,
            double x, double y, double z, double velocityX, double velocityY, double velocityZ) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || !SodiumRustClient.isRuntimeReady()
                || level == null || client.level != level
                || (benchmarkMode != BenchmarkMode.IDLE && benchmarkMode != BenchmarkMode.RENDERED)) {
            return false;
        }
        if (level != activeLevel || buffer == null) {
            resetForLevel(level);
        }
        ensureQueuedCapacity(queuedParticleCount + 1);
        int offset = queuedParticleCount * 3;
        queuedPositions[offset] = (float) x;
        queuedPositions[offset + 1] = (float) y;
        queuedPositions[offset + 2] = (float) z;
        queuedVelocities[offset] = (float) velocityX;
        queuedVelocities[offset + 1] = (float) velocityY;
        queuedVelocities[offset + 2] = (float) velocityZ;
        queuedParticleCount++;
        return true;
    }

    private static void ensureQueuedCapacity(int required) {
        if (required <= queuedPositions.length / 3) return;
        int capacity = Math.max(required, Math.max(16, queuedPositions.length / 3 * 2));
        queuedPositions = java.util.Arrays.copyOf(queuedPositions, capacity * 3);
        queuedVelocities = java.util.Arrays.copyOf(queuedVelocities, capacity * 3);
    }

    private static void flushQueuedParticles(ClientLevel level) {
        int count = queuedParticleCount;
        if (count == 0) return;
        queuedParticleCount = 0;
        if (level != activeLevel || buffer == null
                || (benchmarkMode != BenchmarkMode.IDLE && benchmarkMode != BenchmarkMode.RENDERED)) {
            return;
        }

        float[] positions = java.util.Arrays.copyOf(queuedPositions, count * 3);
        float[] velocities = java.util.Arrays.copyOf(queuedVelocities, count * 3);
        float[] lifetimes = new float[count];
        float[] sizes = new float[count];
        float[] colors = new float[count * 4];
        float[] rotations = new float[count];
        int[] sprites = new int[count];
        java.util.Arrays.fill(lifetimes, 2.5f);
        java.util.Arrays.fill(sizes, 0.12f);
        java.util.Arrays.fill(colors, 1.0f);
        java.util.Arrays.fill(sprites, ParticleSprite.GLITTER.index());
        try {
            buffer.spawnBatch(positions, velocities, lifetimes, sizes, colors, rotations, sprites);
            benchmarkMode = BenchmarkMode.RENDERED;
        } catch (RuntimeException error) {
            SodiumRustClient.LOGGER.error("Failed to flush queued Rust particle spawns.", error);
        }
    }

    /**
     * Adds an opt-in batch to the custom Rust renderer without creating
     * Minecraft Particle instances. Must be called on the client thread.
     */
    public static void spawnRenderedBatch(ClientLevel level,
            float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, int[] spriteIndices) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            throw new IllegalStateException("Rust particles must be spawned on the Minecraft client thread.");
        }
        if (!SodiumRustClient.isRuntimeReady()) {
            throw new IllegalStateException("Sodium-Rust native runtime is not ready.");
        }
        if (level == null || client.level != level) {
            throw new IllegalArgumentException("Particles can only be spawned into the current client level.");
        }
        if (benchmarkMode != BenchmarkMode.IDLE && benchmarkMode != BenchmarkMode.RENDERED) {
            throw new IllegalStateException("Stop the active benchmark or renderer test before spawning regular Rust particles.");
        }
        if (level != activeLevel || buffer == null) {
            resetForLevel(level);
        }
        buffer.spawnBatch(positions, velocities, lifetimes, sizes, rgbaColors, rotations, spriteIndices);
        benchmarkMode = BenchmarkMode.RENDERED;
    }

    public static void spawnRenderedBatch(ClientLevel level,
            float[] positions, float[] velocities, float[] lifetimes,
            float[] sizes, float[] rgbaColors, float[] rotations, ParticleSprite[] sprites) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            throw new IllegalStateException("Rust particles must be spawned on the Minecraft client thread.");
        }
        if (!SodiumRustClient.isRuntimeReady()) {
            throw new IllegalStateException("Sodium-Rust native runtime is not ready.");
        }
        if (level == null || client.level != level) {
            throw new IllegalArgumentException("Particles can only be spawned into the current client level.");
        }
        if (benchmarkMode != BenchmarkMode.IDLE && benchmarkMode != BenchmarkMode.RENDERED) {
            throw new IllegalStateException("Stop the active benchmark or renderer test before spawning regular Rust particles.");
        }
        if (level != activeLevel || buffer == null) {
            resetForLevel(level);
        }
        buffer.spawnBatch(positions, velocities, lifetimes, sizes, rgbaColors, rotations, sprites);
        benchmarkMode = BenchmarkMode.RENDERED;
    }

    public static boolean isRendererActive() {
        return (benchmarkMode == BenchmarkMode.RENDER_TEST || benchmarkMode == BenchmarkMode.RENDERED
                || benchmarkMode == BenchmarkMode.COMPARE_RENDER) && buffer != null;
    }

    public static boolean isRenderTestActive() {
        return benchmarkMode == BenchmarkMode.RENDER_TEST && buffer != null;
    }

    public static int captureRenderSnapshot(RustParticleRenderSnapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("Render snapshot must not be null.");
        }
        if (!isRendererActive()) {
            return 0;
        }
        return snapshot.capture(buffer);
    }

    private static void spawnRustBatch(Minecraft client, Player player, int batchSize) {
        float[][] data = createBatchData(player, batchSize);
        float[] positions = data[0];
        float[] velocities = data[1];
        float[] lifetimes = data[2];
        List<RustManagedParticle> particles = new ArrayList<>(batchSize);
        SimpleParticleType type = RustParticles.TYPE;

        for (int i = 0; i < batchSize; i++) {
            int offset = i * 3;
            Particle created = client.particleEngine.createParticle(type,
                    positions[offset], positions[offset + 1], positions[offset + 2],
                    velocities[offset], velocities[offset + 1], velocities[offset + 2]);
            if (created instanceof RustManagedParticle particle) particles.add(particle);
        }

        if (particles.isEmpty()) {
            benchmarkMode = BenchmarkMode.IDLE;
            return;
        }
        if (particles.size() != batchSize) {
            positions = java.util.Arrays.copyOf(positions, particles.size() * 3);
            velocities = java.util.Arrays.copyOf(velocities, particles.size() * 3);
            lifetimes = java.util.Arrays.copyOf(lifetimes, particles.size());
        }

        long[] ids = buffer.spawnBatchAndGetIds(positions, velocities, lifetimes);
        MANAGER.registerSpawned(ids, particles);
        for (RustManagedParticle particle : particles) client.particleEngine.add(particle);
        SodiumRustClient.LOGGER.info("Started Rust particle benchmark batch: count={}, firstId={}, lastId={}.",
                ids.length, ids[0], ids[ids.length - 1]);
    }

    private static void spawnJavaBatch(Minecraft client, Player player, int batchSize, boolean renderOnly) {
        float[][] data = renderOnly ? createStaticRenderBatchData(player, batchSize) : createBatchData(player, batchSize);
        float[] positions = data[0];
        float[] velocities = data[1];
        SimpleParticleType type = RustParticles.JAVA_BENCHMARK_TYPE;

        for (int i = 0; i < batchSize; i++) {
            int offset = i * 3;
            Particle created = client.particleEngine.createParticle(type,
                    positions[offset], positions[offset + 1], positions[offset + 2],
                    velocities[offset], velocities[offset + 1], velocities[offset + 2]);
            if (created != null) {
                javaBenchmarkParticles.add(created);
                client.particleEngine.add(created);
            }
        }
        SodiumRustClient.LOGGER.info("Started Java particle benchmark batch: requested={}, created={}.",
                batchSize, javaBenchmarkParticles.size());
    }

    private static float[][] createStaticRenderBatchData(Player player, int batchSize) {
        double yaw = Math.toRadians(player.getYRot());
        double forwardX = -Math.sin(yaw);
        double forwardZ = Math.cos(yaw);
        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);
        float[] positions = new float[batchSize * 3];
        float[] velocities = new float[batchSize * 3];
        float[] lifetimes = new float[batchSize];
        for (int i = 0; i < batchSize; i++) {
            double radius = Math.sqrt((i + 0.5) / batchSize);
            double angle = i * 2.399963229728653;
            double horizontal = Math.cos(angle) * radius * 1.25;
            double vertical = Math.sin(angle) * radius * 0.85;
            double depth = 3.0 + Math.sin(angle * 0.37) * 0.20;
            int offset = i * 3;
            positions[offset] = (float) (player.getX() + forwardX * depth + rightX * horizontal);
            positions[offset + 1] = (float) (player.getY() + 1.0 + vertical);
            positions[offset + 2] = (float) (player.getZ() + forwardZ * depth + rightZ * horizontal);
            lifetimes[i] = 60.0f;
        }
        return new float[][] { positions, velocities, lifetimes };
    }

    private static float[][] createBatchData(Player player, int batchSize) {
        double yaw = Math.toRadians(player.getYRot());
        float originX = (float) (player.getX() - Math.sin(yaw) * 2.0);
        float originY = (float) (player.getY() + 1.0);
        float originZ = (float) (player.getZ() + Math.cos(yaw) * 2.0);

        float[] positions = new float[batchSize * 3];
        float[] velocities = new float[batchSize * 3];
        float[] lifetimes = new float[batchSize];
        for (int i = 0; i < batchSize; i++) {
            double angle = (Math.PI * 2.0 * i) / batchSize;
            float speed = 1.0f + (i % 4) * 0.35f;
            int offset = i * 3;
            positions[offset] = originX;
            positions[offset + 1] = originY;
            positions[offset + 2] = originZ;
            velocities[offset] = (float) Math.cos(angle) * speed;
            velocities[offset + 1] = 2.5f + (i % 5) * 0.35f;
            velocities[offset + 2] = (float) Math.sin(angle) * speed;
            lifetimes[i] = 60.0f;
        }
        return new float[][] { positions, velocities, lifetimes };
    }

    private static void recordRustMetrics(int activeCount) {
        if (activeCount <= 0) return;
        long compute = MANAGER.lastRustComputeNanos();
        long sync = MANAGER.lastSyncNanos();
        rustComputeNanos += compute;
        rustSyncNanos += sync;
        maxRustComputeNanos = Math.max(maxRustComputeNanos, compute);
        maxRustSyncNanos = Math.max(maxRustSyncNanos, sync);
        samples++;

        if (samples >= DEFAULT_SAMPLE_TICKS) {
            SodiumRustClient.LOGGER.info(
                    "Particle comparison [RUST]: active={}, tracked={}, rustComputeAvg={} ms, javaSyncAvg={} ms, combinedMeasuredAvg={} ms, rustComputeMax={} ms, javaSyncMax={} ms, samples={} ticks",
                    activeCount, MANAGER.trackedParticleCount(),
                    formatMs(rustComputeNanos / (double) samples / 1_000_000.0),
                    formatMs(rustSyncNanos / (double) samples / 1_000_000.0),
                    formatMs((rustComputeNanos + rustSyncNanos) / (double) samples / 1_000_000.0),
                    formatMs(maxRustComputeNanos / 1_000_000.0),
                    formatMs(maxRustSyncNanos / 1_000_000.0), samples
            );
            resetMetrics();
        }
    }

    private static void recordJavaMetrics() {
        long tickNanos = JavaBenchmarkParticle.takeAccumulatedTickNanos();
        javaTickNanos += tickNanos;
        maxJavaTickNanos = Math.max(maxJavaTickNanos, tickNanos);
        samples++;
        if (samples >= DEFAULT_SAMPLE_TICKS) {
            SodiumRustClient.LOGGER.info(
                    "Particle comparison [JAVA]: active={}, particleTickAvgPerClientTick={} ms, particleTickMaxPerClientTick={} ms, samples={} ticks",
                    javaBenchmarkParticles.size(),
                    formatMs(javaTickNanos / (double) samples / 1_000_000.0),
                    formatMs(maxJavaTickNanos / 1_000_000.0), samples
            );
            resetMetrics();
        }
    }

    private static void stopBenchmark() {
        queuedParticleCount = 0;
        clearBenchmarkParticles();
        resetRustBuffer();
        benchmarkMode = BenchmarkMode.IDLE;
        resetMetrics();
        JavaParticleRenderProfile.reset();
    }

    private static void clearBenchmarkParticles() {
        MANAGER.clear();
        for (Particle particle : javaBenchmarkParticles) particle.remove();
        javaBenchmarkParticles.clear();
        JavaBenchmarkParticle.takeAccumulatedTickNanos();
    }

    private static void resetRustBuffer() {
        if (buffer != null) {
            try { buffer.close(); }
            catch (RuntimeException error) {
                SodiumRustClient.LOGGER.warn("Failed to reset Rust particle benchmark buffer.", error);
            }
        }
        if (activeLevel != null) buffer = createEmptyBuffer();
    }

    private static ParticleBuffer createEmptyBuffer() {
        return ParticleBuffer.create(new float[0], new float[0], new float[0], new float[0]);
    }

    private static void resetForLevel(ClientLevel level) {
        releaseWorldResources();
        activeLevel = level;
        buffer = createEmptyBuffer();
        resetMetrics();
    }

    public static boolean isJavaRendererBenchmarkActive() {
        return (benchmarkMode == BenchmarkMode.RUST || benchmarkMode == BenchmarkMode.JAVA_RENDER
                || benchmarkMode == BenchmarkMode.COMPARE_RENDER) && buffer != null;
    }

    public static boolean isStaticJavaRenderBenchmarkActive() {
        return benchmarkMode == BenchmarkMode.JAVA_RENDER || benchmarkMode == BenchmarkMode.COMPARE_RENDER;
    }

    private static void resetMetrics() {
        rustComputeNanos = 0L;
        rustSyncNanos = 0L;
        javaTickNanos = 0L;
        maxRustComputeNanos = 0L;
        maxRustSyncNanos = 0L;
        maxJavaTickNanos = 0L;
        samples = 0;
    }

    private static String formatMs(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    private static void releaseWorldResources() {
        queuedParticleCount = 0;
        clearBenchmarkParticles();
        if (buffer != null) {
            try { buffer.close(); }
            catch (RuntimeException error) {
                SodiumRustClient.LOGGER.warn("Failed to release the Rust particle buffer.", error);
            }
            buffer = null;
        }
        benchmarkMode = BenchmarkMode.IDLE;
    }

    private static void release() {
        releaseWorldResources();
        activeLevel = null;
        resetMetrics();
    }
}
