package net.kztmc.sodiumrust.mixin.client;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import net.kztmc.sodiumrust.particle.StagedVertexBufferProfile;
import net.minecraft.client.renderer.StagedVertexBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(targets = "net.minecraft.client.renderer.StagedVertexBuffer")
public abstract class StagedVertexBufferUploadProfileMixin {
    @Inject(method = "uploadDrawsToBuffers", at = @At("HEAD"))
    private void sodiumRust$beginUploadDraws(
            GpuDevice device, List<StagedVertexBuffer.Draw> draws,
            GpuBuffer vertexGpuBuffer, GpuBuffer indexGpuBuffer,
            int vertexBufferSize, int indexBufferSize, CallbackInfo ci) {
        StagedVertexBufferProfile.beginUploadDraws();
    }

    @Inject(method = "uploadDrawsToBuffers", at = @At("RETURN"))
    private void sodiumRust$endUploadDraws(
            GpuDevice device, List<StagedVertexBuffer.Draw> draws,
            GpuBuffer vertexGpuBuffer, GpuBuffer indexGpuBuffer,
            int vertexBufferSize, int indexBufferSize, CallbackInfo ci) {
        StagedVertexBufferProfile.endUploadDraws();
    }
}
