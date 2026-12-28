package com.streamer360.mixin.compat;

import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.streamer360.capture.Capture;
import com.streamer360.compat.ShadowReuse;
import java.util.List;
import java.util.function.Consumer;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The sun's shadows are the same for every face of a frame: they are drawn for the first and kept for the others. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
public abstract class IrisPipelineMixin {
	@Inject(method = "beginLevelRendering", at = @At("HEAD"))
	private void s360$settleShadows(CallbackInfo info) {
		ShadowReuse.begin(this);
	}

	@WrapWithCondition(method = "renderShadows", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/shadows/ShadowRenderer;renderShadows(Lnet/irisshaders/iris/mixin/LevelRendererAccessor;Lnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"))
	private boolean s360$shadowsOnce(@Coerce Object shadows, @Coerce Object level, @Coerce Object camera, @Coerce Object state) {
		return ShadowReuse.draw();
	}

	@WrapWithCondition(method = "beginLevelRendering", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;clearDepthTexture(Lcom/mojang/renderpearl/api/textures/GpuTexture;D)V"))
	private boolean s360$keepShadowDepth(CommandEncoder encoder, GpuTexture depth, double value) {
		return ShadowReuse.draw();
	}

	@WrapWithCondition(method = "beginLevelRendering", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/gl/program/ComputeProgram;dispatch(FF)V", ordinal = 0))
	private boolean s360$shadowComputesOnce(@Coerce Object program, float width, float height) {
		return ShadowReuse.draw();
	}

	@WrapWithCondition(method = "beginLevelRendering", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/targets/ClearPass;executeAll(Ljava/util/List;Lorg/joml/Vector4f;)V", ordinal = 1))
	private boolean s360$keepShadowColors(List<?> passes, Vector4f color) {
		return ShadowReuse.draw();
	}

	/** What Iris follows from frame to frame, such as the way the camera moved. */
	@WrapWithCondition(method = "beginLevelRendering", at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/uniforms/FrameUpdateNotifier;onNewFrame()V"))
	private boolean s360$oneFrame(@Coerce Object notifier) {
		return Capture.firstRender();
	}

	/** Packs fill these while drawing shadows, for example with the blocks around the player. */
	@WrapWithCondition(method = "beginLevelRendering", at = @At(value = "INVOKE", target = "Lcom/google/common/collect/ImmutableList;forEach(Ljava/util/function/Consumer;)V", ordinal = 0))
	private boolean s360$keepImages(ImmutableList<?> images, Consumer<?> clear) {
		return ShadowReuse.draw();
	}
}
