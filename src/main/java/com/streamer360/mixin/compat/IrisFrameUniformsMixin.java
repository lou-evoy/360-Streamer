package com.streamer360.mixin.compat;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.streamer360.capture.Capture;
import com.streamer360.compat.IrisCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris takes another buffer for its values at every level render and points the frame's one descriptor set to it, so on
 * Vulkan all faces of a frame would be drawn with the last one's. Here the buffer stays and is written anew between them.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.buffer.FrameUniforms", remap = false)
public abstract class IrisFrameUniformsMixin {
	@Inject(method = "beginFrame", at = @At("HEAD"), cancellable = true)
	private void s360$sameBuffer(CallbackInfoReturnable<GpuBufferSlice> result) {
		if (Capture.firstRender()) return;
		GpuBufferSlice slice = IrisCompat.rewriteUniforms(this);
		if (slice != null) result.setReturnValue(slice);
	}
}
