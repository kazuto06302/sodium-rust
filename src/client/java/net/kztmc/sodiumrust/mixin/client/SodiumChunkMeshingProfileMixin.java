package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask", remap = false)
public abstract class SodiumChunkMeshingProfileMixin {
    @Inject(method = "execute", at = @At("HEAD"), remap = false)
    private void sodiumRust$beginMeshExecution(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.MESH_EXECUTE);
    }

    @Inject(method = "execute", at = @At("RETURN"), remap = false)
    private void sodiumRust$endMeshExecution(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.MESH_EXECUTE);
    }
}
