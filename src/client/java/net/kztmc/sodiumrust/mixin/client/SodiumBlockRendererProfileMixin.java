package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
public abstract class SodiumBlockRendererProfileMixin {
    @Inject(method = "renderModel", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginBlockModel(CallbackInfo ci) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.BLOCK_MODEL);
    }

    @Inject(method = "renderModel", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endBlockModel(CallbackInfo ci) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.BLOCK_MODEL);
    }
}
