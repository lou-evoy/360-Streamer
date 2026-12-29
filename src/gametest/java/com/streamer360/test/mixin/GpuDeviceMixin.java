package com.streamer360.test.mixin;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import com.streamer360.test.GpuMemory;
import java.util.function.Supplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = FrontendGpuDevice.class, remap = false)
public abstract class GpuDeviceMixin {
	@Inject(method = "createTexture(Ljava/util/function/Supplier;ILcom/mojang/renderpearl/api/GpuFormat;IIII)Lcom/mojang/renderpearl/api/textures/GpuTexture;", at = @At("RETURN"))
	private void s360$texture(Supplier<String> label, int usage, GpuFormat format, int width, int height, int layers, int mips,
			CallbackInfoReturnable<GpuTexture> info) {
		GpuMemory.made(info.getReturnValue(), label == null ? "" : label.get());
	}

	@Inject(method = "createTexture(Ljava/lang/String;ILcom/mojang/renderpearl/api/GpuFormat;IIII)Lcom/mojang/renderpearl/api/textures/GpuTexture;", at = @At("RETURN"))
	private void s360$texture(String label, int usage, GpuFormat format, int width, int height, int layers, int mips,
			CallbackInfoReturnable<GpuTexture> info) {
		GpuMemory.made(info.getReturnValue(), label == null ? "" : label);
	}

	@Inject(method = "createBuffer(Ljava/util/function/Supplier;IJ)Lcom/mojang/renderpearl/api/buffers/GpuBuffer;", at = @At("RETURN"))
	private void s360$buffer(Supplier<String> label, int usage, long size, CallbackInfoReturnable<GpuBuffer> info) {
		GpuMemory.made(info.getReturnValue());
	}
}
