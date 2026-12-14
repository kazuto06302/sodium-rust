package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.model.light.smooth.SmoothLightPipeline", remap = false)
public abstract class SodiumSmoothLightPipelineProfileMixin {
    @Inject(method = "calculate", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginSmoothCalculate(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_PIPELINE_SMOOTH_CALCULATE);
    }

    @Inject(method = "calculate", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endSmoothCalculate(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_PIPELINE_SMOOTH_CALCULATE);
    }

    @Inject(method = "getCachedFaceData", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginFaceCacheLookup(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.AO_FACE_CACHE_LOOKUP);
    }

    @Inject(method = "getCachedFaceData", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endFaceCacheLookup(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.AO_FACE_CACHE_LOOKUP);
    }

    @Inject(method = "applyAlignedFullFace", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginAlignedFull(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_ALIGNED_FULL);
    }

    @Inject(method = "applyAlignedFullFace", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endAlignedFull(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_ALIGNED_FULL);
    }

    @Inject(method = "applyAlignedPartialFace", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginAlignedPartial(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_ALIGNED_PARTIAL);
    }

    @Inject(method = "applyAlignedPartialFace", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endAlignedPartial(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_ALIGNED_PARTIAL);
    }

    @Inject(method = "applyParallelFace", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginParallel(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_PARALLEL);
    }

    @Inject(method = "applyParallelFace", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endParallel(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_PARALLEL);
    }

    @Inject(method = "applyNonParallelFace", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginNonParallel(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_NON_PARALLEL);
    }

    @Inject(method = "applyNonParallelFace", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endNonParallel(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_NON_PARALLEL);
    }

    @Inject(method = "applyIrregularFace", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginIrregular(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_IRREGULAR);
    }

    @Inject(method = "applyIrregularFace", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endIrregular(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_SMOOTH_IRREGULAR);
    }
}
