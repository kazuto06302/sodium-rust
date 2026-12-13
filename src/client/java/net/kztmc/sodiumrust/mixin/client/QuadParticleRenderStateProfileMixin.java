package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.JavaParticleRenderProfile;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.vertex.VertexConsumer;
import net.minecraft.client.particle.SingleQuadParticle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuadParticleRenderState.class)
public abstract class QuadParticleRenderStateProfileMixin {
    @Inject(method = "buildLayer", at = @At("HEAD"))
    private void sodiumRust$beginBuildLayer(SingleQuadParticle.Layer layer, VertexConsumer vertices, CallbackInfo ci) {
        if (net.kztmc.sodiumrust.RustParticleClientRuntime.isJavaRendererBenchmarkActive()) {
            buildLayerStarted = System.nanoTime();
        }
    }

    @Inject(method = "buildLayer", at = @At("RETURN"))
    private void sodiumRust$endBuildLayer(SingleQuadParticle.Layer layer, VertexConsumer vertices, CallbackInfo ci) {
        if (buildLayerStarted != 0L) {
            JavaParticleRenderProfile.recordBuildLayer(System.nanoTime() - buildLayerStarted);
            buildLayerStarted = 0L;
        }
    }

    private long buildLayerStarted;
}
