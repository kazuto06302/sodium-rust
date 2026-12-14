package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.occlusion.DirectionalVisGraph", remap = false)
public abstract class SodiumOcclusionResolveProfileMixin {
    @Inject(method = "resolve", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginOcclusionResolve(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.OCCLUSION_RESOLVE);
    }

    @Inject(method = "resolve", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endOcclusionResolve(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.OCCLUSION_RESOLVE);
    }
}
