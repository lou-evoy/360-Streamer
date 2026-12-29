package com.streamer360.capture;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.SamplerCache;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * Minecraft's own look with sun shadows, solid clouds, water that mirrors, mist, godrays and bloom. The world is drawn as ever; everything here is
 * worked out for the pixels of the finished picture, so it costs the same however many views there are and shows no seams.
 */
public final class Look {
	/** Blocks from the camera to the edge of the sun map, and how deep it reaches either way. */
	private static final float REACH = 112;
	private static final float DEEP = 320;
	private static final int MAP_SIZE = 4096;
	/** The map is drawn again after so many blocks, or so much time for what moves in the world. */
	private static final double FAR_MOVE = 3;
	private static final long OLD_NANOS = 30_000_000L;
	/**
	 * The sun turns all the time. If the map turned with it, every shadow's edge would fall on other points of it in each
	 * frame and flicker. So the map lies still along the world's own axes, on a plane near the camera, and only slants
	 * towards the sun: what is near that plane stays where it is, and shadows glide by the point as the sun moves.
	 */
	private static final int PLANES = 64;
	private static final float SKEW = (float) Math.sin(Math.toRadians(14));
	private static final float STRAIGHT = (float) Math.cos(Math.toRadians(14));
	/** How far the path of the sun leans to the south, in degrees. */
	public static final float LEAN = 35;
	private static final float SOUTH = (float) Math.sin(Math.toRadians(LEAN));
	private static final float UP = (float) Math.cos(Math.toRadians(LEAN));
	/** Blocks along the side of one cell of the clouds' pattern, two and a half times the game's, and points of the distances in it. */
	private static final int CELL = 30;
	private static final int POINTS = 4;
	private static final int GLOW_LEVELS = 6;
	private static final float GLOW_STRENGTH = 0.21F;
	/** What each halving is multiplied by: a glow lies wide around a lamp rather than over its own pattern. */
	private static final float[] GLOW_SHARE = {0.30F, 1.6F, 1.8F, 1.1F, 1, 1};
	private static final Vector4f BLACK = new Vector4f(0, 0, 0, 1);
	private static final Identifier CLOUDS = Identifier.withDefaultNamespace("textures/environment/clouds.png");

	private static final RenderPassLayout FLOATS = RenderPassLayout.simple("360 Glow", GpuFormat.RGBA16_FLOAT);
	private static final RenderPassLayout RAY = RenderPassLayout.simple("360 Rays", GpuFormat.RG16_FLOAT);
	private static final RenderPipeline FACE = pipeline("look_face", "S360Look", ColorTargetState.DEFAULT, "InSampler",
		"DepthSampler", "SunSampler", "CloudSampler", "CloudsSampler", "RaysSampler", "PastSampler", "PastRaysSampler", "WaveSampler",
		"WeatherSampler");
	private static final RenderPipeline CLOUDS_PASS = pipeline("look_clouds", "S360Look", ColorTargetState.DEFAULT, "CloudSampler",
		"RaysSampler");
	private static final RenderPipeline RAYS = pipeline("look_rays", "S360Look", ColorTargetState.DEFAULT, "DepthSampler",
		"SunSampler");
	private static final RenderPipeline GLOW = pipeline("look_glow", "S360Glow", ColorTargetState.DEFAULT, "InSampler");
	private static final RenderPipeline GLOW_ADD = pipeline("look_glow", "S360Glow",
		new ColorTargetState(BlendFunction.ADDITIVE), "InSampler");
	/** Around what shines, not over it, or a lamp would lose its pattern: the alpha says how much it does, then becomes solid again. */
	private static final RenderPipeline GLOW_OVER = pipeline("look_glow", "S360Glow",
		new ColorTargetState(new BlendFunction(BlendFactor.ONE_MINUS_DST_ALPHA, BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ZERO)),
		"InSampler");

	private static int made;

