package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.capture.Face;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.util.profiling.Profiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Applied after other mods' changes, so that a ray tracer replacing the level render is what the capture calls. */
@Mixin(value = GameRenderer.class, priority = 1500)
public abstract class GameRendererMixin {
	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V"))
	private void s360$capture(GameRenderer renderer, Operation<Void> original) {
		Streamer360.capture().renderLevel(renderer, () -> original.call(renderer));
	}

	/** The hand and the overlays belong to the player's own view. */
	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render3dHud(Lnet/minecraft/client/renderer/state/level/CameraRenderState;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/OptionsRenderState;Z)V"))
	private void s360$skipHud(GameRenderer renderer, CameraRenderState camera, PlayerRenderState player,
			OptionsRenderState options, boolean consistentDepth, Operation<Void> original) {
		if (Capture.face() == null) {
			original.call(renderer, camera, player, options, consistentDepth);
			return;
		}
		Profiler.get().pop();
		RenderSystem.setShaderFog(((GameRendererAccessor) renderer).s360$fogRenderer().getBuffer(FogRenderer.FogMode.NONE));
	}

	@ModifyReturnValue(method = "shouldRenderBlockOutline", at = @At("RETURN"))
	private boolean s360$blockOutline(boolean shown) {
		return shown && (Capture.face() == null || Streamer360.config().blockOutline && Capture.face().index() != Face.SUN);
	}
}
