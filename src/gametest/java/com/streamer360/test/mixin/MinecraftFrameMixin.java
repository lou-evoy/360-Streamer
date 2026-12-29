package com.streamer360.test.mixin;

import com.streamer360.test.Frames;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class MinecraftFrameMixin {
	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void s360$begin(boolean advanceGameTime, CallbackInfo info) {
		Frames.begin((Minecraft) (Object) this);
	}
}
