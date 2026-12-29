package com.streamer360.test.mixin;

import com.streamer360.test.Frames;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class FrameMixin {
	@Inject(method = "render", at = @At("TAIL"))
	private void s360$drawn(CallbackInfo info) {
		Frames.drawn();
	}
}
