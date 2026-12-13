package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.StagedVertexBufferProfile;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(StagedVertexBuffer.class)
public abstract class StagedVertexBufferMixin {
    @Inject(method = "upload", at = @At("HEAD"))
    private void sodiumRust$beginUpload(CallbackInfo ci) {
        StagedVertexBufferProfile.beginUpload();
    }

    @Inject(method = "upload", at = @At("RETURN"))
    private void sodiumRust$endUpload(CallbackInfo ci) {
        StagedVertexBufferProfile.endUpload();
    }

    @Inject(method = "finishLastVertexBuilder", at = @At("HEAD"))
    private void sodiumRust$beginFinalize(CallbackInfo ci) {
        StagedVertexBufferProfile.beginFinalize();
    }

    @Inject(method = "finishLastVertexBuilder", at = @At("RETURN"))
    private void sodiumRust$endFinalize(CallbackInfo ci) {
        StagedVertexBufferProfile.endFinalize();
    }

    @Inject(method = "uploadDrawsToBuffers", at = @At("HEAD"))
    private void sodiumRust$beginTransfer(CallbackInfo ci) {
        StagedVertexBufferProfile.beginTransfer();
    }

    @Inject(method = "uploadDrawsToBuffers", at = @At("RETURN"))
    private void sodiumRust$endTransfer(CallbackInfo ci) {
        StagedVertexBufferProfile.endTransfer();
    }
}
