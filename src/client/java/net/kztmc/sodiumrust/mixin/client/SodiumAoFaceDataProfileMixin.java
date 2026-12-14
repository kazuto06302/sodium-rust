package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.model.light.smooth.AoFaceData", remap = false)
public abstract class SodiumAoFaceDataProfileMixin {
    @Inject(method = "initLightData", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginInitLightData(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.AO_FACE_INIT_LIGHT_DATA);
    }

    @Inject(method = "initLightData", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endInitLightData(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.AO_FACE_INIT_LIGHT_DATA);
    }

    @Inject(method = "calculateCornerBrightness", at = @At("HEAD"), remap = false, require = 0)
    private static void sodiumRust$beginCornerBrightness(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.AO_CORNER_BRIGHTNESS);
    }

    @Inject(method = "calculateCornerBrightness", at = @At("RETURN"), remap = false, require = 0)
    private static void sodiumRust$endCornerBrightness(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.AO_CORNER_BRIGHTNESS);
    }
}
