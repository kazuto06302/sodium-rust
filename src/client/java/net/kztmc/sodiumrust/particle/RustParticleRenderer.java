package net.kztmc.sodiumrust.particle;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.kztmc.sodiumrust.RustParticleClientRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.util.Mth;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Opt-in renderer for Rust-owned particles.
 *
 * Geometry is built from a compact native snapshot and submitted through
 * Minecraft's standard translucent particle pipeline and particle atlas.
 */
public final class RustParticleRenderer {
    private static final RenderPipeline PIPELINE = RenderPipelines.TRANSLUCENT_PARTICLE;
    private static final Identifier[] SPRITE_IDS = {
            Identifier.withDefaultNamespace("glitter_0"),
            Identifier.withDefaultNamespace("flame"),
            Identifier.withDefaultNamespace("big_smoke_0"),
            Identifier.withDefaultNamespace("heart"),
            Identifier.withDefaultNamespace("critical_hit"),
            Identifier.withDefaultNamespace("bubble")
    };
    private static final TextureAtlasSprite[] SPRITES = new TextureAtlasSprite[SPRITE_IDS.length];
    private static final float[] SPRITE_U0 = new float[SPRITE_IDS.length];
    private static final float[] SPRITE_U1 = new float[SPRITE_IDS.length];
    private static final float[] SPRITE_V0 = new float[SPRITE_IDS.length];
    private static final float[] SPRITE_V1 = new float[SPRITE_IDS.length];

    private static StagedVertexBuffer stagedBuffer;

    private static final Vector4f COLOR_MODULATOR = new Vector4f(1.0f, 1.0f, 1.0f, 1.0f);
    private static final Vector3f MODEL_OFFSET = new Vector3f();
    private static final Matrix4f TEXTURE_MATRIX = new Matrix4f();

    private static final RustParticleRenderSnapshot SNAPSHOT = new RustParticleRenderSnapshot();
    private static final Vector3f RIGHT = new Vector3f();
    private static final Vector3f UP = new Vector3f();

    private static StagedVertexBuffer.Draw pendingDraw;
    private static int extractedCount;
    private static float partialTick;
    private static float[] preparedQuadPositions = new float[0];
    private static float[] preparedAlphas = new float[0];
    private static int[] preparedPackedColors = new int[0];
    private static int[] preparedSpriteIndices = new int[0];

    private static final int PROFILE_WARMUP_FRAMES = 60;
    private static final int PROFILE_SAMPLE_FRAMES = 120;
    private static final long[][] PROFILE_SAMPLES = new long[15][PROFILE_SAMPLE_FRAMES];
    private static int warmupFrames;
    private static long snapshotNanos;
    private static long geometryComputeNanos;
    private static long vertexWriteNanos;
    private static long stagingFinalizeNanos;
    private static long gpuTransferNanos;
    private static long uploadOtherNanos;
    private static long poolAcquireNanos;
    private static long commandWriteNanos;
    private static long commandCopyNanos;
    private static long submissionNanos;
    private static long maxPoolAcquireNanos;
    private static long maxCommandWriteNanos;
    private static long maxCommandCopyNanos;
    private static int commandWriteCalls;
    private static int commandCopyCalls;
    private static long encoderCreateNanos, mapNanos, vertexStagingCopyNanos, sortIndexNanos, vertexStagingByteCount;
    private static int encoderCreateCallCount, mapCallCount, vertexStagingCopyCallCount, sortIndexCallCount;
    private static long maxSnapshotNanos;
    private static long maxGeometryComputeNanos;
    private static long maxVertexWriteNanos;
    private static long maxStagingFinalizeNanos;
    private static long maxGpuTransferNanos;
    private static long maxUploadOtherNanos;
    private static long maxSubmissionNanos;
    private static int profileFrames;
    private static long samplePoolAcquires, samplePoolReuses, samplePoolRequestedBytes, samplePoolAcquiredBytes;
    private static long sampleVertexStagingBytes;
    private static long sampleEncoderCreateCalls, sampleMapCalls, sampleVertexCopyCalls, sampleSortIndexCalls;
    private static long sampleWriteCalls, sampleCopyCalls;

