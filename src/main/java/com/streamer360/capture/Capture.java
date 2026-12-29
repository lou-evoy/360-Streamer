package com.streamer360.capture;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.compat.IrisCompat;
import com.streamer360.compat.RadianteCompat;
import com.streamer360.mixin.GameRendererAccessor;
import com.streamer360.output.OutputService;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/** Draws the world all around the player and turns it into the picture that is streamed. Render thread only. */
public final class Capture {
	/** How the last picture was made, for the settings screen. */
	public enum Method { NONE, TRACED, FACES }

	public record Info(Method method, int faces, int faceSize, int width, int height, String note, boolean limited) {
		static final Info NONE = new Info(Method.NONE, 0, 0, 0, 0, "", false);
	}

	/** Pixels of the player's view for each of the surroundings', when both are traced together. */
	private static final double WINDOW_SHARE = 0.22;

	private static final long SETTLE_NANOS = 400_000_000L;

	/** The sizes of the traced picture's two parts. */
	private record Layout(int width, int height, int stripWidth, int stripHeight) {
	}

	private static @Nullable Face face;
	private static @Nullable Frustum faceFrustum;
	private static boolean lastRender = true;
	private static boolean firstRender = true;
	private static boolean drawingHand;
	private static @Nullable Frustum playerFrustum;

	private final OutputService outputs = new OutputService();
	private final Projector projector = new Projector();
	private final Look look = new Look();
	private boolean lookedLast;
	private static @Nullable Look faceLook;
	private static @Nullable RenderTarget faceTarget;
	private final Map<Long, RenderTarget> faceTargets = new HashMap<>();
	private @Nullable RenderTarget picture;
	private @Nullable RenderTarget traced;
	private @Nullable Layout layout;
	private @Nullable Layout nextLayout;
	private long nextLayoutSince;
	private boolean wasActive;
	private boolean brokenThisSession;
	private long retryAt;
	private Info info = Info.NONE;

	/** The view being drawn, or null when the game draws for its own window. */
	public static @Nullable Face face() {
		return face;
	}

	/** Whether this is the frame's last level render, the one that also does the frame's housekeeping. */
	public static boolean lastRender() {
		return lastRender;
	}

	/** Whether this is the frame's first level render, the one that also draws what the other faces share. */
	public static boolean firstRender() {
		return firstRender;
	}

	/** Rain and snow for the view being drawn, when the look puts them over its own mist and clouds. */
	public static void drawWeather(WeatherEffectRenderer renderer, WeatherRenderState state) {
		if (faceLook != null && faceTarget != null) faceLook.drawWeather(renderer, state, faceTarget);
	}

	public static boolean drawingHand() {
		return drawingHand;
	}

	public static @Nullable Frustum faceFrustum() {
		return faceFrustum;
	}

	public static void setPlayerFrustum(Frustum frustum) {
		playerFrustum = frustum;
	}

	public static @Nullable Frustum playerFrustum() {
		return playerFrustum;
	}

	public static ObjectArrayList<SectionRenderDispatcher.RenderSection> cullSections(
			ObjectArrayList<SectionRenderDispatcher.RenderSection> sections) {
		Frustum frustum = faceFrustum;
		if (frustum == null) return sections;
		ObjectArrayList<SectionRenderDispatcher.RenderSection> seen = new ObjectArrayList<>(sections.size() / 3 + 16);
		for (SectionRenderDispatcher.RenderSection section : sections) {
			if (frustum.isVisible(section.getBoundingBox())) seen.add(section);
		}
		return seen;
	}

	public OutputService outputs() {
		return outputs;
	}

	public Info info() {
		return info;
	}

	/** The last finished picture, its first row at the top. */
	public @Nullable RenderTarget picture() {
		return picture;
	}

	/** Whether pictures are being made, so the world behind the player has to be prepared as well. */
	public boolean wanted() {
		return Streamer360.config().anyOutput() && (!brokenThisSession || System.nanoTime() - retryAt > 0);
	}

	/** The outputs were switched on or off by the player: a failed capture gets another chance. */
	public void retry() {
		brokenThisSession = false;
	}

