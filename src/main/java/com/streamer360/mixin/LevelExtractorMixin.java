package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.streamer360.capture.Capture;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelExtractor.class)
public abstract class LevelExtractorMixin {
	/** Whether the head is in a block is asked of the player's own view: the all-around one has no near plane. */
	@WrapOperation(method = "getViewBlockingState", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/culling/Frustum;getNearPlaneBounds()Lnet/minecraft/world/phys/AABB;"))
	private static AABB s360$playerNearPlane(Frustum frustum, Operation<AABB> original) {
		Frustum player = Capture.playerFrustum();
		return original.call(player == null ? frustum : player);
	}
}
