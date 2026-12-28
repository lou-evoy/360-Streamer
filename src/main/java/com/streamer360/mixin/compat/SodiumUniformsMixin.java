package com.streamer360.mixin.compat;

import com.streamer360.capture.Capture;
import com.streamer360.capture.Face;
import com.streamer360.compat.IrisCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sodium tells its shaders where the camera looks once a frame; each face looks elsewhere. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager", remap = false)
public abstract class SodiumUniformsMixin {
	@Shadow
	private boolean hasUpdatedThisFrame;

	@Unique
	private Face s360$last;

	@Inject(method = "update", at = @At("HEAD"))
	private void s360$lookAgain(CallbackInfo info) {
		Face face = Capture.face();
		if (face == s360$last || IrisCompat.drawingShadows()) return;
		s360$last = face;
		hasUpdatedThisFrame = false;
	}
}
