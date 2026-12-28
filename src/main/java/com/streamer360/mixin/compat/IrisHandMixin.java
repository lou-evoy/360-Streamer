package com.streamer360.mixin.compat;

import com.streamer360.capture.Capture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The hand belongs to the player's own view. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
public abstract class IrisHandMixin {
	@Inject(method = "canRender", at = @At("HEAD"), cancellable = true)
	private void s360$notInFaces(CallbackInfoReturnable<Boolean> result) {
		if (Capture.face() != null) result.setReturnValue(false);
	}
}
