package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.streamer360.capture.Look;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Sodium leaves out sides of blocks that face away from the camera. Those that face the sun throw the shadows. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer", remap = false)
public abstract class SodiumFacingMixin {
	@Shadow
	@Final
	private static int MODEL_POS_X;
	@Shadow
	@Final
	private static int MODEL_POS_Y;
	@Shadow
	@Final
	private static int MODEL_NEG_X;
	@Shadow
	@Final
	private static int MODEL_POS_Z;

	@ModifyReturnValue(method = "getVisibleFaces", at = @At("RETURN"))
	private static int s360$facingTheSun(int faces) {
		Vector3f light = Look.light();
		return light == null ? faces : faces | 1 << MODEL_POS_Y | 1 << (light.x > 0 ? MODEL_POS_X : MODEL_NEG_X) | 1 << MODEL_POS_Z;
	}
}
