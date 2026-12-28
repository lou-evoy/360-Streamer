package com.streamer360.mixin.compat;

import com.streamer360.capture.Capture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The hand over a view put together from the faces is drawn by the game itself, which Iris otherwise prevents. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.Iris", remap = false)
public abstract class IrisMixin {
	@Inject(method = "isPackInUseQuick", at = @At("HEAD"), cancellable = true)
	private static void s360$plainHand(CallbackInfoReturnable<Boolean> result) {
		if (Capture.drawingHand()) result.setReturnValue(false);
	}
}
