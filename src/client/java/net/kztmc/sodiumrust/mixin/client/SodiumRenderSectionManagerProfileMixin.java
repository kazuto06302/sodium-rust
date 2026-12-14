package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
public abstract class SodiumRenderSectionManagerProfileMixin {
    @Inject(method = "createRebuildTask", at = @At("HEAD"), remap = false)
    private void sodiumRust$beginTaskPreparation(CallbackInfo ci) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.TASK_PREPARE);
    }

    @Inject(method = "createRebuildTask", at = @At("RETURN"), remap = false)
    private void sodiumRust$endTaskPreparation(CallbackInfo ci) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.TASK_PREPARE);
    }
}
