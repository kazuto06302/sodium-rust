package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.model.light.data.ArrayLightDataCache", remap = false)
public abstract class SodiumArrayLightDataCacheProfileMixin {
    @Inject(method = "get(III)I", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginCacheGet(int x, int y, int z, CallbackInfoReturnable<Integer> cir) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.AO_CACHE_GET);
    }

    @Inject(method = "get(III)I", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endCacheGet(int x, int y, int z, CallbackInfoReturnable<Integer> cir) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.AO_CACHE_GET);
    }
}