	private static RenderPipeline pipeline(String name, String block, ColorTargetState state, String... samplers) {
		BindGroupLayout.Builder binds = BindGroupLayout.builder().withUniform(block, UniformType.UNIFORM_BUFFER);
		for (String sampler : samplers) binds.withUniform(sampler, UniformType.COMBINED_IMAGE_SAMPLER);
		return RenderPipeline.builder()
			.withLocation(Streamer360.id("pipeline/" + name + "_" + made++))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Streamer360.id("core/" + name))
			.withBindGroupLayout(binds.build())
			.withColorTargetState(state)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.build();
	}

	/** What one picture needs besides itself: the rays, the clouds, and the picture halved again and again. */
	private static final class Buffers {
		final int width;
		final int height;
		RenderTarget rays;
		/** The frame before: its distances and, at half the size, the picture itself, for water to mirror. */
		@Nullable RenderTarget pastRays;
		@Nullable RenderTarget past;
		final RenderTarget clouds;
		final List<RenderTarget> glow = new ArrayList<>();

		Buffers(int width, int height, boolean window) {
			this.width = width;
			this.height = height;
			rays = new TextureTarget("360 rays", Math.max(1, width / 4), Math.max(1, height / 4), GpuFormat.RG16_FLOAT, null);
			clouds = new TextureTarget("360 clouds", Math.max(1, width / 4), Math.max(1, height / 4), GpuFormat.RGBA8_UNORM, null);
			if (!window) {
				pastRays = new TextureTarget("360 past rays", rays.width, rays.height, GpuFormat.RG16_FLOAT, null);
				past = new TextureTarget("360 past", Math.max(1, width / 2), Math.max(1, height / 2), GpuFormat.RGBA8_UNORM, null);
			}
			for (int i = 0, shrink = 4; i < GLOW_LEVELS; i++, shrink *= 2) {
				glow.add(new TextureTarget("360 glow", Math.max(1, width / shrink), Math.max(1, height / shrink),
					GpuFormat.RGBA16_FLOAT, null));
			}
		}

		void close() {
			rays.destroyBuffers();
			clouds.destroyBuffers();
			if (pastRays != null) pastRays.destroyBuffers();
			if (past != null) past.destroyBuffers();
			glow.forEach(RenderTarget::destroyBuffers);
		}
	}

	private static final Vector3f towardsLight = new Vector3f(0, 1, 0);
	private static boolean lighting;
	private static boolean leaning;
	private static boolean ownSky;
	private static boolean active;
	private static boolean drawingWeather;

	private final @Nullable Buffers[] buffers = new Buffers[2];
	private @Nullable RenderTarget sunMap;
	private @Nullable RenderTarget clouds;
	private @Nullable Waves waves;
	private int cloudCells;
	/** Rain and snow of the view last drawn, one for each size of view, and what stands in for it in dry weather. */
	private final Map<Long, RenderTarget> weather = new HashMap<>();
	private @Nullable RenderTarget dry;
	private @Nullable RenderTarget falling;
	private float day;
	/** From 0 to 1 as the sun comes down in the afternoon, long before dusk: the light turns to cream. */
	private float gold;
	private double plane;
	private int planeAxis = -1;
	private long drawnAt;
	private @Nullable Object level;
	private Vec3 drawnFrom = Vec3.ZERO;
	private final Matrix4f drawnWith = new Matrix4f();

	private final Matrix4f toMap = new Matrix4f();
	private final Vector4f light = new Vector4f();
	private final Vector4f lightColor = new Vector4f();
	private final Vector4f shadeColor = new Vector4f();
	private final Vector4f cloudPlace = new Vector4f();
	private final Vector4f cloudColor = new Vector4f();
	private final Vector4f dusk = new Vector4f();
	private final Vector4f fog = new Vector4f();
	private final Vector4f place = new Vector4f();
	private final Vector4f zenith = new Vector4f();
	private final Vector4f horizon = new Vector4f();
	private final Vector4f backdrop = new Vector4f();
	private final Vector4f sun = new Vector4f();
	private Vec3 camera = Vec3.ZERO;
	/** 0 in caves, 1 under the open sky; follows slowly. */
	private float open = 1;
	private long openedAt;
	private Vec3 pastCamera = Vec3.ZERO;
	private final Matrix4f pastTurn = new Matrix4f();
	private final Matrix4f turn = new Matrix4f();
	private final Vector4f pastMode = new Vector4f();
	private float mode;
	private float halfAngle;

	/** The world as the sun sees it, for one frame. */
	record SunView(Face face, Matrix4f view, Matrix4f projection, Matrix4f culling) {
	}

	/** Which way the light comes from while this look is on; terrain facing it has to be drawn too. Null when off. */
	public static @Nullable Vector3f light() {
		return lighting ? towardsLight : null;
	}

	/** Whether the sky being drawn is this look's. */
	public static boolean leaning() {
		return leaning;
	}

	/** Whether the game leaves out all of its sky but the sun, moon and stars. */
	public static boolean ownSky() {
		return ownSky;
	}

	/** Whether the views being drawn get this look. */
	public static boolean active() {
		return active;
	}

	public static boolean drawingWeather() {
		return drawingWeather;
	}

	/** Rain and snow alone, behind what the view shows nearer. They leave no depth, so mist and clouds would cover them. */
	void drawWeather(WeatherEffectRenderer renderer, WeatherRenderState state, RenderTarget view) {
		falling = null;
		if (state.rainColumns.isEmpty() && state.snowColumns.isEmpty()) return;
		falling = weather.computeIfAbsent((long) view.width << 32 | view.height,
			key -> new TextureTarget("360 weather", view.width, view.height, GpuFormat.RGBA8_UNORM, null));
		drawingWeather = true;
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "360 weather",
				RenderPassLayouts.COLOR_DEPTH, falling.getColorTextureView(), Optional.of(new Vector4f(0)),
				view.getDepthTextureView(), OptionalDouble.empty())) {
			RenderSystem.bindDefaultUniforms(pass);
			renderer.render(state, pass, null);
		} finally {
			drawingWeather = false;
		}
	}

	private void freeWeather() {
		weather.values().forEach(RenderTarget::destroyBuffers);
		weather.clear();
		falling = null;
	}

	/** Reads the sky; gives back the view to draw the sun map with, or null when the last one still serves. */
	@Nullable SunView begin(LevelRenderState state) {
		camera = state.cameraRenderState.pos;
		active = true;
		falling = null;
		if (state.weatherRenderState.intensity <= 0 && !weather.isEmpty()) freeWeather();
		if (dry == null) dry = new TextureTarget("360 dry", 1, 1, GpuFormat.RGBA8_UNORM, null);
		readSky(state);
		readAir(state);
		readClouds(state);
		lighting = light.w > 0;
		if (!lighting) return null;
		Object world = Minecraft.getInstance().level;
		boolean keep = sunMap != null && world == level && System.nanoTime() - drawnAt < OLD_NANOS
			&& camera.distanceToSqr(drawnFrom) < FAR_MOVE * FAR_MOVE;
		if (keep) {
			Vec3 moved = camera.subtract(drawnFrom);
			toMap.set(drawnWith).translate((float) moved.x, (float) moved.y, (float) moved.z);
			return null;
		}
		if (sunMap == null) sunMap = new FaceTarget("360 Streamer sun", MAP_SIZE, MAP_SIZE);
		level = world;
		drawnAt = System.nanoTime();
		drawnFrom = camera;

		// Seen along the axis the light is closest to, so the slant stays below 55 degrees.
		int axis = Math.abs(light.y) >= Math.abs(light.x) && Math.abs(light.y) >= Math.abs(light.z) ? 1
			: Math.abs(light.x) >= Math.abs(light.z) ? 0 : 2;
		Vector3f travel = new Vector3f();
		travel.setComponent(axis, -Math.signum(light.get(axis)));
		// Turned, or the edges of blocks would lie along the map's rows and move by whole ones at a time.
		Vector3f up = axis == 1 ? new Vector3f(SKEW, 0, STRAIGHT) : axis == 0 ? new Vector3f(0, STRAIGHT, SKEW) : new Vector3f(SKEW, STRAIGHT, 0);
		Matrix4f view = new Matrix4f().setLookAlong(travel, up);
		Vector3f slant = view.transformDirection(new Vector3f(light.x, light.y, light.z));
		double away = view.m02() * camera.x + view.m12() * camera.y + view.m22() * camera.z;
		if (axis != planeAxis || Math.abs(away - plane) > PLANES) {
			planeAxis = axis;
			plane = Math.rint(away / PLANES) * PLANES;
		}
		double slantX = slant.x / slant.z;
		double slantY = slant.y / slant.z;
		// Moved by whole points of the map only, or every edge would crawl as the camera moves.
		double point = 2.0 * REACH / MAP_SIZE;
		double x = view.m00() * camera.x + view.m10() * camera.y + view.m20() * camera.z - slantX * (away - plane);
		double y = view.m01() * camera.x + view.m11() * camera.y + view.m21() * camera.z - slantY * (away - plane);
		float dx = (float) (x - Math.floor(x / point) * point);
		float dy = (float) (y - Math.floor(y / point) * point);
		Matrix4f slanted = new Matrix4f().m20((float) -slantX).m21((float) -slantY);
		boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
		// Like the game's own: what is near has the larger depth.
		Matrix4f projection = new Matrix4f().setOrtho(-REACH - dx, REACH - dx, -REACH - dy, REACH - dy, DEEP, -DEEP, zeroToOne).mul(slanted);
		Matrix4f culling = new Matrix4f().setOrtho(-REACH - dx, REACH - dx, -REACH - dy, REACH - dy, -DEEP, DEEP).mul(slanted);
		drawnWith.identity().translate(0.5F, 0.5F, zeroToOne ? 0 : 0.5F).scale(0.5F, 0.5F, zeroToOne ? 1 : 0.5F)
			.mul(projection).mul(view);
		toMap.set(drawnWith);
		Vector3f right = new Vector3f(view.m00(), view.m10(), view.m20());
		return new SunView(new Face(Face.SUN, right, up, travel, MAP_SIZE, MAP_SIZE, -1, 1, -1, 1), view, projection, culling);
	}

	RenderTarget sunMap() {
		return sunMap;
	}

	private void readSky(LevelRenderState state) {
		var sky = state.skyRenderState;
		light.set(0, 1, 0, 0);
		lightColor.w = 0;
		day = 1;
		leaning = sky.skybox == DimensionType.Skybox.OVERWORLD;
		if (sky.skybox != DimensionType.Skybox.OVERWORLD) return;
		// SkyRenderer turns the sun up from the east by this angle.
		boolean day = Math.cos(sky.sunAngle) > -0.02;
		float angle = day ? sky.sunAngle : sky.moonAngle;
		float height = (float) Math.cos(angle) * UP;
		this.day = day ? 1 : 0;
		float strength = smooth(0.0F, 0.12F, height) * (0.15F + 0.85F * sky.rainBrightness);
		light.set((float) -Math.sin(angle), height, (float) Math.cos(angle) * SOUTH, strength);
		towardsLight.set(light.x, light.y, light.z);
		float low = 1 - smooth(0.1F, 0.55F, height);
		if (day) {
			lightColor.set(1.34F + 0.10F * low, 1.27F - 0.12F * low, 1.14F - 0.42F * low, strength * sky.rainBrightness);
			shadeColor.set(0.64F, 0.68F, 0.76F, REACH);
		} else {
			lightColor.set(1.10F, 1.20F, 1.38F, 0.16F * strength);
			shadeColor.set(0.73F, 0.92F, 0.98F, REACH);
		}
	}

	/** Mist, a low sun's colour and the time waves go by. */
	private void readAir(LevelRenderState state) {
		var sky = state.skyRenderState;
		long now = System.nanoTime();
		place.set((float) (camera.x - Math.floor(camera.x / 1024) * 1024), (float) camera.y,
			(float) (camera.z - Math.floor(camera.z / 1024) * 1024), (now / 1_000_000L % 4_096_000L) / 1000F);
		dusk.set(1.0F, 0.54F, 0.26F, 0);
		fog.set(0, 0, 0, 0);
		zenith.set(0);
		horizon.set(0);
		backdrop.set(0);
		sun.set(0, 1, 0, 0);
		ownSky = false;
		var level = Minecraft.getInstance().level;
		if (!leaning || level == null) return;
		float height = (float) Math.cos(sky.sunAngle);
		float dry = sky.rainBrightness;
		dusk.w = smooth(-0.24F, -0.02F, height) * (1 - smooth(0.08F, 0.46F, height)) * dry;
		float target = smooth(0, 9, level.getBrightness(LightLayer.SKY, BlockPos.containing(camera)));
		float passed = Math.min((now - openedAt) / 1e9F, 1);
		openedAt = now;
		open += (target - open) * (1 - (float) Math.exp(-passed * 1.5F));
		var camera = state.cameraRenderState;
		boolean air = camera.fogType == FogType.NONE || camera.fogType == FogType.ATMOSPHERIC;
		float day = smooth(-0.26F, 0.20F, height);
		// The hue is the biome's, how bright it is goes by the sun.
		Vector3f hue = new Vector3f(sky.skyColor);
		float most = Math.max(hue.x, Math.max(hue.y, hue.z));
		if (most > 0.03F) hue.div(most);
		else hue.set(0.47F, 0.65F, 1);
		gold = (1 - smooth(0.50F, 0.76F, height)) * day;
		Vector3f high = new Vector3f(0.042F, 0.068F, 0.130F).lerp(new Vector3f(hue).mul(0.62F, 0.75F, 0.74F)
			.lerp(new Vector3f(0.50F, 0.54F, 0.66F), gold * 0.9F), day)
			.lerp(new Vector3f(0.19F, 0.23F, 0.41F), dusk.w * 0.6F);
		Vector3f low = new Vector3f(0.092F, 0.136F, 0.215F).lerp(new Vector3f(hue).lerp(new Vector3f(1), 0.66F)
			.mul(0.93F, 0.98F, 0.94F).lerp(new Vector3f(0.92F, 0.86F, 0.82F), gold * 0.9F), day).lerp(new Vector3f(0.55F, 0.47F, 0.52F), dusk.w * 0.45F);
		high.lerp(new Vector3f(0.10F, 0.12F, 0.15F).lerp(new Vector3f(0.43F, 0.48F, 0.53F), day), 1 - dry);
		low.lerp(new Vector3f(0.135F, 0.16F, 0.195F).lerp(new Vector3f(0.57F, 0.61F, 0.65F), day), 1 - dry);
		float storm = 1 - 0.45F * level.getThunderLevel(1);
		zenith.set(high.mul(storm), Minecraft.getInstance().options.getEffectiveRenderDistance() * 16);
		horizon.set(low.mul(storm), (1 - smooth(-0.22F, 0.02F, height)) * dry);
		sun.set((float) -Math.sin(sky.sunAngle), height * UP, height * SOUTH, smooth(-0.24F, 0.05F, height) * dry * dry);
		fog.set(mix(low.x, dusk.x * 0.8F, dusk.w * 0.3F), mix(low.y, dusk.y * 0.8F, dusk.w * 0.3F),
			mix(low.z, dusk.z * 0.8F, dusk.w * 0.3F),
			air ? (0.0030F - 0.0017F * day + 0.0014F * dusk.w) * (3.0F - 2.0F * dry) * open : 0);
		ownSky = air && !camera.fogData.shouldCreateBossFog && !camera.entityRenderState.doesMobEffectBlockSky;
		if (!ownSky) return;
		// As it comes back out of the view, which keeps 8 bits.
		var clear = camera.fogData.color;
		backdrop.set(Math.round(clear.x() * 255) / 255F, Math.round(clear.y() * 255) / 255F, Math.round(clear.z() * 255) / 255F, 2 - dry);
	}

	private static float mix(float a, float b, float t) {
		return a + (b - a) * t;
	}

	private static float smooth(float from, float to, float value) {
		float t = Math.clamp((value - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}

	private void readClouds(LevelRenderState state) {
		if (clouds == null) loadClouds();
		int argb = state.cloudColor;
		float dry = (0.72F + 0.28F * state.skyRenderState.rainBrightness) / 255F;
		cloudColor.set((argb >> 16 & 255) * dry, (argb >> 8 & 255) * dry, (argb & 255) * dry, cloudCells * CELL);
		cloudColor.mul(1, 1 - 0.07F * gold, 1 - 0.16F * gold, 1);
		if (ownSky) { // Under rain they are hardly more than a shade of the sky.
			float wet = (1 - state.skyRenderState.rainBrightness) * 0.85F;
			cloudColor.set(mix(cloudColor.x, horizon.x * 1.30F, wet), mix(cloudColor.y, horizon.y * 1.20F, wet),
				mix(cloudColor.z, horizon.z * 1.03F, wet), cloudColor.w);
		}
		cloudPlace.set(0, 0, 0, 0);
		if ((argb >>> 24) == 0 || cloudCells == 0 || Minecraft.getInstance().options.getCloudStatus() == CloudStatus.OFF) return;
		// Where CloudRenderer has them.
		Vec3 camera = state.cameraRenderState.pos;
		double drift = (state.gameTime % (cloudCells * 400L) + (double) state.worldPartialTicks) * 0.03;
		double around = cloudCells * (double) CELL;
		double x = camera.x + drift;
		double z = camera.z + 3.96;
		x -= Math.floor(x / around) * around;
		z -= Math.floor(z / around) * around;
		cloudPlace.set((float) x, (float) z, (float) (state.cloudHeight - camera.y), (argb >>> 24) / 255F * 1.25F);
		cloudPlace.w = Math.min(1, cloudPlace.w);
		// A room as high as the clouds has none in it.
		float above = (float) (camera.y - state.cloudHeight);
		cloudPlace.w *= mix(1, open, smooth(-6, 0, above) * (1 - smooth(20, 26, above)));
	}

	/** The game's own cloud pattern, as the distance to the clouds' edges: more than 0 outside, less inside. */
	private void loadClouds() {
		try (InputStream in = Minecraft.getInstance().getResourceManager().open(CLOUDS); NativeImage pattern = NativeImage.read(in)) {
			int size = Math.min(pattern.getWidth(), pattern.getHeight());
			boolean[] filled = new boolean[size * size];
			for (int i = 0; i < filled.length; i++) filled[i] = (pattern.getPixel(i % size, i / size) >>> 24) >= 10;
			int across = size * POINTS;
			ByteBuffer distances = MemoryUtil.memAlloc(across * across * 2);
			try {
				for (int y = 0; y < across; y++) {
					for (int x = 0; x < across; x++) distances.putShort(Float.floatToFloat16(distance(filled, size, x, y)));
				}
				distances.flip();
				clouds = new TextureTarget("360 Streamer clouds", across, across, GpuFormat.R16_FLOAT, null);
				RenderSystem.getDevice().createCommandEncoder().writeToTexture(clouds.getColorTexture(), distances, 0, 0, 0, 0,
					across, across);
			} finally {
				MemoryUtil.memFree(distances);
			}
			cloudCells = size;
		} catch (IOException e) {
			Streamer360.LOGGER.warn("The cloud pattern could not be read; there will be no clouds in the stream", e);
			clouds = new TextureTarget("360 Streamer clouds", 1, 1, GpuFormat.R16_FLOAT, null);
			cloudCells = 0;
		}
	}

	private static float distance(boolean[] filled, int size, int x, int y) {
		int cellX = x / POINTS;
		int cellY = y / POINTS;
		boolean inside = filled[cellY * size + cellX];
		// In cells, from the middle of this point; what is further than two cells does not matter.
		float px = (x + 0.5F) / POINTS;
		float py = (y + 0.5F) / POINTS;
		float least = 4;
		for (int j = cellY - 2; j <= cellY + 2; j++) {
			for (int i = cellX - 2; i <= cellX + 2; i++) {
				if (filled[Math.floorMod(j, size) * size + Math.floorMod(i, size)] == inside) continue;
				float dx = Math.max(Math.max(i - px, px - i - 1), 0);
				float dy = Math.max(Math.max(j - py, py - j - 1), 0);
				least = Math.min(least, dx * dx + dy * dy);
			}
		}
		float blocks = (float) Math.sqrt(least) * CELL;
		return inside ? -blocks : blocks;
	}

	/** One view's part of a picture, shaded, and the rays in front of it. {@code block} says where it goes. */
	void project(Projector.Block block, RenderTarget view, RenderTarget to, boolean window, Matrix4f surroundings,
			Matrix4f projection, boolean first, int @Nullable [] area) {
		Buffers own = buffers(window, to);
		RenderTarget map = sunMap != null ? sunMap : view;
		Matrix4f back = new Matrix4f(surroundings).invert();
		if (!window) {
			turn.set(surroundings);
			mode = block.mode;
			halfAngle = block.halfAngle;
		}
		Buffers main = buffers[0] != null ? buffers[0] : own;
		GpuTextureView depth = view.getDepthTextureView();
		Vector4f size = new Vector4f(block.size);
		if (leaning || cloudPlace.w > 0) {
			block.size(own.rays.width, own.rays.height);
			int[] small = area == null ? null : new int[] {area[0] / 4, area[1] / 4,
				Math.min(area[2] / 4 + 2, own.rays.width - area[0] / 4), Math.min(area[3] / 4 + 2, own.rays.height - area[1] / 4)};
			draw(RAYS, RAY, "360 rays", own.rays, first, uniforms(block, back, projection), "S360Look", small,
				new Bind("DepthSampler", depth, Filter.POINT), new Bind("SunSampler", map.getDepthTextureView(), Filter.POINT));
			StageTimes.mark("rays");
			if (cloudPlace.w > 0) {
				// The rays' picture says where the view is open to them.
				block.size(own.clouds.width, own.clouds.height);
				draw(CLOUDS_PASS, RenderPassLayouts.COLOR_ONLY, "360 clouds", own.clouds, first, uniforms(block, back, projection),
					"S360Look", small, new Bind("CloudSampler", clouds.getColorTextureView(), Filter.AROUND),
					new Bind("RaysSampler", own.rays.getColorTextureView(), Filter.POINT));
				StageTimes.mark("clouds");
			}
		}
		block.size.set(size);
		if (waves == null) waves = new Waves();
		draw(FACE, RenderPassLayouts.COLOR_ONLY, "360 look", to, first, uniforms(block, back, projection), "S360Look", area,
			new Bind("InSampler", view.getColorTextureView(), Filter.SMOOTH), new Bind("DepthSampler", depth, Filter.POINT),
			new Bind("SunSampler", map.getDepthTextureView(), Filter.POINT),
			new Bind("CloudSampler", clouds.getColorTextureView(), Filter.AROUND),
			new Bind("CloudsSampler", own.clouds.getColorTextureView(), Filter.SMOOTH),
			new Bind("RaysSampler", own.rays.getColorTextureView(), Filter.POINT),
			new Bind("PastSampler", (main.past != null ? main.past : main.clouds).getColorTextureView(), Filter.SMOOTH),
			new Bind("PastRaysSampler", (main.pastRays != null ? main.pastRays : main.rays).getColorTextureView(), Filter.POINT),
			new Bind("WaveSampler", waves.view, Filter.WAVES),
			new Bind("WeatherSampler", (falling != null ? falling : dry).getColorTextureView(), Filter.SMOOTH));
	}

	/** Bloom over a picture all views are in. */
	void finish(RenderTarget picture, boolean window, StreamConfig config) {
		Buffers own = buffers(window, picture);
		boolean fisheye = !window && config.format == StreamConfig.Format.FISHEYE;
		boolean joined = !window && !fisheye;
		RenderTarget from = picture;
		for (int i = 0; i < own.glow.size(); i++) {
			RenderTarget to = own.glow.get(i);
			glow(GLOW, FLOATS, i == 0 ? 1 : 2, GLOW_SHARE[i], from, to, true, fisheye, joined);
			from = to;
		}
		for (int i = own.glow.size() - 1; i > 0; i--) {
			glow(GLOW_ADD, FLOATS, 3, i == 1 ? 0.92F * GLOW_STRENGTH : 0.92F, own.glow.get(i), own.glow.get(i - 1), i == 1, fisheye, joined);
		}
		glow(GLOW_OVER, RenderPassLayouts.COLOR_ONLY, 4, 1, own.glow.getFirst(), picture, false, fisheye, joined);
		if (!leaning) pastMode.set(0); // Nothing of one world is mirrored in another.
		if (window || own.past == null || !leaning) return;
		glow(GLOW, RenderPassLayouts.COLOR_ONLY, 5, 1, picture, own.past, true, fisheye, joined);
		RenderTarget rays = own.rays;
		own.rays = own.pastRays;
		own.pastRays = rays;
		pastTurn.set(turn);
		pastCamera = camera;
		pastMode.set(mode, halfAngle, 1, 0);
	}

	private void glow(RenderPipeline pipeline, RenderPassLayout layout, int step, float strength, RenderTarget from,
			RenderTarget to, boolean clear, boolean fisheye, boolean joined) {
		GpuBufferSlice block;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			block = upload(Std140Builder.onStack(stack, 32).putVec4(step, strength, fisheye ? 1 : 0, joined ? 1 : 0)
				.putVec4(to.width, to.height, 1F / to.width, 1F / to.height));
		}
		draw(pipeline, layout, "360 glow", to, clear, block, "S360Glow", null,
			new Bind("InSampler", from.getColorTextureView(), Filter.SMOOTH));
	}

	private Buffers buffers(boolean window, RenderTarget picture) {
		int i = window ? 1 : 0;
		Buffers own = buffers[i];
		if (own == null || own.width != picture.width || own.height != picture.height) {
			if (own != null) own.close();
			own = buffers[i] = new Buffers(picture.width, picture.height, window);
			if (!window) pastMode.set(0);
		}
		return own;
	}

	private GpuBufferSlice uniforms(Projector.Block block, Matrix4f back, Matrix4f projection) {
		boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Std140Builder b = Std140Builder.onStack(stack, 31 * 16);
			block.put(b);
			b.putVec4(back.m00(), back.m10(), back.m20(), 0).putVec4(back.m01(), back.m11(), back.m21(), 0)
				.putVec4(back.m02(), back.m12(), back.m22(), 0)
				.putVec4(projection.m22(), projection.m32(), zeroToOne ? 1 : 0, day)
				.putVec4(toMap.m00(), toMap.m10(), toMap.m20(), toMap.m30())
				.putVec4(toMap.m01(), toMap.m11(), toMap.m21(), toMap.m31())
				.putVec4(toMap.m02(), toMap.m12(), toMap.m22(), toMap.m32())
				.putVec4(light).putVec4(lightColor).putVec4(shadeColor).putVec4(cloudPlace).putVec4(cloudColor)
				.putVec4(dusk).putVec4(fog).putVec4(place)
				.putVec4(pastTurn.m00(), pastTurn.m10(), pastTurn.m20(), (float) (camera.x - pastCamera.x))
				.putVec4(pastTurn.m01(), pastTurn.m11(), pastTurn.m21(), (float) (camera.y - pastCamera.y))
				.putVec4(pastTurn.m02(), pastTurn.m12(), pastTurn.m22(), (float) (camera.z - pastCamera.z)).putVec4(pastMode)
				.putVec4(zenith).putVec4(horizon).putVec4(backdrop).putVec4(sun);
			return upload(b);
		}
	}

	private static GpuBufferSlice upload(Std140Builder builder) {
		int alignment = RenderSystem.getDevice().getDeviceInfo().limits().minUniformOffsetAlignment();
		return RenderSystem.getDevice().createCommandEncoder().transientMemory().uploadGpu(builder.get(), alignment,
			GpuBuffer.USAGE_UNIFORM);
	}

	private enum Filter { POINT, SMOOTH, AROUND, WAVES }

	private record Bind(String name, GpuTextureView view, Filter filter) {
	}

	private static void draw(RenderPipeline pipeline, RenderPassLayout layout, String name, RenderTarget to, boolean clear,
			GpuBufferSlice uniforms, String block, int @Nullable [] area, Bind... binds) {
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		try (RenderPass pass = encoder.createRenderPass(() -> name, layout, to.getColorTextureView(),
				clear ? Optional.of(BLACK) : Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
			pass.setUniform(block, uniforms);
			for (Bind bind : binds) {
				SamplerCache samplers = RenderSystem.getSamplerCache();
				pass.setUniform(bind.name, bind.view, bind.filter.ordinal() >= Filter.AROUND.ordinal()
						? samplers.getRepeat(FilterMode.LINEAR, bind.filter == Filter.WAVES)
					: samplers.getClampToEdge(bind.filter == Filter.SMOOTH ? FilterMode.LINEAR : FilterMode.NEAREST));
			}
			if (area != null) pass.enableScissor(area[0], area[1], area[2], area[3]);
			pass.draw(3, 1, 0, 0);
		}
	}

	/** Gives the memory back when the look or the stream is switched off. */
	void release() {
		lighting = false;
		leaning = false;
		if (waves != null) waves.close();
		waves = null;
		ownSky = false;
		active = false;
		freeWeather();
		if (dry != null) dry.destroyBuffers();
		dry = null;
		for (int i = 0; i < buffers.length; i++) {
			if (buffers[i] != null) buffers[i].close();
			buffers[i] = null;
		}
		if (sunMap != null) sunMap.destroyBuffers();
		sunMap = null;
		if (clouds != null) clouds.destroyBuffers();
		clouds = null;
	}
}
