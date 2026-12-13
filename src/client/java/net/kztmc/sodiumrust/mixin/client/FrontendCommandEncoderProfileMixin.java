package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.StagedVertexBufferProfile;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

@Mixin(targets = "com.mojang.renderpearl.frontend.FrontendCommandEncoder")
public abstract class FrontendCommandEncoderProfileMixin {
    @Inject(method = "writeToBuffer", at = @At("HEAD"))
    private void sodiumRust$beginWriteToBuffer(GpuBufferSlice destination, ByteBuffer data, CallbackInfo ci) {
        StagedVertexBufferProfile.beginWriteToBuffer();
    }

    @Inject(method = "writeToBuffer", at = @At("RETURN"))
    private void sodiumRust$endWriteToBuffer(GpuBufferSlice destination, ByteBuffer data, CallbackInfo ci) {
        StagedVertexBufferProfile.endWriteToBuffer();
    }

    @Inject(method = "copyToBuffer", at = @At("HEAD"))
    private void sodiumRust$beginCopyToBuffer(GpuBufferSlice source, GpuBufferSlice target, CallbackInfo ci) {
        StagedVertexBufferProfile.beginCopyToBuffer();
    }

    @Inject(method = "copyToBuffer", at = @At("RETURN"))
    private void sodiumRust$endCopyToBuffer(GpuBufferSlice source, GpuBufferSlice target, CallbackInfo ci) {
        StagedVertexBufferProfile.endCopyToBuffer();
    }

    @Inject(method = "submit", at = @At("HEAD"))
    private void sodiumRust$beginEncoderSubmit(CallbackInfo ci) {
        StagedVertexBufferProfile.beginEncoderSubmit();
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private void sodiumRust$endEncoderSubmit(CallbackInfo ci) {
        StagedVertexBufferProfile.endEncoderSubmit();
    }
}
