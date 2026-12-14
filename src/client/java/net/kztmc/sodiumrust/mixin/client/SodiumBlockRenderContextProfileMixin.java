package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.model.AbstractBlockRenderContext", remap = false)
public abstract class SodiumBlockRenderContextProfileMixin {
    @Inject(method = "bufferDefaultModel", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginModelPartEmit(CallbackInfo ci) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.MODEL_PART_EMIT);
    }

    @Inject(method = "bufferDefaultModel", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endModelPartEmit(CallbackInfo ci) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.MODEL_PART_EMIT);
    }

    @Inject(method = "shadeQuad", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginShadeQuad(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.SHADE_QUAD);
    }

    @Inject(method = "shadeQuad", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endShadeQuad(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.SHADE_QUAD);
    }
}
