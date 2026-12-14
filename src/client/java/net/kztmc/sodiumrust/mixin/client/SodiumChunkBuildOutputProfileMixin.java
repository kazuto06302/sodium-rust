package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput", remap = false)
public abstract class SodiumChunkBuildOutputProfileMixin {
    @Inject(method = "<init>", at = @At("HEAD"), remap = false, require = 0)
    private static void sodiumRust$beginOutputConstruction(CallbackInfo ci) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.OUTPUT_CONSTRUCTION);
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false, require = 0)
    private static void sodiumRust$endOutputConstruction(CallbackInfo ci) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.OUTPUT_CONSTRUCTION);
    }
}
