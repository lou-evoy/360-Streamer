package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.platform.FramerateLimitTracker;
import com.streamer360.Streamer360;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The game slows down to 30 and later 10 frames when nobody touches it for a while, and to 10 when its window is
 * minimised; Radiante slows it to 15 whenever another window is in front. A stream is watched elsewhere, so while one runs
 * none of that says that nobody is looking. Applied after Radiante's change, to have the last word.
 */
@Mixin(value = FramerateLimitTracker.class, priority = 1500)
abstract class FramerateLimitTrackerMixin {
	@Shadow
	private int framerateLimit;

	@Inject(method = "getThrottleReason", at = @At("HEAD"), cancellable = true)
	private void s360$fullSpeedWhileStreaming(CallbackInfoReturnable<FramerateLimitTracker.FramerateThrottleReason> result) {
		if (Minecraft.getInstance().level != null && Streamer360.capture().wanted()) {
			result.setReturnValue(FramerateLimitTracker.FramerateThrottleReason.NONE);
		}
	}

	@ModifyReturnValue(method = "getFramerateLimit", at = @At("RETURN"))
	private int s360$fullSpeedInBackground(int limit) {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.level != null && Streamer360.capture().wanted() ? Math.max(limit, framerateLimit) : limit;
	}
}
