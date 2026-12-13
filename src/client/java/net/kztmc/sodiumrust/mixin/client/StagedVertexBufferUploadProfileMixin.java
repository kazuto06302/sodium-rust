package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.StagedVertexBufferProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.client.renderer.StagedVertexBuffer")
public abstract class StagedVertexBufferUploadProfileMixin {
    @Inject(method = "uploadDrawsToBuffers", at = @At("HEAD"))
    private void sodiumRust$beginUploadDraws(CallbackInfo ci) {
        StagedVertexBufferProfile.beginUploadDraws();
    }

    @Inject(method = "uploadDrawsToBuffers", at = @At("RETURN"))
    private void sodiumRust$endUploadDraws(CallbackInfo ci) {
        StagedVertexBufferProfile.endUploadDraws();
    }
}
