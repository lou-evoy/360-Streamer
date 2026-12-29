package com.streamer360.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelBlockRenderer.class)
public abstract class ModelBlockRendererMixin {
	@Shadow
	@Final
	private QuadInstance quadInstance;

	@Inject(method = "putQuadWithTint", at = @At("HEAD"))
	private void s360$mark(CallbackInfo info, @Local(argsOnly = true) BlockState state) {
		boolean shines = TerrainMarks.shines(state.getLightEmission());
		boolean plant = TerrainMarks.plant(state);
		for (int i = 0; i < 4; i++) quadInstance.setLightCoords(i, TerrainMarks.light(quadInstance.getLightCoords(i), shines, plant));
	}
}
