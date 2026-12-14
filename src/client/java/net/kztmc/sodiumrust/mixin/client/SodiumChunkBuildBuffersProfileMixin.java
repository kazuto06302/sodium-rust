package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers", remap = false)
public abstract class SodiumChunkBuildBuffersProfileMixin {
    @Inject(method = "createMesh", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginMeshConsolidation(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.MESH_CONSOLIDATION);
    }

    @Inject(method = "createMesh", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endMeshConsolidation(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.MESH_CONSOLIDATION);
    }

    @Inject(method = "createModifiedTranslucentMesh", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginModifiedMeshConsolidation(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.MESH_CONSOLIDATION);
    }

    @Inject(method = "createModifiedTranslucentMesh", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endModifiedMeshConsolidation(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.MESH_CONSOLIDATION);
    }
}
