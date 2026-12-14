package net.kztmc.sodiumrust.mixin.client;

import net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.foreign.MemorySegment;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder", remap = false)
public abstract class SodiumChunkMeshBufferBuilderMixin {
    @Shadow @Final private int initialCapacity;
    @Shadow private int vertexCapacity;
    @Shadow private MemorySegment buffer;

    @Shadow
    private void reallocate(int vertexCount) {
        throw new AssertionError();
    }

    @Redirect(
            method = "start(I)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/vertex/builder/ChunkMeshBufferBuilder;reallocate(I)V"
            ),
            remap = false,
            require = 1
    )
    private void sodiumRust$reuseInitialBuffer(ChunkMeshBufferBuilder instance, int vertexCount) {
        if (this.buffer == null || this.vertexCapacity != this.initialCapacity) {
            this.reallocate(vertexCount);
        }
    }
}
