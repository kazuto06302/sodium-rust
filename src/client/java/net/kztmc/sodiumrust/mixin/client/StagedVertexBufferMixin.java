package net.kztmc.sodiumrust.mixin.client;

import net.kztmc.sodiumrust.particle.StagedVertexBufferProfile;
import net.kztmc.sodiumrust.particle.RustParticleRenderer;
import net.minecraft.client.renderer.StagedVertexBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.nio.ByteBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StagedVertexBuffer.class)
public abstract class StagedVertexBufferMixin {
    @Inject(method = "upload", at = @At("HEAD"))
    private void sodiumRust$beginUpload(CallbackInfo ci) {
        if (RustParticleRenderer.isProfileTarget((StagedVertexBuffer) (Object) this)) {
            StagedVertexBufferProfile.beginUpload();
        }
    }

    @Inject(method = "upload", at = @At("RETURN"))
    private void sodiumRust$endUpload(CallbackInfo ci) {
        if (RustParticleRenderer.isProfileTarget((StagedVertexBuffer) (Object) this)) {
            StagedVertexBufferProfile.endUpload();
        }
    }

    @Inject(method = "finishLastVertexBuilder", at = @At("HEAD"))
    private void sodiumRust$beginFinalize(CallbackInfo ci) {
        if (RustParticleRenderer.isProfileTarget((StagedVertexBuffer) (Object) this)) {
            StagedVertexBufferProfile.beginFinalize();
        }
    }

    @Inject(method = "finishLastVertexBuilder", at = @At("RETURN"))
    private void sodiumRust$endFinalize(CallbackInfo ci) {
        if (RustParticleRenderer.isProfileTarget((StagedVertexBuffer) (Object) this)) {
            StagedVertexBufferProfile.endFinalize();
        }
    }

    @Inject(method = "uploadDrawsToBuffers", at = @At("HEAD"))
    private void sodiumRust$beginTransfer(CallbackInfo ci) {
        if (RustParticleRenderer.isProfileTarget((StagedVertexBuffer) (Object) this)) {
            StagedVertexBufferProfile.beginTransfer();
        }
    }

    @Inject(method = "uploadDrawsToBuffers", at = @At("RETURN"))
    private void sodiumRust$endTransfer(CallbackInfo ci) {
        if (RustParticleRenderer.isProfileTarget((StagedVertexBuffer) (Object) this)) {
            StagedVertexBufferProfile.endTransfer();
        }
    }

    @org.spongepowered.asm.mixin.injection.Redirect(
            method = "uploadDrawsToBuffers",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuDevice;createCommandEncoder()Lcom/mojang/renderpearl/api/commands/CommandEncoder;")
    )
    private CommandEncoder sodiumRust$timeEncoderCreate(GpuDevice device) {
        StagedVertexBufferProfile.beginEncoderCreate();
        CommandEncoder encoder = device.createCommandEncoder();
        StagedVertexBufferProfile.endEncoderCreate();
        return encoder;
    }

    @org.spongepowered.asm.mixin.injection.Redirect(
            method = "uploadDrawsToBuffers",
            at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;map(ZZ)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice$MappedView;")
    )
    private GpuBufferSlice.MappedView sodiumRust$timeStagingMap(GpuBufferSlice slice, boolean read, boolean write) {
        StagedVertexBufferProfile.beginMap();
        GpuBufferSlice.MappedView view = slice.map(read, write);
        StagedVertexBufferProfile.endMap();
        return view;
    }

    @org.spongepowered.asm.mixin.injection.Redirect(
            method = "uploadDrawsToBuffers",
            at = @At(value = "INVOKE", target = "Ljava/nio/ByteBuffer;put(Ljava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;")
    )
    private ByteBuffer sodiumRust$timeVertexStagingCopy(ByteBuffer destination, ByteBuffer source) {
        int bytes = source.remaining();
        StagedVertexBufferProfile.beginVertexStagingCopy();
        ByteBuffer result = destination.put(source);
        StagedVertexBufferProfile.endVertexStagingCopy(bytes);
        return result;
    }

    @org.spongepowered.asm.mixin.injection.Redirect(
            method = "uploadDrawsToBuffers",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/MeshData$SortState;writeSortedIndexBuffer(Ljava/nio/ByteBuffer;Lcom/mojang/blaze3d/vertex/VertexSorting;)V")
    )
    private void sodiumRust$timeSortedIndexWrite(MeshData.SortState state, ByteBuffer buffer, VertexSorting sorting) {
        StagedVertexBufferProfile.beginSortIndex();
        state.writeSortedIndexBuffer(buffer, sorting);
        StagedVertexBufferProfile.endSortIndex();
    }
}
