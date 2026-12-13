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
    private static final Matrix4f POSITION_MATRIX = new Matrix4f();

    private static final RustParticleRenderSnapshot SNAPSHOT = new RustParticleRenderSnapshot();
    private static final Vector3f RIGHT = new Vector3f();
    private static final Vector3f UP = new Vector3f();

    private static StagedVertexBuffer.Draw pendingDraw;
    private static int extractedCount;
    private static float partialTick;

    private static final int PROFILE_INTERVAL_FRAMES = 30;
    private static long snapshotNanos;
    private static long vertexBuildNanos;
    private static long uploadNanos;
    private static long submissionNanos;
    private static long maxSnapshotNanos;
    private static long maxVertexBuildNanos;
    private static long maxUploadNanos;
    private static long maxSubmissionNanos;
    private static int profileFrames;

    private RustParticleRenderer() {}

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

        long vertexBuildStarted = System.nanoTime();
        for (int i = 0; i < extractedCount; i++) {
            int offset = i * 3;
            float centerX = (float) (Mth.lerp(partialTick, previousPositions[offset], positions[offset]) - cameraPos.x);
            float centerY = (float) (Mth.lerp(partialTick, previousPositions[offset + 1], positions[offset + 1]) - cameraPos.y);
            float centerZ = (float) (Mth.lerp(partialTick, previousPositions[offset + 2], positions[offset + 2]) - cameraPos.z);

            int spriteIndex = spriteIndices[i];
            if (spriteIndex < 0 || spriteIndex >= SPRITES.length) {
                spriteIndex = 0;
            }
            float u0 = SPRITE_U0[spriteIndex];
            float u1 = SPRITE_U1[spriteIndex];
            float v0 = SPRITE_V0[spriteIndex];
            float v1 = SPRITE_V1[spriteIndex];

            float halfSize = Math.max(0.001f, sizes[i]);
            float lifetime = Math.max(lifetimes[i], 0.0001f);
            float remaining = Math.max(0.0f, 1.0f - ages[i] / lifetime);
            float fade = Math.min(1.0f, remaining * 4.0f);
            int colorOffset = i * 4;
            float red = colors[colorOffset];
            float green = colors[colorOffset + 1];
            float blue = colors[colorOffset + 2];
            float alpha = colors[colorOffset + 3] * fade;

            float rotation = rotations[i];
            float cos = Mth.cos(rotation);
            float sin = Mth.sin(rotation);
            float rx = (RIGHT.x * cos + UP.x * sin) * halfSize;
            float ry = (RIGHT.y * cos + UP.y * sin) * halfSize;
            float rz = (RIGHT.z * cos + UP.z * sin) * halfSize;
            float ux = (UP.x * cos - RIGHT.x * sin) * halfSize;
            float uy = (UP.y * cos - RIGHT.y * sin) * halfSize;
            float uz = (UP.z * cos - RIGHT.z * sin) * halfSize;

            vertices.addVertex(POSITION_MATRIX,
                    centerX - rx - ux, centerY - ry - uy, centerZ - rz - uz)
                    .setUv(u0, v1).setColor(red, green, blue, alpha).setLight(0x00F000F0);
            vertices.addVertex(POSITION_MATRIX,
                    centerX + rx - ux, centerY + ry - uy, centerZ + rz - uz)
                    .setUv(u1, v1).setColor(red, green, blue, alpha).setLight(0x00F000F0);
            vertices.addVertex(POSITION_MATRIX,
                    centerX + rx + ux, centerY + ry + uy, centerZ + rz + uz)
                    .setUv(u1, v0).setColor(red, green, blue, alpha).setLight(0x00F000F0);
            vertices.addVertex(POSITION_MATRIX,
                    centerX - rx + ux, centerY - ry + uy, centerZ - rz + uz)
                    .setUv(u0, v0).setColor(red, green, blue, alpha).setLight(0x00F000F0);
        }

        recordVertexBuildTime(System.nanoTime() - vertexBuildStarted);

        long uploadStarted = System.nanoTime();
        stagedBuffer.upload();
        recordUploadTime(System.nanoTime() - uploadStarted);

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

    private static void recordVertexBuildTime(long elapsedNanos) {
        vertexBuildNanos += elapsedNanos;
        maxVertexBuildNanos = Math.max(maxVertexBuildNanos, elapsedNanos);
    }

    private static void recordUploadTime(long elapsedNanos) {
        uploadNanos += elapsedNanos;
        maxUploadNanos = Math.max(maxUploadNanos, elapsedNanos);
    }

    private static void recordSubmissionTime(long elapsedNanos, int particleCount) {
        submissionNanos += elapsedNanos;
        maxSubmissionNanos = Math.max(maxSubmissionNanos, elapsedNanos);
        profileFrames++;
        if (profileFrames < PROFILE_INTERVAL_FRAMES) {
            return;
        }

        double divisor = profileFrames;
        net.kztmc.sodiumrust.SodiumRustClient.LOGGER.info(
                "Rust particle render profile: particles={}, frames={}, snapshotAvg={} ms (max={} ms), vertexBuildAvg={} ms (max={} ms), uploadAvg={} ms (max={} ms), submitAvg={} ms (max={} ms)",
                particleCount, profileFrames,
                formatMs(snapshotNanos / divisor), formatMs(maxSnapshotNanos),
                formatMs(vertexBuildNanos / divisor), formatMs(maxVertexBuildNanos),
                formatMs(uploadNanos / divisor), formatMs(maxUploadNanos),
                formatMs(submissionNanos / divisor), formatMs(maxSubmissionNanos)
        );
        snapshotNanos = 0L;
        vertexBuildNanos = 0L;
        uploadNanos = 0L;
        submissionNanos = 0L;
        maxSnapshotNanos = 0L;
        maxVertexBuildNanos = 0L;
        maxUploadNanos = 0L;
        maxSubmissionNanos = 0L;
        profileFrames = 0;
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
