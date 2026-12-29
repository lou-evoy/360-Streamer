package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.streamer360.compat.TerrainMarks;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ShaderManager.class)
public abstract class ShaderManagerMixin {
	@ModifyExpressionValue(method = "loadShader", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/packs/resources/Resource;readAllAsString()Ljava/lang/String;"))
	private static String s360$mark(String source, @Local(argsOnly = true) Identifier location) {
		return TerrainMarks.patch(location, source);
	}
}
