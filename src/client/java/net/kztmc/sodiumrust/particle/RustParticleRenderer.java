package net.kztmc.sodiumrust.particle;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext;
import net.kztmc.sodiumrust.RustParticleClientRuntime;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Opt-in proof of concept for rendering Rust-owned particle positions without
 * creating or synchronizing Minecraft Particle objects.
 *
 * This first renderer deliberately uses Minecraft's built-in debug filled-box
 * pipeline and solid-color quads. Textured particle-atlas rendering is a later
 * step; this isolates the render-pass integration and bulk geometry path first.
 */
public final class RustParticleRenderer {
    private static final RenderPipeline PIPELINE = RenderPipelines.DEBUG_FILLED_BOX;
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
        if (!RustParticleClientRuntime.isRenderTestActive()) {
            extractedCount = 0;
            return;
        }

        extractedCount = RustParticleClientRuntime.captureRenderSnapshot(SNAPSHOT);
    }

    private static void prepare(LevelTerrainRenderContext context) {
        pendingDraw = null;
        if (stagedBuffer == null) {
            return;
        }
        if (extractedCount <= 0) {
            return;
        }

        RenderPipeline pipeline = PIPELINE;
        VertexFormat format = pipeline.getVertexFormatBinding(0);
        if (format == null) {
            throw new IllegalStateException("Debug particle pipeline has no vertex format binding.");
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

        VertexConsumer vertices = stagedBuffer.getVertexBuilder(draw);
        float[] positions = SNAPSHOT.positions();
        float[] ages = SNAPSHOT.ages();

        for (int i = 0; i < extractedCount; i++) {
            int offset = i * 3;
            float centerX = (float) (positions[offset] - cameraPos.x);
            float centerY = (float) (positions[offset + 1] - cameraPos.y);
            float centerZ = (float) (positions[offset + 2] - cameraPos.z);

            float halfSize = 0.06f;
            float fade = Math.max(0.15f, 1.0f - ages[i] / 60.0f);
            float alpha = 0.85f * fade;

            float rx = RIGHT.x * halfSize;
            float ry = RIGHT.y * halfSize;
            float rz = RIGHT.z * halfSize;
            float ux = UP.x * halfSize;
            float uy = UP.y * halfSize;
            float uz = UP.z * halfSize;

            vertices.addVertex(POSITION_MATRIX,
                    centerX - rx - ux, centerY - ry - uy, centerZ - rz - uz)
                    .setColor(0.25f, 0.78f, 1.0f, alpha);
            vertices.addVertex(POSITION_MATRIX,
                    centerX + rx - ux, centerY + ry - uy, centerZ + rz - uz)
                    .setColor(0.25f, 0.78f, 1.0f, alpha);
            vertices.addVertex(POSITION_MATRIX,
                    centerX + rx + ux, centerY + ry + uy, centerZ + rz + uz)
                    .setColor(0.25f, 0.78f, 1.0f, alpha);
            vertices.addVertex(POSITION_MATRIX,
                    centerX - rx + ux, centerY - ry + uy, centerZ - rz + uz)
                    .setColor(0.25f, 0.78f, 1.0f, alpha);
        }

        stagedBuffer.upload();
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

        GpuBufferSlice dynamicTransforms = RenderSystem.getDynamicUniforms().writeTransform(
                RenderSystem.getModelViewMatrixCopy(),
                COLOR_MODULATOR,
                MODEL_OFFSET,
                TEXTURE_MATRIX
        );

        renderPass.pushDebugGroup(() -> "Sodium-Rust experimental particle renderer");
        renderPass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE));
        RenderSystem.bindDefaultUniforms(renderPass);
        renderPass.setUniform("DynamicTransforms", dynamicTransforms);
        renderPass.setVertexBuffer(0, info.vertexBuffer().slice());
        renderPass.setIndexBuffer(info.indexBuffer(), info.indexType());
        renderPass.drawIndexed(info.indexCount(), 1, info.firstIndex(), info.baseVertex(), 0);
        renderPass.popDebugGroup();

        pendingDraw = null;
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
