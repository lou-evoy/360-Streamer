package com.streamer360.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GameRenderer.class)
public interface GameRendererAccessor {
	@Mutable
	@Final
	@Accessor("mainRenderTarget")
	void s360$setMainRenderTarget(RenderTarget target);

	@Invoker("render3dHud")
	void s360$render3dHud(CameraRenderState camera, PlayerRenderState player, OptionsRenderState options, boolean consistentDepth);

	@Accessor("fogRenderer")
	FogRenderer s360$fogRenderer();

	@Accessor("globalSettingsUniform")
	GlobalSettingsUniform s360$globalSettings();
}
