package com.streamer360.mixin.compat;

import com.streamer360.capture.Capture;
import com.streamer360.capture.StageTimes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Times the parts of a level render with a shader pack; only with -Ds360.timing=true. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class IrisStagesMixin {
	@Inject(method = "beginLevelRendering", at = @At("RETURN"))
	private void s360$begun(CallbackInfo info) {
		stage("begin");
	}

	@Inject(method = "renderShadows", at = @At("RETURN"))
	private void s360$shadows(CallbackInfo info) {
		stage("shadows");
	}

	@Inject(method = "beginHand", at = @At("HEAD"))
	private void s360$solid(CallbackInfo info) {
		stage("solid");
	}

	@Inject(method = "beginTranslucents", at = @At("RETURN"))
	private void s360$deferred(CallbackInfo info) {
		stage("deferred");
	}

	@Inject(method = "finalizeLevelRendering", at = @At("HEAD"))
	private void s360$translucent(CallbackInfo info) {
		stage("translucent");
	}

	@Inject(method = "finalizeLevelRendering", at = @At("RETURN"))
	private void s360$composite(CallbackInfo info) {
		stage("final");
	}

	private static void stage(String name) {
		if (Capture.face() != null) StageTimes.mark(name);
	}
}
