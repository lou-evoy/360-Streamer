package com.streamer360.mixin.compat;

import com.streamer360.capture.Capture;
import com.streamer360.capture.Face;
import java.util.function.Supplier;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Where the camera looked before is asked of the same face a frame ago, not of the face drawn before. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.MatrixUniforms$Previous", remap = false)
public abstract class IrisPreviousMatrixMixin {
	@Shadow
	@Final
	private Supplier<Matrix4fc> parent;

	@Unique
	private final Matrix4f[] s360$previous = new Matrix4f[6];

	@Inject(method = "get()Lorg/joml/Matrix4fc;", at = @At("HEAD"), cancellable = true)
	private void s360$ofThisFace(CallbackInfoReturnable<Matrix4fc> result) {
		Face face = Capture.face();
		if (face == null) return;
		Matrix4f now = new Matrix4f(parent.get());
		Matrix4f before = s360$previous[face.index()];
		s360$previous[face.index()] = now;
		result.setReturnValue(before == null ? now : before);
	}
}
