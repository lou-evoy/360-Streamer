package com.streamer360.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.capture.Look;
import net.minecraft.client.renderer.SkyRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** With the mod's own look the sun's path leans to the south, so that at noon walls are lit and shadows have a length. */
@Mixin(SkyRenderer.class)
public abstract class SkyRendererMixin {
	@Inject(method = "renderSunMoonAndStars", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", ordinal = 1))
	private void s360$lean(CallbackInfo info, @Local(argsOnly = true) PoseStack pose) {
		if (Look.leaning()) pose.rotateDegrees(Axis.ZP, -Look.LEAN);
	}
}
