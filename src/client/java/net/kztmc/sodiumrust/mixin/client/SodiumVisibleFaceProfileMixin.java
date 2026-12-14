package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer", remap = false)
public abstract class SodiumVisibleFaceProfileMixin {
    @Inject(method = "getVisibleFaces", at = @At("HEAD"), remap = false, require = 0)
    private static void sodiumRust$beginVisibleFaceCalc(CallbackInfoReturnable<Integer> cir) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.VISIBLE_FACE_CALC);
    }

    @Inject(method = "getVisibleFaces", at = @At("RETURN"), remap = false, require = 0)
    private static void sodiumRust$endVisibleFaceCalc(CallbackInfoReturnable<Integer> cir) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.VISIBLE_FACE_CALC);
    }
}
