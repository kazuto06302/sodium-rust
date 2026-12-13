package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.JavaParticleRenderProfile;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleEngine.class)
public abstract class ParticleEngineProfileMixin {
    @Inject(method = "extract", at = @At("HEAD"))
    private void sodiumRust$beginParticleExtract(CallbackInfo ci) {
        JavaParticleRenderProfile.beginExtract();
    }

    @Inject(method = "extract", at = @At("RETURN"))
    private void sodiumRust$endParticleExtract(CallbackInfo ci) {
        JavaParticleRenderProfile.endExtract();
    }
}
