package com.streamer360.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.impl.CompactChunkVertex", remap = false)
public abstract class SodiumVertexMixin {
	@ModifyReturnValue(method = "encodeLight", at = @At("RETURN"))
	private static int s360$mark(int packed, @Local(argsOnly = true) int light) {
		return (light & TerrainMarks.SHINES) != 0 ? packed | 0xFF : packed;
	}
}
