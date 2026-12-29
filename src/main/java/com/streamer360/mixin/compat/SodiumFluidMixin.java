package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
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
	private int s360$mark;
	@Unique
	private int s360$sides;
	@Unique
	private int s360$corners;

	@Inject(method = "render", at = @At("HEAD"))
	private void s360$look(CallbackInfo info, @Local(argsOnly = true) FluidState state) {
		s360$mark = TerrainMarks.shines(state.createLegacyBlock().getLightEmission()) ? TerrainMarks.SHINES | TerrainMarks.LAVA : 0;
		s360$sides = s360$corners = TerrainMarks.flowing(state);
	}

	/** Asked for only where the top is drawn, right before it. */
	@WrapOperation(method = "render", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/material/FluidState;getFlow(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 s360$depth(FluidState state, BlockGetter level, BlockPos pos, Operation<Vec3> original) {
		Vec3 flow = original.call(state, level, pos);
		int corners = TerrainMarks.corners(level, pos, state, flow);
		// A flat top begins at its north-east corner here.
		s360$corners = corners >>> 12 | (corners & 0xFFF) << 4;
		return flow;
	}

	/** After the top come the bottom and the sides. */
	@Inject(method = "render", at = {
		@At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/FluidModel;stillMaterial()Lnet/minecraft/client/resources/model/sprite/Material$Baked;", ordinal = 1),
		@At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/FluidModel;flowingMaterial()Lnet/minecraft/client/resources/model/sprite/Material$Baked;", ordinal = 1)})
	private void s360$pastTop(CallbackInfo info) {
		s360$corners = s360$sides;
	}

	@ModifyExpressionValue(method = "writeQuad", at = @At(value = "FIELD",
		target = "Lnet/caffeinemc/mods/sodium/client/model/light/data/QuadLightData;lm:[I"))
	private int[] s360$mark(int[] light) {
		// Worked out anew for each quad.
		for (int i = 0; i < light.length; i++) light[i] |= s360$mark | (s360$corners >>> 4 * i & 15) << TerrainMarks.WATER_SHIFT;
		return light;
	}
}
