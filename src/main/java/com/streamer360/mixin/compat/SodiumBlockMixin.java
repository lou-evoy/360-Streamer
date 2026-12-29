package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
public abstract class SodiumBlockMixin {
	@Unique
	private int s360$mark;

	@Inject(method = "renderModel", at = @At("HEAD"))
	private void s360$look(CallbackInfo info, @Local(argsOnly = true) BlockState state) {
		s360$mark = TerrainMarks.shines(state.getLightEmission()) ? TerrainMarks.SHINES : TerrainMarks.plant(state) ? TerrainMarks.PLANT : 0;
	}

	@ModifyExpressionValue(method = "bufferQuad", at = @At(value = "INVOKE",
		target = "Lnet/caffeinemc/mods/sodium/client/render/model/MutableQuadViewImpl;sodium$getLight(I)I"))
	private int s360$mark(int light) {
		return light | s360$mark;
	}
}
