package com.streamer360.mixin;

import com.streamer360.capture.Look;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
	/** The terrain's shaders, the game's and Sodium's, learn from this that the mod's look is on. */
	@ModifyArg(method = "computeFogColor", at = @At(value = "INVOKE", target = "Lorg/joml/Vector4f;set(FFFF)Lorg/joml/Vector4f;"), index = 3)
	private float s360$look(float opacity) {
		return Look.active() ? TerrainMarks.LOOK_FOG : opacity;
	}
}
