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

    @Inject(
            method = "shadeQuad",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/model/light/LightPipeline;calculate(Lnet/caffeinemc/mods/sodium/client/model/quad/ModelQuadView;Lnet/minecraft/core/BlockPos;Lnet/caffeinemc/mods/sodium/client/model/light/data/QuadLightData;Lnet/minecraft/core/Direction;Lnet/minecraft/core/Direction;Lnet/minecraft/core/Direction;Z)V",
                    shift = At.Shift.BEFORE
            ),
            remap = false,
            require = 0
    )
    private void sodiumRust$beginLightPipelineCalculate(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_PIPELINE_CALCULATE);
    }

    @Inject(
            method = "shadeQuad",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/model/light/LightPipeline;calculate(Lnet/caffeinemc/mods/sodium/client/model/quad/ModelQuadView;Lnet/minecraft/core/BlockPos;Lnet/caffeinemc/mods/sodium/client/model/light/data/QuadLightData;Lnet/minecraft/core/Direction;Lnet/minecraft/core/Direction;Lnet/minecraft/core/Direction;Z)V",
                    shift = At.Shift.AFTER
            ),
            remap = false,
            require = 0
    )
    private void sodiumRust$endLightPipelineCalculate(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_PIPELINE_CALCULATE);
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_VERTEX_APPLY);
    }

    @Inject(method = "shadeQuad", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endLightVertexApply(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_VERTEX_APPLY);
    }

}
