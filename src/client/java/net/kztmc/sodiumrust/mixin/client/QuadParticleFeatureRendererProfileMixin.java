package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.JavaParticleRenderProfile;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuadParticleFeatureRenderer.class)
public abstract class QuadParticleFeatureRendererProfileMixin {
    @Inject(method = "prepareGroup", at = @At("HEAD"))
    private void sodiumRust$beginPrepareGroup(CallbackInfo ci) {
        JavaParticleRenderProfile.beginPrepare();
    }

    @Inject(method = "prepareGroup", at = @At("RETURN"))
    private void sodiumRust$endPrepareGroup(CallbackInfo ci) {
        JavaParticleRenderProfile.endPrepare();
    }

    @Inject(method = "finishPrepare", at = @At("HEAD"))
    private void sodiumRust$beginFinishPrepare(CallbackInfo ci) {
        JavaParticleRenderProfile.beginFinishPrepare();
    }

    @Inject(method = "finishPrepare", at = @At("RETURN"))
    private void sodiumRust$endFinishPrepare(CallbackInfo ci) {
        JavaParticleRenderProfile.endFinishPrepare();
    }

    @Inject(method = "executeGroup", at = @At("HEAD"))
    private void sodiumRust$beginExecuteGroup(CallbackInfo ci) {
        JavaParticleRenderProfile.beginExecute();
    }

    @Inject(method = "executeGroup", at = @At("RETURN"))
    private void sodiumRust$endExecuteGroup(CallbackInfo ci) {
        JavaParticleRenderProfile.endExecute();
    }
}
