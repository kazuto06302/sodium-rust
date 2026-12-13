package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.JavaParticleRenderProfile;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import net.minecraft.client.renderer.oit.OitStage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(QuadParticleFeatureRenderer.class)
public abstract class QuadParticleFeatureRendererProfileMixin {
    @Inject(method = "prepareGroup", at = @At("HEAD"))
    private void sodiumRust$beginPrepareGroup(
            FeatureFrameContext context,
            List<QuadParticleFeatureRenderer.Submit> submits,
            boolean strictlyOrdered,
            CallbackInfo ci
    ) {
        JavaParticleRenderProfile.beginPrepare();
    }

    @Inject(method = "prepareGroup", at = @At("RETURN"))
    private void sodiumRust$endPrepareGroup(
            FeatureFrameContext context,
            List<QuadParticleFeatureRenderer.Submit> submits,
            boolean strictlyOrdered,
            CallbackInfo ci
    ) {
        JavaParticleRenderProfile.endPrepare();
    }

    @Inject(method = "finishPrepare", at = @At("HEAD"))
    private void sodiumRust$beginFinishPrepare(FeatureFrameContext context, CallbackInfo ci) {
        JavaParticleRenderProfile.beginFinishPrepare();
    }

    @Inject(method = "finishPrepare", at = @At("RETURN"))
    private void sodiumRust$endFinishPrepare(FeatureFrameContext context, CallbackInfo ci) {
        JavaParticleRenderProfile.endFinishPrepare();
    }

    @Inject(method = "executeGroup", at = @At("HEAD"))
    private void sodiumRust$beginExecuteGroup(
            FeatureFrameContext context,
            OitStage stage,
            RenderPass renderPass,
            int groupIndex,
            List<QuadParticleFeatureRenderer.Submit> submits,
            boolean strictlyOrdered,
            CallbackInfo ci
    ) {
        JavaParticleRenderProfile.beginExecute();
    }

    @Inject(method = "executeGroup", at = @At("RETURN"))
    private void sodiumRust$endExecuteGroup(
            FeatureFrameContext context,
            OitStage stage,
            RenderPass renderPass,
            int groupIndex,
            List<QuadParticleFeatureRenderer.Submit> submits,
            boolean strictlyOrdered,
            CallbackInfo ci
    ) {
        JavaParticleRenderProfile.endExecute();
    }
}
