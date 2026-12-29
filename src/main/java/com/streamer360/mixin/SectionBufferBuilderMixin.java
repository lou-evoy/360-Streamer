package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(SectionBufferBuilder.class)
public abstract class SectionBufferBuilderMixin {
	@Unique
	private int s360$kind;

	/** The light is taken apart and put together in steps of 16 here, which would lose the marks. */
	@WrapOperation(method = "addQuad(FFFLnet/minecraft/client/resources/model/geometry/BakedQuad;Lcom/mojang/blaze3d/vertex/QuadInstance;)V",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/QuadInstance;getLightCoordsWithEmission(II)I"))
	private int s360$keepMark(QuadInstance quad, int vertex, int emission, Operation<Integer> light) {
		int packed = light.call(quad, vertex, emission);
		int marked = quad.getLightCoords(vertex) & 0xFF;
		s360$kind = marked != 0xFF && (marked & 1) == 1 ? 3 : 0;
		return marked == 0xFF ? packed | 0xFF : packed;
	}

	/** A fluid's light has whole levels, so the lower half of each corner's byte is free for what FluidRendererMixin marked. */
	@WrapOperation(method = "addFluidQuad", at = @At(value = "INVOKE",
		target = "Lcom/mojang/blaze3d/vertex/SectionBufferBuilder;addQuad(Lnet/minecraft/client/resources/model/geometry/BakedQuad;FFFIIJ)V"))
	private void s360$markFluid(SectionBufferBuilder builder, BakedQuad quad, float x, float y, float z, int color, int brightness,
			long lights, Operation<Void> add, float ax, float ay, float az, BakedQuad same, int tint, int shade, int light) {
		int corners = light >>> 8 & 0xFF | light >>> 16 & 0xFF00;
		if (corners != 0) {
			s360$kind = 1;
			for (int i = 0; i < 4; i++) lights |= (long) (corners >>> 4 * i & 15) << 16 * i;
		} else if ((light & 0xFF) == 0xFF) {
			s360$kind = 2;
		}
		add.call(builder, quad, x, y, z, color, brightness, lights);
		s360$kind = 0;
	}

	/** The place takes three bytes of four. */
	@ModifyArg(method = "addQuad(Lnet/minecraft/client/resources/model/geometry/BakedQuad;FFFIIJ)V", at = @At(value = "INVOKE",
		target = "Lorg/lwjgl/system/MemoryUtil;memPutInt(JI)V", ordinal = 0), index = 1)
	private int s360$storeKind(int place) {
		return place | s360$kind << 24;
	}
}
