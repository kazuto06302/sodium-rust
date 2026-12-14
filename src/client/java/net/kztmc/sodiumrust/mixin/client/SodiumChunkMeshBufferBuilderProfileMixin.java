package net.kztmc.sodiumrust.mixin.client;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import java.lang.foreign.MemorySegment;
import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder", remap = false)
public abstract class SodiumChunkMeshBufferBuilderProfileMixin {
    @Shadow @Final private int stride;
    @Shadow @Final private int initialCapacity;
    @Shadow private int vertexCapacity;
    @Shadow private MemorySegment buffer;

    @Inject(method = "start(I)V", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginBufferStart(int sectionIndex, CallbackInfo ci) {
        if (this.buffer == null) {
            BlockRenderProfiler.recordCounter(BlockRenderProfiler.Stage.VERTEX_BUFFER_START_NULL);
        } else if (this.vertexCapacity == this.initialCapacity) {
            BlockRenderProfiler.recordCounter(BlockRenderProfiler.Stage.VERTEX_BUFFER_START_CAPACITY_MATCH);
        } else {
            BlockRenderProfiler.recordCounter(BlockRenderProfiler.Stage.VERTEX_BUFFER_START_CAPACITY_MISMATCH);
        }
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_START);
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_INITIAL_RESET);
        BlockRenderProfiler.recordMetric(BlockRenderProfiler.Stage.VERTEX_BUFFER_RESET_BYTES,
                (long) this.initialCapacity * this.stride);
    }

    @Inject(method = "start(I)V", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endBufferStart(int sectionIndex, CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_START);
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_INITIAL_RESET);
    }

    @Inject(method = "push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginVertexPush(ChunkVertexEncoder.Vertex[] vertices, int materialBits, CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_PUSH);
    }

    @Inject(method = "push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endVertexPush(ChunkVertexEncoder.Vertex[] vertices, int materialBits, CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_PUSH);
    }

    @Redirect(
            method = "push([Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder;write(JI[Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/format/ChunkVertexEncoder$Vertex;I)J"
            ),
            remap = false,
            require = 0
    )
    private long sodiumRust$measureEncoderWrite(ChunkVertexEncoder encoder, long ptr, int materialBits,
                                                ChunkVertexEncoder.Vertex[] vertices, int sectionIndex) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_ENCODER_WRITE);
        try {
            return encoder.write(ptr, materialBits, vertices, sectionIndex);
        } finally {
            BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_ENCODER_WRITE);
        }
    }

    @Inject(method = "ensureCapacity(I)V", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginCapacityCheck(int vertexCount, CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_CAPACITY_CHECK);
    }

    @Inject(method = "ensureCapacity(I)V", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endCapacityCheck(int vertexCount, CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_CAPACITY_CHECK);
    }

    @Inject(method = "grow(I)V", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginGrow(int vertexCount, CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_GROW);
        long requestedCapacity = Math.max((long) this.vertexCapacity * 2L,
                (long) this.vertexCapacity + vertexCount);
        BlockRenderProfiler.recordMetric(BlockRenderProfiler.Stage.VERTEX_BUFFER_GROW_BYTES,
                requestedCapacity * this.stride);
    }

    @Inject(method = "grow(I)V", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endGrow(int vertexCount, CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_GROW);
    }

    @Inject(method = "reallocate(I)V", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginReallocate(int vertexCount, CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_REALLOCATE);
    }

    @Inject(method = "reallocate(I)V", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endReallocate(int vertexCount, CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.VERTEX_BUFFER_REALLOCATE);
    }
}