	/** In place of the game's own level render; {@code game} is that render. */
	public void renderLevel(GameRenderer renderer, Runnable game) {
		StreamConfig config = Streamer360.config();
		outputs.update(config);
		boolean active = wanted();
		RadianteCompat.pauseFrameGeneration(active);
		if (active != wasActive) {
			wasActive = active;
			// The game picks visible terrain again only when the view turns, which would leave gaps until then.
			Minecraft.getInstance().levelRenderer.sectionOcclusionGraph().invalidate();
			if (!active) release();
		}
		if (!active) {
			info = Info.NONE;
			game.run();
			return;
		}
		try {
			capture(renderer, game, config);
			brokenThisSession = false;
		} catch (RuntimeException e) {
			if (!brokenThisSession) Streamer360.LOGGER.error("Capturing failed; trying again every two seconds", e);
			brokenThisSession = true;
			retryAt = System.nanoTime() + 2_000_000_000L;
			info = new Info(Method.NONE, 0, 0, 0, 0, e.getMessage() == null ? e.toString() : e.getMessage(), false);
		}
	}

	private void capture(GameRenderer renderer, Runnable game, StreamConfig config) {
		int max = RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSize();
		int width = Math.min(config.width(), max);
		int height = Math.min(config.height(), max);
		boolean tracing = RadianteCompat.isTracing();
		if (tracing && !RadianteCompat.ready()) {
			info = new Info(Method.NONE, 0, 0, width, height, RadianteCompat.status(), false);
			game.run();
			return;
		}
		RenderTarget window = renderer.mainRenderTarget();
		picture = resized(picture, "360 Streamer picture", width, height, false);
		if (tracing) {
			traceOnce(renderer, game, config, window);
		} else {
			drawFaces(renderer, game, config, window, max);
		}
		outputs.send(picture.getColorTextureView(), config);
	}

	private void traceOnce(GameRenderer renderer, Runnable game, StreamConfig config, RenderTarget window) {
		// A card that runs out of memory gets slower than a frame a second, so what does not fit is traced smaller.
		double pixels = (double) picture.width * picture.height * config.rayScale * config.rayScale / 10_000
			* (config.windowView == StreamConfig.WindowView.GAME ? 1 + WINDOW_SHARE : 1);
		double share = Math.min(1, Math.sqrt(RadianteCompat.affordablePixels((long) picture.width * picture.height) / pixels));
		int width = Math.max(256, (int) (picture.width * config.rayScale / 100 * share) & ~7);
		int height = Math.max(128, (int) (picture.height * config.rayScale / 100 * share) & ~7);
		// The player's own view is traced in the same pass, in a strip after the surroundings. It gets about as many pixels
		// as the corners around the dome save.
		int stripWidth = 0;
		int stripHeight = 0;
		if (config.windowView == StreamConfig.WindowView.GAME) {
			double shape = (double) window.width / window.height;
			double across = Math.min(Math.sqrt(WINDOW_SHARE * width * height * shape), Math.min(window.width, width));
			stripWidth = Math.max(64, (int) across & ~7);
			stripHeight = Math.max(64, (int) (stripWidth / shape) & ~7);
		}
		// Every new size makes Radiante build its pipeline again, about a second each: a slider being dragged or a window
		// being resized is waited out.
		Layout wanted = new Layout(width, height, stripWidth, stripHeight);
		if (!wanted.equals(nextLayout)) {
			nextLayout = wanted;
			nextLayoutSince = System.nanoTime();
		}
		if (layout == null || System.nanoTime() - nextLayoutSince > SETTLE_NANOS) layout = wanted;
		width = layout.width;
		height = layout.height;
		stripWidth = layout.stripWidth;
		stripHeight = layout.stripHeight;
		traced = resized(traced, "360 Streamer traced", width, height + stripHeight, true);
		freeFaces();
		GameRenderState state = renderer.gameRenderState();
		SceneState scene = new SceneState(state);
		Matrix4f playerView = scene.gameView();
		Matrix4f playerProjection = scene.gameProjection();
		Matrix4f surroundings = surroundings(config, state);
		try {
			scene.hidePlayerEffects();
			// The hand is traced with the scene, and only the player's own view has a place for it.
			if (stripHeight == 0) state.guiRenderState.isHudHidden = true;
			var camera = state.levelRenderState.cameraRenderState;
			camera.viewRotationMatrix.set(surroundings);
			camera.projectionMatrix.set(RadianteCompat.projection(playerProjection, config, (float) stripWidth / width,
				(float) stripHeight / traced.height, new Matrix4f(surroundings).mul(new Matrix4f(playerView).invert())));
			target(renderer, traced);
			game.run();
		} finally {
			target(renderer, window);
			scene.restore();
		}
		projector.finish(traced, height, picture, config);
		if (stripHeight > 0) {
			projector.showStrip(traced, stripWidth, stripHeight, window);
		} else {
			projector.showIn(window, picture);
		}
		info = new Info(Method.TRACED, 1, width, picture.width, picture.height, "", share < 1);
	}

