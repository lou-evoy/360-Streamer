package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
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
	@Unique
	private int s360$sides;
	@Unique
	private int s360$top;

	@Inject(method = "tesselate", at = @At("HEAD"))
	private void s360$look(CallbackInfo info, @Local(argsOnly = true) FluidState state) {
		s360$shines = TerrainMarks.shines(state.createLegacyBlock().getLightEmission());
		s360$sides = s360$top = TerrainMarks.flowing(state);
	}

	@WrapOperation(method = "tesselate", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/level/material/FluidState;getFlow(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 s360$depth(FluidState state, BlockGetter level, BlockPos pos, Operation<Vec3> original) {
		Vec3 flow = original.call(state, level, pos);
		s360$top = TerrainMarks.corners(level, pos, state, flow);
		return flow;
	}

	/** The corners' marks go in the bits of the light that are not used; SectionBufferBuilderMixin takes them out again. */
	@ModifyVariable(method = "addFace", at = @At("HEAD"), argsOnly = true, ordinal = 2)
	private int s360$mark(int light, @Local(argsOnly = true) Direction face) {
		int corners = face == Direction.UP ? s360$top : s360$sides;
		return (s360$shines ? light | 0xFF : light) | (corners & 0xFF) << 8 | (corners & 0xFF00) << 16;
	}
}
