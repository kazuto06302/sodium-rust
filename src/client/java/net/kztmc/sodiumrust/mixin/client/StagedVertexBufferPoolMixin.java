package net.kztmc.sodiumrust.mixin.client;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import net.kztmc.sodiumrust.particle.StagedVertexBufferProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.client.renderer.StagedVertexBuffer$GpuBufferPool")
public abstract class StagedVertexBufferPoolMixin {
    @Inject(method = "acquire", at = @At("HEAD"))
    private void sodiumRust$recordAcquireRequest(GpuDevice device, int minSize, CallbackInfoReturnable<GpuBuffer> cir) {
        StagedVertexBufferProfile.recordAcquireRequest(minSize);
        StagedVertexBufferProfile.beginPoolAcquire();
    }

    @Inject(method = "acquire", at = @At("RETURN"))
    private void sodiumRust$finishAcquireTiming(GpuDevice device, int minSize, CallbackInfoReturnable<GpuBuffer> cir) {
        StagedVertexBufferProfile.endPoolAcquire();
    }

    @Inject(method = "acquire", at = @At("RETURN"))
    private void sodiumRust$recordAcquiredBuffer(GpuDevice device, int minSize, CallbackInfoReturnable<GpuBuffer> cir) {
        GpuBuffer buffer = cir.getReturnValue();
        if (buffer != null) StagedVertexBufferProfile.recordAcquiredBuffer(buffer.size());
    }

    @Inject(method = "takeBestAvailable", at = @At("RETURN"))
    private void sodiumRust$recordReuse(int minSize, int maxSize, CallbackInfoReturnable<GpuBuffer> cir) {
        StagedVertexBufferProfile.recordReuse(cir.getReturnValue() != null);
    }
}
