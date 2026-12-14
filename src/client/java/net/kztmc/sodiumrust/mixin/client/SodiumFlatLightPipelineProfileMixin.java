package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.model.light.flat.FlatLightPipeline", remap = false)
public abstract class SodiumFlatLightPipelineProfileMixin {
    @Inject(method = "calculate", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginFlatCalculate(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_PIPELINE_FLAT_CALCULATE);
    }

    @Inject(method = "calculate", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endFlatCalculate(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.LIGHT_PIPELINE_FLAT_CALCULATE);
    }
}
