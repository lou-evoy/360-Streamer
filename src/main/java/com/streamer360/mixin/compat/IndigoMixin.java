package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableQuadView;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Fabric's own renderer, which draws the blocks when Sodium is not there. */
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.client.indigo.renderer.render.TerrainAltModelBlockRendererImpl", remap = false)
public abstract class IndigoMixin {
	@Unique
	private boolean s360$shines;

	@Inject(method = "tesselateBlock", at = @At("HEAD"))
	private void s360$look(CallbackInfo info, @Local(argsOnly = true) BlockState state) {
		s360$shines = TerrainMarks.shines(state.getLightEmission());
	}

	@Inject(method = "transform", at = @At("RETURN"))
	private void s360$mark(CallbackInfoReturnable<Boolean> info, @Local(argsOnly = true) MutableQuadView quad) {
		if (!s360$shines || !info.getReturnValueZ()) return;
		for (int i = 0; i < 4; i++) quad.lightmap(i, quad.lightmap(i) | 0xFF);
	}
}
