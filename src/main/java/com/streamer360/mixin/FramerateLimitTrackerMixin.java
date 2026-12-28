package com.streamer360.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import com.streamer360.Streamer360;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The game slows down to 30 and later 10 frames when nobody touches it for a while, and to 10 when its window is
 * minimised. A stream is watched elsewhere, so while one runs neither says that nobody is looking.
 */
@Mixin(FramerateLimitTracker.class)
abstract class FramerateLimitTrackerMixin {
	@Inject(method = "getThrottleReason", at = @At("HEAD"), cancellable = true)
	private void s360$fullSpeedWhileStreaming(CallbackInfoReturnable<FramerateLimitTracker.FramerateThrottleReason> result) {
		if (Minecraft.getInstance().level != null && Streamer360.capture().wanted()) {
			result.setReturnValue(FramerateLimitTracker.FramerateThrottleReason.NONE);
		}
	}
}