	private void drawFaces(GameRenderer renderer, Runnable game, StreamConfig config, RenderTarget window, int max) {
		boolean shaders = IrisCompat.shadersInUse();
		boolean gameView = config.windowView == StreamConfig.WindowView.GAME;
		// A shader pack's buffers follow the size drawn at. Switching to the window's size and back every frame would
		// make them anew twice a frame, so the player's view is then put together from the faces.
		// The mod's own look is made while putting pictures together from the views, so the player sees it the same way.
		boolean looking = config.look && !shaders;
		boolean viewFromFaces = (shaders || looking) && gameView;
		if (looking != lookedLast) {
			lookedLast = looking;
			if (!looking) look.release();
			// Sodium keeps what it draws of each region until the choice of terrain is made again.
			Minecraft.getInstance().levelRenderer.sectionOcclusionGraph().invalidate();
		}
		List<Face> faces = Face.plan(config, max, shaders, viewFromFaces);
		if (traced != null) {
			traced.destroyBuffers();
			traced = null;
		}
		GameRenderState state = renderer.gameRenderState();
		SceneState scene = new SceneState(state);
		var camera = state.levelRenderState.cameraRenderState;
		Matrix4f playerView = scene.gameView();
		Matrix4f playerProjection = scene.gameProjection();
		Matrix4f surroundings = surroundings(config, state);
		if (viewFromFaces) {
			int streamed = 0;
			for (Face f : Face.plan(config, max, true, false)) streamed |= 1 << f.index();
			int needed = streamed | Face.seen(new Matrix4f(playerProjection).mul(playerView), surroundings);
			faces.removeIf(f -> (needed & 1 << f.index()) == 0);
		}
		keepFaces(faces);
		boolean drawGame = gameView && !viewFromFaces;
		// The game's texture filter takes several samples of its own; averaging several pixels does the same already.
		boolean filterTextures = state.optionsRenderState.textureFiltering == TextureFilteringMethod.RGSS && config.renderScale < 150;
		StageTimes.begin();
		boolean drawn = false;
		try {
			if (looking) {
				Look.SunView sun = look.begin(state.levelRenderState);
				scene.hideClouds();
				if (sun != null) {
					scene.beforeRender(true);
					scene.hidePlayerEffects();
					scene.hideSky(true);
					camera.viewRotationMatrix.set(sun.view());
					camera.projectionMatrix.set(sun.projection());
					camera.viewRotationMatrix.getUnnormalizedRotation(camera.orientation).conjugate();
					face = sun.face();
					firstRender = true;
					lastRender = false;
					faceFrustum = new Frustum(sun.view(), sun.culling());
					faceFrustum.prepare(camera.pos.x, camera.pos.y, camera.pos.z);
					target(renderer, look.sunMap());
					globals(renderer, state, look.sunMap(), false);
					game.run();
					scene.hideSky(false);
					drawn = true;
					StageTimes.mark("sun");
				}
			}
			for (int i = 0; i < faces.size(); i++) {
				Face current = faces.get(i);
				RenderTarget target = faceTargets.get(key(current.width(), current.height()));
				scene.beforeRender(i == 0 && !drawn);
				scene.hidePlayerEffects();
				camera.viewRotationMatrix.set(current.view().mul(surroundings));
				camera.projectionMatrix.set(current.projection(playerProjection));
				camera.viewRotationMatrix.getUnnormalizedRotation(camera.orientation).conjugate();
				face = current;
				firstRender = i == 0;
				lastRender = !drawGame && i == faces.size() - 1;
				faceFrustum = new Frustum(camera.viewRotationMatrix, cullingProjection(current, camera.depthFar));
				faceFrustum.prepare(camera.pos.x, camera.pos.y, camera.pos.z);
				target(renderer, target);
				globals(renderer, state, target, filterTextures);
				faceLook = looking ? look : null;
				faceTarget = target;
				game.run();
				faceLook = null;
				target(renderer, window);
				StageTimes.mark(current.index() == Face.TOP ? "top" : "sides");
				if (looking) {
					look.project(projector.block(current, picture, config), target, picture, false, surroundings,
						camera.projectionMatrix, i == 0, projector.area(current, config, picture.width, picture.height));
					if (viewFromFaces) {
						look.project(projector.viewBlock(current, window, playerView, playerProjection, surroundings), target,
							window, true, surroundings, camera.projectionMatrix, i == 0, null);
					}
				} else {
					projector.project(current, target.getColorTextureView(), picture, config, i == 0);
				}
				if (viewFromFaces && !looking) {
					projector.projectView(current, target.getColorTextureView(), window, playerView, playerProjection,
						surroundings, i == 0);
				}
				StageTimes.mark("project");
			}
			if (looking) {
				look.finish(picture, false, config);
				if (viewFromFaces) look.finish(window, true, config);
				StageTimes.mark("glow");
			}
		} finally {
			face = null;
			faceLook = null;
			faceTarget = null;
			faceFrustum = null;
			firstRender = lastRender = true;
			target(renderer, window);
			scene.restore();
			globals(renderer, state, window, state.optionsRenderState.textureFiltering == TextureFilteringMethod.RGSS);
		}
		if (drawGame) {
			scene.beforeRender(false);
			game.run();
		} else if (viewFromFaces) {
			drawHand(renderer, state);
		} else {
			projector.showIn(window, picture);
		}
		StageTimes.mark("window");
		info = new Info(Method.FACES, faces.size(), faces.getFirst().width(), picture.width, picture.height, "", false);
	}

