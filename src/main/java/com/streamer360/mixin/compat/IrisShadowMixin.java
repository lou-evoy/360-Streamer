package com.streamer360.mixin.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import com.streamer360.capture.Capture;
import com.streamer360.compat.IrisCompat;
import com.streamer360.compat.ShadowReuse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Iris leaves out what throws no shadow into the view being drawn. The other faces need those too. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
public abstract class IrisShadowMixin {
	@Shadow
	private float halfPlaneLength;

	@Inject(method = "createShadowFrustum", at = @At("HEAD"), cancellable = true)
	private void s360$allAround(float multiplier, @Coerce Object holder, CallbackInfoReturnable<Object> result) {
		if (Capture.face() == null) return;
		Object whole = IrisCompat.shadowsAllAround(holder, halfPlaneLength, multiplier);
		if (whole != null) result.setReturnValue(whole);
	}

	@Inject(method = "createShadowModelView", at = @At("RETURN"))
	private static void s360$whereDrawn(float path, float interval, float near, float far,
			CallbackInfoReturnable<PoseStack> result) {
		ShadowReuse.view(result.getReturnValue().last().pose());
	}
}
