package com.streamer360.capture;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * The frame as the game prepared it. The game prepares the world once and empties parts of it while drawing; keeping
 * them lets every view draw the very same moment, and lets the player's own view follow undisturbed.
 */
final class SceneState {
	private final GameRenderState state;
	private final LevelRenderState level;
	private final CameraRenderState camera;
	private final PlayerRenderState player;

	private final List<EntityRenderState> entities;
	private final List<BlockEntityRenderState> blockEntities;
	private final List<BlockBreakingRenderState> breaking;

	private final Matrix4f view;
	private final Matrix4f projection;
	private final Quaternionf orientation;
	private final boolean panoramic;
	private final boolean living;
	private final boolean skyBlocked;
	private final boolean outlines;
	private final boolean bobView;
	private final float portal;
	private final float nausea;
	private final boolean onFire;
	private final boolean eyeInWater;
	private final PlayerRenderState.BlockOverlay blockOverlay;
	private final PlayerRenderState.WaterOverlay waterOverlay;
	private final PlayerRenderState.ItemActivationRenderState activation;
	private final boolean hudHidden;
	private final int cloudColor;
	private final DimensionType.Skybox skybox;

	SceneState(GameRenderState state) {
		this.state = state;
		level = state.levelRenderState;
		camera = level.cameraRenderState;
		player = level.playerRenderState;
		entities = List.copyOf(level.entityRenderStates);
		blockEntities = List.copyOf(level.blockEntityRenderStates);
		breaking = List.copyOf(level.blockBreakingRenderStates);
		view = new Matrix4f(camera.viewRotationMatrix);
		projection = new Matrix4f(camera.projectionMatrix);
		orientation = new Quaternionf(camera.orientation);
		panoramic = camera.isPanoramicMode;
		living = camera.entityRenderState.isLiving;
		skyBlocked = camera.entityRenderState.doesMobEffectBlockSky;
		outlines = level.shouldShowEntityOutlines;
		bobView = state.optionsRenderState.bobView;
		portal = player.portalEffectIntensity;
		nausea = player.nauseaEffectIntensity;
		onFire = player.isOnFire;
		eyeInWater = player.isEyeInWater;
		blockOverlay = player.blockOverlay;
		waterOverlay = player.waterOverlay;
		activation = player.itemActivation;
		hudHidden = state.guiRenderState.isHudHidden;
		cloudColor = level.cloudColor;
		skybox = level.skyRenderState.skybox;
	}

	Matrix4f gameView() {
		return new Matrix4f(view);
	}

	Matrix4f gameProjection() {
		return new Matrix4f(projection);
	}

	/** Gives back what the render before took out. */
	void beforeRender(boolean first) {
		if (first) return;
		refill(level.entityRenderStates, entities);
		refill(level.blockEntityRenderStates, blockEntities);
		refill(level.blockBreakingRenderStates, breaking);
		level.shouldResetChunkLayerSampler = false;
		level.shouldResetSkyRenderer = false;
	}

	private static <T> void refill(List<T> list, List<T> contents) {
		list.clear();
		list.addAll(contents);
	}

	/** What moves or covers the player's own view has no place in a picture of the surroundings. */
	void hidePlayerEffects() {
		camera.isPanoramicMode = true;
		camera.entityRenderState.isLiving = false;
		// Sodium leaves the sky out under water. What is far away fades into the picture of it all the same, and that
		// would be an old one, of another view.
		if (skyBlocked && camera.fogType == FogType.WATER && !blinded()) camera.entityRenderState.doesMobEffectBlockSky = false;
		// The outline's buffer has the window's size and cannot be drawn next to a view of another size.
		level.shouldShowEntityOutlines = false;
		state.optionsRenderState.bobView = false;
		player.portalEffectIntensity = 0;
		player.nauseaEffectIntensity = 0;
		player.isOnFire = false;
		player.isEyeInWater = false;
		player.blockOverlay = null;
		player.waterOverlay = null;
		player.itemActivation = null;
	}

	private static boolean blinded() {
		return Minecraft.getInstance().getCameraEntity() instanceof LivingEntity entity
			&& (entity.hasEffect(MobEffects.BLINDNESS) || entity.hasEffect(MobEffects.DARKNESS));
	}

	/** For a look that draws its own. */
	void hideClouds() {
		level.cloudColor = 0;
	}

	void hideSky(boolean hidden) {
		level.skyRenderState.skybox = hidden ? DimensionType.Skybox.NONE : skybox;
	}

	void restore() {
		level.cloudColor = cloudColor;
		level.skyRenderState.skybox = skybox;
		camera.viewRotationMatrix.set(view);
		camera.projectionMatrix.set(projection);
		camera.orientation.set(orientation);
		camera.isPanoramicMode = panoramic;
		camera.entityRenderState.isLiving = living;
		camera.entityRenderState.doesMobEffectBlockSky = skyBlocked;
		level.shouldShowEntityOutlines = outlines;
		state.optionsRenderState.bobView = bobView;
		player.portalEffectIntensity = portal;
		player.nauseaEffectIntensity = nausea;
		player.isOnFire = onFire;
		player.isEyeInWater = eyeInWater;
		player.blockOverlay = blockOverlay;
		player.waterOverlay = waterOverlay;
		player.itemActivation = activation;
		state.guiRenderState.isHudHidden = hudHidden;
	}
}
