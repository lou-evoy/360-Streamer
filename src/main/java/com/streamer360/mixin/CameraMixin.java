package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.compat.IrisCompat;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Camera.class)
public abstract class CameraMixin {
	/** While capturing, what is behind the player is seen too. */
	@ModifyReturnValue(method = "createCullFrustum", at = @At("RETURN"))
	private Frustum s360$seeAllAround(Frustum frustum) {
		Capture.setPlayerFrustum(frustum);
		if (!Streamer360.capture().wanted()) return frustum;
		Frustum all = new Frustum(new Matrix4f(), new Matrix4f().scaling(1.0E-5F));
		all.prepare(frustum.getCamX(), frustum.getCamY(), frustum.getCamZ());
		return all;
	}

	/** Without a shader pack Iris asks this to leave out the sky under water, and with it the clearing of its picture. */
	@ModifyReturnValue(method = "getFogType", at = @At("RETURN"))
	private FogType s360$skyUnderWater(FogType type) {
		return type == FogType.WATER && Capture.face() != null && !IrisCompat.shadersInUse() ? FogType.NONE : type;
	}
}