    private RustParticleRenderer() {}

    /** Returns whether the supplied buffer is the renderer-owned instance. */
    public static boolean isProfileTarget(StagedVertexBuffer buffer) {
        return stagedBuffer != null && stagedBuffer == buffer;
    }

    public static void initialize() {
        if (stagedBuffer != null) {
            return;
        }
        stagedBuffer = new StagedVertexBuffer(
                () -> "Sodium-Rust particle buffer",
                RenderType.SMALL_BUFFER_SIZE
        );
        LevelExtractionEvents.END_EXTRACTION.register(RustParticleRenderer::extract);
        LevelRenderEvents.BEFORE_RENDER_PASS.register(RustParticleRenderer::prepare);
        LevelRenderEvents.END_MAIN.register(ignored -> stagedBuffer.endFrame());
    }

    private static void extract(LevelExtractionContext context) {
        if (!RustParticleClientRuntime.isRendererActive()) {
            extractedCount = 0;
            return;
        }

        long started = System.nanoTime();
        partialTick = context.deltaTracker().getGameTimeDeltaPartialTick(false);
        extractedCount = RustParticleClientRuntime.captureRenderSnapshot(SNAPSHOT);
        recordSnapshotTime(System.nanoTime() - started);
    }

    private static void prepare(LevelTerrainRenderContext context) {
        pendingDraw = null;
        if (stagedBuffer == null || extractedCount <= 0) {
            return;
        }

        RenderPipeline pipeline = PIPELINE;
        VertexFormat format = pipeline.getVertexFormatBinding(0);
        if (format == null) {
            throw new IllegalStateException("Translucent particle pipeline has no vertex format binding.");
        }

        PrimitiveTopology topology = pipeline.getPrimitiveTopology();
        StagedVertexBuffer.Draw draw = stagedBuffer.appendDraw(
                format,
                topology,
                topology == PrimitiveTopology.QUADS
                        ? RenderSystem.getProjectionType().vertexSorting()
                        : null
        );

        CameraRenderState camera = context.levelState().cameraRenderState;
        Vec3 cameraPos = camera.pos;

        RIGHT.set(1.0f, 0.0f, 0.0f);
        UP.set(0.0f, 1.0f, 0.0f);
        camera.orientation.transform(RIGHT);
        camera.orientation.transform(UP);

        var particleAtlas = Minecraft.getInstance().getAtlasManager()
                .getAtlasOrThrow(Identifier.withDefaultNamespace("particles"));
        for (int i = 0; i < SPRITE_IDS.length; i++) {
            TextureAtlasSprite sprite = particleAtlas.getSprite(SPRITE_IDS[i]);
            SPRITES[i] = sprite;
            SPRITE_U0[i] = sprite.getU0();
            SPRITE_U1[i] = sprite.getU1();
            SPRITE_V0[i] = sprite.getV0();
            SPRITE_V1[i] = sprite.getV1();
        }

        VertexConsumer vertices = stagedBuffer.getVertexBuilder(draw);
        float[] previousPositions = SNAPSHOT.previousPositions();
        float[] positions = SNAPSHOT.positions();
        float[] ages = SNAPSHOT.ages();
        float[] lifetimes = SNAPSHOT.lifetimes();
        float[] sizes = SNAPSHOT.sizes();
        float[] colors = SNAPSHOT.colors();
        float[] rotations = SNAPSHOT.rotations();
        int[] spriteIndices = SNAPSHOT.spriteIndices();

        ensurePreparedCapacity(extractedCount);

        long geometryStarted = System.nanoTime();
        for (int i = 0; i < extractedCount; i++) {
            int offset = i * 3;
            float centerX = (float) (Mth.lerp(partialTick, previousPositions[offset], positions[offset]) - cameraPos.x);
            float centerY = (float) (Mth.lerp(partialTick, previousPositions[offset + 1], positions[offset + 1]) - cameraPos.y);
            float centerZ = (float) (Mth.lerp(partialTick, previousPositions[offset + 2], positions[offset + 2]) - cameraPos.z);

            int spriteIndex = spriteIndices[i];
            if (spriteIndex < 0 || spriteIndex >= SPRITES.length) {
                spriteIndex = 0;
            }
            preparedSpriteIndices[i] = spriteIndex;

            float halfSize = Math.max(0.001f, sizes[i]);
            float lifetime = Math.max(lifetimes[i], 0.0001f);
            float remaining = Math.max(0.0f, 1.0f - ages[i] / lifetime);
            float fade = Math.min(1.0f, remaining * 4.0f);
            int colorOffset = i * 4;
            preparedAlphas[i] = colors[colorOffset + 3] * fade;
            int red = (int) (colors[colorOffset] * 255.0f);
            int green = (int) (colors[colorOffset + 1] * 255.0f);
            int blue = (int) (colors[colorOffset + 2] * 255.0f);
            int alpha = (int) (preparedAlphas[i] * 255.0f);
            preparedPackedColors[i] = (alpha << 24) | (red << 16) | (green << 8) | blue;

            float rotation = rotations[i];
            float cos = Mth.cos(rotation);
            float sin = Mth.sin(rotation);
            float rx = (RIGHT.x * cos + UP.x * sin) * halfSize;
            float ry = (RIGHT.y * cos + UP.y * sin) * halfSize;
            float rz = (RIGHT.z * cos + UP.z * sin) * halfSize;
            float ux = (UP.x * cos - RIGHT.x * sin) * halfSize;
            float uy = (UP.y * cos - RIGHT.y * sin) * halfSize;
            float uz = (UP.z * cos - RIGHT.z * sin) * halfSize;

            int vertexOffset = i * 12;
            preparedQuadPositions[vertexOffset] = centerX - rx - ux;
            preparedQuadPositions[vertexOffset + 1] = centerY - ry - uy;
            preparedQuadPositions[vertexOffset + 2] = centerZ - rz - uz;
            preparedQuadPositions[vertexOffset + 3] = centerX + rx - ux;
            preparedQuadPositions[vertexOffset + 4] = centerY + ry - uy;
            preparedQuadPositions[vertexOffset + 5] = centerZ + rz - uz;
            preparedQuadPositions[vertexOffset + 6] = centerX + rx + ux;
            preparedQuadPositions[vertexOffset + 7] = centerY + ry + uy;
            preparedQuadPositions[vertexOffset + 8] = centerZ + rz + uz;
            preparedQuadPositions[vertexOffset + 9] = centerX - rx + ux;
            preparedQuadPositions[vertexOffset + 10] = centerY - ry + uy;
            preparedQuadPositions[vertexOffset + 11] = centerZ - rz + uz;
        }
        recordGeometryComputeTime(System.nanoTime() - geometryStarted);

        long vertexWriteStarted = System.nanoTime();
        for (int i = 0; i < extractedCount; i++) {
            int vertexOffset = i * 12;
            int colorOffset = i * 4;
            int spriteIndex = preparedSpriteIndices[i];
            float u0 = SPRITE_U0[spriteIndex];
            float u1 = SPRITE_U1[spriteIndex];
            float v0 = SPRITE_V0[spriteIndex];
            float v1 = SPRITE_V1[spriteIndex];
            float red = colors[colorOffset];
            float green = colors[colorOffset + 1];
            float blue = colors[colorOffset + 2];
            int packedColor = preparedPackedColors[i];

            vertices.addVertex(
                    preparedQuadPositions[vertexOffset], preparedQuadPositions[vertexOffset + 1], preparedQuadPositions[vertexOffset + 2])
                    .setUv(u0, v1).setColor(packedColor).setLight(0x00F000F0);
            vertices.addVertex(
                    preparedQuadPositions[vertexOffset + 3], preparedQuadPositions[vertexOffset + 4], preparedQuadPositions[vertexOffset + 5])
                    .setUv(u1, v1).setColor(packedColor).setLight(0x00F000F0);
            vertices.addVertex(
                    preparedQuadPositions[vertexOffset + 6], preparedQuadPositions[vertexOffset + 7], preparedQuadPositions[vertexOffset + 8])
                    .setUv(u1, v0).setColor(packedColor).setLight(0x00F000F0);
            vertices.addVertex(
                    preparedQuadPositions[vertexOffset + 9], preparedQuadPositions[vertexOffset + 10], preparedQuadPositions[vertexOffset + 11])
                    .setUv(u0, v0).setColor(packedColor).setLight(0x00F000F0);
        }
        recordVertexWriteTime(System.nanoTime() - vertexWriteStarted);

        long uploadStarted = System.nanoTime();
        stagedBuffer.upload();
        long uploadElapsed = System.nanoTime() - uploadStarted;
        long finalizeElapsed = StagedVertexBufferProfile.consumeFinalizeNanos();
        long transferElapsed = StagedVertexBufferProfile.consumeTransferNanos();
        long poolAcquireElapsed = StagedVertexBufferProfile.consumePoolAcquireNanos();
        long commandWriteElapsed = StagedVertexBufferProfile.consumeWriteToBufferNanos();
        long commandCopyElapsed = StagedVertexBufferProfile.consumeCopyToBufferNanos();
        long encoderCreateElapsed = StagedVertexBufferProfile.consumeEncoderCreateNanos();
        long mapElapsed = StagedVertexBufferProfile.consumeMapNanos();
        long vertexStagingCopyElapsed = StagedVertexBufferProfile.consumeVertexStagingCopyNanos();
        long sortIndexElapsed = StagedVertexBufferProfile.consumeSortIndexNanos();
        int encoderCreateCalls = StagedVertexBufferProfile.consumeEncoderCreateCalls();
        int mapCalls = StagedVertexBufferProfile.consumeMapCalls();
        int vertexStagingCopyCalls = StagedVertexBufferProfile.consumeVertexStagingCopyCalls();
        int sortIndexCalls = StagedVertexBufferProfile.consumeSortIndexCalls();
        long vertexStagingBytes = StagedVertexBufferProfile.consumeVertexStagingBytes();
        int writeCalls = StagedVertexBufferProfile.consumeWriteToBufferCalls();
        int copyCalls = StagedVertexBufferProfile.consumeCopyToBufferCalls();
        recordUploadPhases(uploadElapsed, finalizeElapsed, transferElapsed,
                poolAcquireElapsed, commandWriteElapsed, commandCopyElapsed, writeCalls, copyCalls,
                encoderCreateElapsed, mapElapsed, vertexStagingCopyElapsed, sortIndexElapsed,
                encoderCreateCalls, mapCalls, vertexStagingCopyCalls, sortIndexCalls, vertexStagingBytes);

        pendingDraw = draw;
    }

