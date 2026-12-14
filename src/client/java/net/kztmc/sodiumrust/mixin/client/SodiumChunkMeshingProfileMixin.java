package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.block.BlockRenderProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask", remap = false)
public abstract class SodiumChunkMeshingProfileMixin {
    private static final String PROFILER_PUSH =
            "Lnet/minecraft/util/profiling/ProfilerFiller;push(Ljava/lang/String;)V";
    private static final String PROFILER_POP_PUSH =
            "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V";
    private static final String PROFILER_POP =
            "Lnet/minecraft/util/profiling/ProfilerFiller;pop()V";

    @Inject(method = "execute", at = @At("HEAD"), remap = false)
    private void sodiumRust$beginMeshExecution(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.MESH_EXECUTE);
    }

    @Inject(method = "execute", at = @At("RETURN"), remap = false)
    private void sodiumRust$endMeshExecution(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.MESH_EXECUTE);
    }

    // Sodium's own profiler section boundaries are used as phase markers.
    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_PUSH, shift = At.Shift.AFTER, ordinal = 0), require = 0)
    private void sodiumRust$beginBlockRender(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.BLOCK_RENDER);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP_PUSH, ordinal = 0), require = 0)
    private void sodiumRust$endBlockRender(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.BLOCK_RENDER);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP_PUSH, shift = At.Shift.AFTER, ordinal = 0), require = 0)
    private void sodiumRust$beginMeshAppenders(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.MESH_APPENDERS);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP_PUSH, ordinal = 1), require = 0)
    private void sodiumRust$endMeshAppenders(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.MESH_APPENDERS);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP_PUSH, shift = At.Shift.AFTER, ordinal = 1), require = 0)
    private void sodiumRust$beginTranslucencySorting(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.TRANSLUCENCY_SORTING);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP_PUSH, ordinal = 2), require = 0)
    private void sodiumRust$endTranslucencySortingAtNextPhase(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.TRANSLUCENCY_SORTING);
    }

    // Cancellation can return from the sorting phase before the next popPush.
    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP, ordinal = 0), require = 0)
    private void sodiumRust$endTranslucencySortingOnCancellation(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.TRANSLUCENCY_SORTING);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP_PUSH, shift = At.Shift.AFTER, ordinal = 2), require = 0)
    private void sodiumRust$beginMeshFinalize(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.begin(BlockRenderProfiler.Stage.MESH_FINALIZE);
    }

    @Inject(method = "execute", at = @At(value = "INVOKE", target = PROFILER_POP, ordinal = 1), require = 0)
    private void sodiumRust$endMeshFinalize(CallbackInfoReturnable<?> cir) {
        BlockRenderProfiler.end(BlockRenderProfiler.Stage.MESH_FINALIZE);
    }
}
