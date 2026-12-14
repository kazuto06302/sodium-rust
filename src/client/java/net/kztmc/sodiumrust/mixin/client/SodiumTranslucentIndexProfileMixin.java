package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.data.DynamicSorter", remap = false)
public abstract class SodiumTranslucentIndexProfileMixin {
    @Inject(method = "writeIndexBuffer", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginIndexWrite(CallbackInfo ci) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.TRANSLUCENT_INDEX_WRITE);
    }

    @Inject(method = "writeIndexBuffer", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endIndexWrite(CallbackInfo ci) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.TRANSLUCENT_INDEX_WRITE);
    }
}
