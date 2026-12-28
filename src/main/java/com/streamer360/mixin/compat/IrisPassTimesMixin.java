package com.streamer360.mixin.compat;

import com.streamer360.capture.Capture;
import com.streamer360.capture.StageTimes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times each of a shader pack's full-screen passes; only with -Ds360.timing=true. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.programs.CompositeProgram", remap = false)
public abstract class IrisPassTimesMixin {
	@Shadow
	@Final
	private String name;

	@Inject(method = "draw", at = @At("HEAD"))
	private void s360$before(CallbackInfo info) {
		if (Capture.face() != null) StageTimes.mark("between");
	}

	@Inject(method = "draw", at = @At("RETURN"))
	private void s360$after(CallbackInfo info) {
		if (Capture.face() != null) StageTimes.mark(name);
	}
}
