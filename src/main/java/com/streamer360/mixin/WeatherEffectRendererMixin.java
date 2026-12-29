package com.streamer360.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.streamer360.capture.Capture;
import com.streamer360.capture.Look;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rain and snow fall in front of the look's clouds and mist, so with it they are drawn on their own, see LevelRendererMixin. */
@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererMixin {
	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void s360$later(WeatherRenderState state, RenderPass pass, @Nullable OitStage stage, CallbackInfo info) {
		if (Capture.face() != null && Look.active() && !Look.drawingWeather()) info.cancel();
	}
}
