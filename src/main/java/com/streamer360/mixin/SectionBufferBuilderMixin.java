package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SectionBufferBuilder.class)
public abstract class SectionBufferBuilderMixin {
	/** The light is taken apart and put together in steps of 16 here, which would lose the mark of what shines. */
	@WrapOperation(method = "addQuad(FFFLnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/QuadInstance;getLightCoordsWithEmission(II)I"))
	private int s360$keepMark(QuadInstance quad, int vertex, int emission, Operation<Integer> light) {
		int packed = light.call(quad, vertex, emission);
		return (quad.getLightCoords(vertex) & 0xFF) == 0xFF ? packed | 0xFF : packed;
	}
}