	/** The hand and what covers the player's view, over a view put together from the faces. */
	private static void drawHand(GameRenderer renderer, GameRenderState state) {
		drawingHand = true;
		Profiler.get().push("hand");
		try {
			((GameRendererAccessor) renderer).s360$render3dHud(state.levelRenderState.cameraRenderState,
				state.levelRenderState.playerRenderState, state.optionsRenderState, false);
		} finally {
			drawingHand = false;
		}
	}

	/** An ordinary near-to-far projection: the game's own has them swapped, which its frustum test does not expect. */
	private static Matrix4f cullingProjection(Face face, float far) {
		float near = 0.05F;
		return new Matrix4f().frustum(face.left() * near, face.rightEdge() * near, face.bottom() * near, face.top() * near,
			near, far);
	}

	/** From the world to the space the picture is made in: its front where the player looks, its top at the dome's centre. */
	private static Matrix4f surroundings(StreamConfig config, GameRenderState state) {
		float yaw = config.yawOffset + (config.followYaw ? state.levelRenderState.cameraRenderState.yRot : 180);
		Matrix4f view = new Matrix4f();
		if (config.format == StreamConfig.Format.FISHEYE) view.rotateX((float) Math.toRadians(config.domeTilt));
		return view.rotateY((float) Math.toRadians(yaw - 180));
	}

	/** What the game told its shaders at the start of the frame, for a picture of another size: lines follow it. */
	private static void globals(GameRenderer renderer, GameRenderState state, RenderTarget target, boolean filterTextures) {
		((GameRendererAccessor) renderer).s360$globalSettings().update(target.width, target.height,
			state.optionsRenderState.glintStrength, state.levelRenderState.gameTime, state.levelRenderState.worldPartialTicks,
			state.optionsRenderState.menuBackgroundBlurriness, state.levelRenderState.cameraRenderState.pos, filterTextures);
	}

	private static void target(GameRenderer renderer, RenderTarget target) {
		((GameRendererAccessor) renderer).s360$setMainRenderTarget(target);
	}

	private void keepFaces(List<Face> faces) {
		Map<Long, Face> needed = new HashMap<>();
		for (Face f : faces) needed.put(key(f.width(), f.height()), f);
		faceTargets.entrySet().removeIf(entry -> {
			if (needed.containsKey(entry.getKey())) return false;
			entry.getValue().destroyBuffers();
			return true;
		});
		needed.forEach((key, f) -> faceTargets.computeIfAbsent(key, k -> new FaceTarget("360 Streamer face", f.width(),
			f.height())));
	}

	private void freeFaces() {
		faceTargets.values().forEach(RenderTarget::destroyBuffers);
		faceTargets.clear();
	}

	private static long key(int width, int height) {
		return (long) width << 32 | height;
	}

	private static RenderTarget resized(@Nullable RenderTarget target, String name, int width, int height, boolean depth) {
		if (target != null && target.width == width && target.height == height) return target;
		if (target != null) target.destroyBuffers();
		return new TextureTarget(name, width, height, GpuFormat.RGBA8_UNORM, depth ? GpuFormat.D32_FLOAT : null);
	}

	private void release() {
		freeFaces();
		look.release();
		lookedLast = false;
		if (picture != null) picture.destroyBuffers();
		if (traced != null) traced.destroyBuffers();
		picture = traced = null;
		layout = null;
	}

	public void close() {
		outputs.close();
	}
}
