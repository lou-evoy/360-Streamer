package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer", remap = false)
public abstract class SodiumFluidMixin {
	@Unique
	private boolean s360$shines;

	@Inject(method = "render", at = @At("HEAD"))
	private void s360$look(CallbackInfo info, @Local(argsOnly = true) FluidState state) {
		s360$shines = TerrainMarks.shines(state.createLegacyBlock().getLightEmission());
	}

	@ModifyExpressionValue(method = "writeQuad", at = @At(value = "FIELD",
		target = "Lnet/caffeinemc/mods/sodium/client/model/light/data/QuadLightData;lm:[I"))
	private int[] s360$mark(int[] light) {
		if (s360$shines) {
			for (int i = 0; i < light.length; i++) light[i] |= TerrainMarks.SHINES; // Worked out anew for each quad.
		}
		return light;
	}
}
