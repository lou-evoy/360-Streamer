package com.streamer360.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.streamer360.capture.Capture;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.List;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.ChunkLoadingRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Work that belongs to a frame, not to a picture of it, runs once however many faces are drawn. */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;compileSections(Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"), require = 0)
	private boolean s360$compileOnce(LevelRenderer renderer, CameraRenderState camera) {
		return Capture.lastRender();
	}

	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;uploadTerrainBuffersToGpu()V"), require = 0)
	private boolean s360$uploadOnce(SectionRenderDispatcher dispatcher) {
		return Capture.lastRender();
	}

	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;update(Lnet/minecraft/client/renderer/state/level/CameraRenderState;ILnet/minecraft/client/renderer/state/level/ChunkLoadingRenderState;)V"), require = 0)
	private boolean s360$updateGraphOnce(SectionOcclusionGraph graph, CameraRenderState camera, int fov, ChunkLoadingRenderState loading) {
		return Capture.lastRender();
	}

	@Shadow
	@Final
	private LevelRenderState levelRenderState;
	@Shadow
	@Final
	private WeatherEffectRenderer weatherEffectRenderer;

	/** Comes right after the world itself, with everything still set for this view. */
	@Inject(method = "executeOutline", at = @At("HEAD"))
	private void s360$weather(CallbackInfo info) {
		Capture.drawWeather(weatherEffectRenderer, levelRenderState.weatherRenderState);
	}

	/** Each face draws only the terrain it can see. */
	@WrapOperation(method = "extractSectionDrawGroups", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD, target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections:Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"), require = 0)
	private ObjectArrayList<SectionRenderDispatcher.RenderSection> s360$cullToFace(LevelRenderer renderer,
			Operation<ObjectArrayList<SectionRenderDispatcher.RenderSection>> original) {
		return Capture.cullSections(original.call(renderer));
	}

	/** Debug shapes are for the player's view, and can be taken out of their collector only once. */
	@WrapOperation(method = "finalizeGizmoCollection", at = @At(value = "INVOKE", target = "Lnet/minecraft/gizmos/SimpleGizmoCollector;drainGizmos()Ljava/util/List;"), require = 0)
	private List<?> s360$keepGizmos(@org.spongepowered.asm.mixin.injection.Coerce Object collector, Operation<List<?>> original) {
		return Capture.face() == null ? original.call(collector) : List.of();
	}
}
