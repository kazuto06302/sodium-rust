package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.fabric.render.FluidRendererImpl", remap = false)
public abstract class SodiumFluidRendererProfileMixin {
    @Inject(method = "render", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginFluidRender(CallbackInfo ci) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.FLUID_RENDER);
    }

    @Inject(method = "render", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endFluidRender(CallbackInfo ci) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.FLUID_RENDER);
    }
}
