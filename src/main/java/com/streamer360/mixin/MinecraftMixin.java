package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.streamer360.Streamer360;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Going to another program pauses the game, which would freeze the stream that the other program shows. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@ModifyExpressionValue(method = "pauseIfInactive",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;pauseOnLostFocus:Z"))
	private boolean s360$runInBackground(boolean pause) {
		return pause && !Streamer360.capture().wanted();
	}
}
