package com.streamer360.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FluidRenderer.class)
public abstract class FluidRendererMixin {
	@Unique
	private boolean s360$shines;

	@Inject(method = "tesselate", at = @At("HEAD"))
	private void s360$look(CallbackInfo info, @Local(argsOnly = true) FluidState state) {
		s360$shines = TerrainMarks.shines(state.createLegacyBlock().getLightEmission());
	}

	@ModifyVariable(method = "addFace", at = @At("HEAD"), argsOnly = true, ordinal = 2)
	private int s360$mark(int light) {
		return s360$shines ? light | 0xFF : light;
	}
}