    public static void draw(RenderPass renderPass) {
        if (stagedBuffer == null) {
            return;
        }
        StagedVertexBuffer.Draw draw = pendingDraw;
        if (draw == null) {
            return;
        }

        StagedVertexBuffer.ExecuteInfo info = stagedBuffer.getExecuteInfo(draw);
        if (info == null) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        var particleAtlas = minecraft.getAtlasManager()
                .getAtlasOrThrow(Identifier.withDefaultNamespace("particles"));
        var lightmapSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);

        GpuBufferSlice dynamicTransforms = RenderSystem.getDynamicUniforms().writeTransform(
                RenderSystem.getModelViewMatrixCopy(),
                COLOR_MODULATOR,
                MODEL_OFFSET,
                TEXTURE_MATRIX
        );

        long started = System.nanoTime();
        renderPass.pushDebugGroup(() -> "Sodium-Rust textured particle renderer");
        renderPass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE));
        RenderSystem.bindDefaultUniforms(renderPass);
        renderPass.setUniform("DynamicTransforms", dynamicTransforms);
        renderPass.setUniform("Sampler0", particleAtlas.getTextureView(), particleAtlas.getSampler());
        renderPass.setUniform("Sampler2", minecraft.gameRenderer.lightmap(), lightmapSampler);
        renderPass.setVertexBuffer(0, info.vertexBuffer().slice());
        renderPass.setIndexBuffer(info.indexBuffer(), info.indexType());
        renderPass.drawIndexed(info.indexCount(), 1, info.firstIndex(), info.baseVertex(), 0);
        renderPass.popDebugGroup();

        pendingDraw = null;
        recordSubmissionTime(System.nanoTime() - started, extractedCount);
    }

    private static void recordSnapshotTime(long elapsedNanos) {
        snapshotNanos += elapsedNanos;
        maxSnapshotNanos = Math.max(maxSnapshotNanos, elapsedNanos);
    }

    private static void recordGeometryComputeTime(long elapsedNanos) {
        geometryComputeNanos += elapsedNanos;
        maxGeometryComputeNanos = Math.max(maxGeometryComputeNanos, elapsedNanos);
    }

    private static void recordVertexWriteTime(long elapsedNanos) {
        vertexWriteNanos += elapsedNanos;
        maxVertexWriteNanos = Math.max(maxVertexWriteNanos, elapsedNanos);
    }

    private static void ensurePreparedCapacity(int particleCount) {
        if (preparedAlphas.length >= particleCount) {
            return;
        }
        int capacity = Math.max(particleCount, Math.max(256, preparedAlphas.length * 2));
        preparedAlphas = new float[capacity];
        preparedPackedColors = new int[capacity];
        preparedSpriteIndices = new int[capacity];
        preparedQuadPositions = new float[capacity * 12];
    }

    private static void recordUploadPhases(long totalNanos, long finalizeNanos, long transferNanos,
            long poolAcquireElapsed, long commandWriteElapsed, long commandCopyElapsed,
            int writeCalls, int copyCalls, long encoderCreateElapsed, long mapElapsed,
            long vertexStagingCopyElapsed, long sortIndexElapsed, int encoderCreateCalls,
            int mapCalls, int vertexStagingCopyCalls, int sortIndexCalls, long vertexStagingBytes) {
        long otherNanos = Math.max(0L, totalNanos - finalizeNanos - transferNanos);
        stagingFinalizeNanos += finalizeNanos;
        gpuTransferNanos += transferNanos;
        uploadOtherNanos += otherNanos;
        poolAcquireNanos += poolAcquireElapsed;
        commandWriteNanos += commandWriteElapsed;
        commandCopyNanos += commandCopyElapsed;
        commandWriteCalls += writeCalls;
        commandCopyCalls += copyCalls;
        encoderCreateNanos += encoderCreateElapsed;
        mapNanos += mapElapsed;
        vertexStagingCopyNanos += vertexStagingCopyElapsed;
        sortIndexNanos += sortIndexElapsed;
        encoderCreateCallCount += encoderCreateCalls;
        mapCallCount += mapCalls;
        vertexStagingCopyCallCount += vertexStagingCopyCalls;
        sortIndexCallCount += sortIndexCalls;
        vertexStagingByteCount += vertexStagingBytes;
        maxStagingFinalizeNanos = Math.max(maxStagingFinalizeNanos, finalizeNanos);
        maxGpuTransferNanos = Math.max(maxGpuTransferNanos, transferNanos);
        maxUploadOtherNanos = Math.max(maxUploadOtherNanos, otherNanos);
        maxPoolAcquireNanos = Math.max(maxPoolAcquireNanos, poolAcquireElapsed);
        maxCommandWriteNanos = Math.max(maxCommandWriteNanos, commandWriteElapsed);
        maxCommandCopyNanos = Math.max(maxCommandCopyNanos, commandCopyElapsed);
    }

    private static void recordSubmissionTime(long elapsedNanos, int particleCount) {
        submissionNanos += elapsedNanos;
        maxSubmissionNanos = Math.max(maxSubmissionNanos, elapsedNanos);

        if (warmupFrames < PROFILE_WARMUP_FRAMES) {
            warmupFrames++;
            StagedVertexBufferProfile.consumeAcquireCount();
            StagedVertexBufferProfile.consumeReusedCount();
            StagedVertexBufferProfile.consumeRequestedBytes();
            StagedVertexBufferProfile.consumeAcquiredBytes();
            clearFrameMetrics();
            if (warmupFrames == PROFILE_WARMUP_FRAMES) {
                net.kztmc.sodiumrust.SodiumRustClient.LOGGER.info(
                        "Rust particle render profile: warmup complete ({} frames); collecting {} measured frames.",
                        PROFILE_WARMUP_FRAMES, PROFILE_SAMPLE_FRAMES);
            }
            return;
        }

        int index = profileFrames;
        PROFILE_SAMPLES[0][index] = snapshotNanos;
        PROFILE_SAMPLES[1][index] = geometryComputeNanos;
        PROFILE_SAMPLES[2][index] = vertexWriteNanos;
        PROFILE_SAMPLES[3][index] = stagingFinalizeNanos;
        PROFILE_SAMPLES[4][index] = gpuTransferNanos;
        PROFILE_SAMPLES[5][index] = poolAcquireNanos;
        PROFILE_SAMPLES[6][index] = commandWriteNanos;
        PROFILE_SAMPLES[7][index] = commandCopyNanos;
        PROFILE_SAMPLES[8][index] = encoderCreateNanos;
        PROFILE_SAMPLES[9][index] = mapNanos;
        PROFILE_SAMPLES[10][index] = vertexStagingCopyNanos;
        PROFILE_SAMPLES[11][index] = sortIndexNanos;
        PROFILE_SAMPLES[12][index] = uploadOtherNanos;
        PROFILE_SAMPLES[13][index] = submissionNanos;
        // Comparable total: snapshot + geometry + vertex write + complete upload + draw submission.
        PROFILE_SAMPLES[14][index] = snapshotNanos + geometryComputeNanos + vertexWriteNanos
                + stagingFinalizeNanos + gpuTransferNanos + uploadOtherNanos + submissionNanos;

        samplePoolAcquires += StagedVertexBufferProfile.consumeAcquireCount();
        samplePoolReuses += StagedVertexBufferProfile.consumeReusedCount();
        samplePoolRequestedBytes += StagedVertexBufferProfile.consumeRequestedBytes();
        samplePoolAcquiredBytes += StagedVertexBufferProfile.consumeAcquiredBytes();
        sampleVertexStagingBytes += vertexStagingByteCount;
        sampleEncoderCreateCalls += encoderCreateCallCount;
        sampleMapCalls += mapCallCount;
        sampleVertexCopyCalls += vertexStagingCopyCallCount;
        sampleSortIndexCalls += sortIndexCallCount;
        sampleWriteCalls += commandWriteCalls;
        sampleCopyCalls += commandCopyCalls;

        profileFrames++;
        clearFrameMetrics();

        if (profileFrames < PROFILE_SAMPLE_FRAMES) {
            return;
        }

        String stats =
                "snapshot=" + formatStats(PROFILE_SAMPLES[0], profileFrames)
                + ", geometry=" + formatStats(PROFILE_SAMPLES[1], profileFrames)
                + ", vertexWrite=" + formatStats(PROFILE_SAMPLES[2], profileFrames)
                + ", finalize=" + formatStats(PROFILE_SAMPLES[3], profileFrames)
                + ", transfer=" + formatStats(PROFILE_SAMPLES[4], profileFrames)
                + ", poolAcquire=" + formatStats(PROFILE_SAMPLES[5], profileFrames)
                + ", writeToBuffer=" + formatStats(PROFILE_SAMPLES[6], profileFrames)
                + ", copyToBuffer=" + formatStats(PROFILE_SAMPLES[7], profileFrames)
                + ", encoderCreate=" + formatStats(PROFILE_SAMPLES[8], profileFrames)
                + ", stagingMap=" + formatStats(PROFILE_SAMPLES[9], profileFrames)
                + ", vertexStagingCopy=" + formatStats(PROFILE_SAMPLES[10], profileFrames)
                + ", sortedIndexWrite=" + formatStats(PROFILE_SAMPLES[11], profileFrames)
                + ", uploadOther=" + formatStats(PROFILE_SAMPLES[12], profileFrames)
                + ", submit=" + formatStats(PROFILE_SAMPLES[13], profileFrames)
                + ", measuredTotal=" + formatStats(PROFILE_SAMPLES[14], profileFrames);

        net.kztmc.sodiumrust.SodiumRustClient.LOGGER.info(
                "Rust particle render profile: particles={}, warmupFrames={}, measuredFrames={}, {} ms; "
                + "calls[encoderCreate={}, stagingMap={}, vertexStagingCopy={}, sortedIndexWrite={}, writeToBuffer={}, copyToBuffer={}], "
                + "vertexStagingBytes={} KB, pool[acquires={}, reuses={}, reuseRate={}%, requested={} KB, acquired={} KB]",
                particleCount, warmupFrames, profileFrames, stats,
                sampleEncoderCreateCalls, sampleMapCalls, sampleVertexCopyCalls, sampleSortIndexCalls,
                sampleWriteCalls, sampleCopyCalls, sampleVertexStagingBytes / 1024,
                samplePoolAcquires, samplePoolReuses,
                samplePoolAcquires == 0 ? 0.0 : samplePoolReuses * 100.0 / samplePoolAcquires,
                samplePoolRequestedBytes / 1024, samplePoolAcquiredBytes / 1024
        );

        profileFrames = 0;
        warmupFrames = 0;
        samplePoolAcquires = samplePoolReuses = samplePoolRequestedBytes = samplePoolAcquiredBytes = 0L;
        sampleVertexStagingBytes = 0L;
        sampleEncoderCreateCalls = sampleMapCalls = sampleVertexCopyCalls = sampleSortIndexCalls = 0L;
        sampleWriteCalls = sampleCopyCalls = 0L;
        for (long[] samples : PROFILE_SAMPLES) {
            java.util.Arrays.fill(samples, 0L);
        }
    }

    private static void clearFrameMetrics() {
        snapshotNanos = geometryComputeNanos = vertexWriteNanos = 0L;
        stagingFinalizeNanos = gpuTransferNanos = uploadOtherNanos = 0L;
        poolAcquireNanos = commandWriteNanos = commandCopyNanos = submissionNanos = 0L;
        encoderCreateNanos = mapNanos = vertexStagingCopyNanos = sortIndexNanos = vertexStagingByteCount = 0L;
        commandWriteCalls = commandCopyCalls = 0;
        encoderCreateCallCount = mapCallCount = vertexStagingCopyCallCount = sortIndexCallCount = 0;
        maxSnapshotNanos = maxGeometryComputeNanos = maxVertexWriteNanos = 0L;
        maxStagingFinalizeNanos = maxGpuTransferNanos = maxUploadOtherNanos = 0L;
        maxPoolAcquireNanos = maxCommandWriteNanos = maxCommandCopyNanos = maxSubmissionNanos = 0L;
    }

    private static String formatStats(long[] source, int count) {
        long[] sorted = java.util.Arrays.copyOf(source, count);
        java.util.Arrays.sort(sorted);
        long total = 0L;
        for (long value : sorted) total += value;
        double average = total / (double) count;
        double median = percentile(sorted, 0.50);
        double p95 = percentile(sorted, 0.95);
        long max = sorted[count - 1];
        return String.format(java.util.Locale.ROOT,
                "[avg=%.4f, median=%.4f, p95=%.4f, max=%.4f]",
                average / 1_000_000.0, median / 1_000_000.0,
                p95 / 1_000_000.0, max / 1_000_000.0);
    }

    private static double percentile(long[] sorted, double percentile) {
        if (sorted.length == 0) return 0.0;
        int index = Math.max(0, (int) Math.ceil(percentile * sorted.length) - 1);
        return sorted[Math.min(index, sorted.length - 1)];
    }

    private static String formatMs(double nanos) {
        return String.format(java.util.Locale.ROOT, "%.4f", nanos / 1_000_000.0);
    }

    public static void close() {
        if (stagedBuffer != null) {
            stagedBuffer.close();
            stagedBuffer = null;
        }
        pendingDraw = null;
        extractedCount = 0;
    }
}
