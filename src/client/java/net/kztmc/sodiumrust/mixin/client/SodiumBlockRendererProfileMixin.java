package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
public abstract class SodiumBlockRendererProfileMixin {
    @Inject(method = "renderModel", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginBlockModel(CallbackInfo ci) {
        BlockRenderProfiler.beginAccumulated(BlockRenderProfiler.Stage.BLOCK_MODEL);
    }

    @Inject(method = "renderModel", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endBlockModel(CallbackInfo ci) {
        BlockRenderProfiler.endAccumulated(BlockRenderProfiler.Stage.BLOCK_MODEL);
    }
    @Inject(method = "processQuad", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginProcessQuad(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.PROCESS_QUAD);
    }

    @Inject(method = "processQuad", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endProcessQuad(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.PROCESS_QUAD);
    }

    @Inject(method = "tintQuad", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginTintQuad(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.TINT_QUAD);
    }

    @Inject(method = "tintQuad", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endTintQuad(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.TINT_QUAD);
    }

    @Inject(method = "bufferQuad", at = @At("HEAD"), remap = false, require = 0)
    private void sodiumRust$beginBufferQuad(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.BUFFER_QUAD);
    }

    @Inject(method = "bufferQuad", at = @At("RETURN"), remap = false, require = 0)
    private void sodiumRust$endBufferQuad(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.BUFFER_QUAD);
    }

    @Inject(
            method = "tintQuad",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/model/color/ColorProvider;getColors(Lnet/caffeinemc/mods/sodium/client/world/LevelSlice;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos$MutableBlockPos;Ljava/lang/Object;Lnet/caffeinemc/mods/sodium/client/model/quad/ModelQuadView;[IZ)V",
                    shift = At.Shift.BEFORE
            ),
            remap = false,
            require = 0
    )
    private void sodiumRust$beginColorProviderGet(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.COLOR_PROVIDER_GET);
    }

    @Inject(
            method = "tintQuad",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/model/color/ColorProvider;getColors(Lnet/caffeinemc/mods/sodium/client/world/LevelSlice;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos$MutableBlockPos;Ljava/lang/Object;Lnet/caffeinemc/mods/sodium/client/model/quad/ModelQuadView;[IZ)V",
                    shift = At.Shift.AFTER
            ),
            remap = false,
            require = 0
    )
    private void sodiumRust$endColorProviderGet(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.COLOR_PROVIDER_GET);
    }

    @Inject(
            method = "tintQuad",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/api/util/ColorMixer;mulComponentWise(II)I",
                    ordinal = 0,
                    shift = At.Shift.BEFORE
            ),
            remap = false,
            require = 0
    )
    private void sodiumRust$beginColorVertexMultiply(CallbackInfo ci) {
        BlockRenderProfiler.beginSampledAccumulated(BlockRenderProfiler.Stage.COLOR_VERTEX_MULTIPLY);
    }

    @Inject(
            method = "tintQuad",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/api/util/ColorMixer;mulComponentWise(II)I",
                    ordinal = 3,
                    shift = At.Shift.AFTER
            ),
            remap = false,
            require = 0
    )
    private void sodiumRust$endColorVertexMultiply(CallbackInfo ci) {
        BlockRenderProfiler.endSampledAccumulated(BlockRenderProfiler.Stage.COLOR_VERTEX_MULTIPLY);
    }

}
