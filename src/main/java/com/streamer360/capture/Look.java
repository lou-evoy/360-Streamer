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
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * Minecraft's own look with sun shadows, solid clouds, godrays and bloom. The world is drawn as ever; everything here is
 * worked out for the pixels of the finished picture, so it costs the same however many views there are and shows no seams.
 */
public final class Look {
	/** Blocks from the camera to the edge of the sun map, and how deep it reaches either way. */
	private static final float REACH = 112;
	private static final float DEEP = 320;
	private static final int MAP_SIZE = 3072;
	private static final double FAR_MOVE = 2;
	private static final long OLD_NANOS = 150_000_000L;
	/** How far the path of the sun leans to the south, in degrees. */
	public static final float LEAN = 35;
	private static final float SOUTH = (float) Math.sin(Math.toRadians(LEAN));
	private static final float UP = (float) Math.cos(Math.toRadians(LEAN));
	/** Blocks along the side of one cell of the clouds' pattern, twice the game's, and points of the distances in it. */
	private static final int CELL = 24;
	private static final int POINTS = 4;
	private static final int GLOW_LEVELS = 6;
	private static final float GLOW_STRENGTH = 0.27F;
	private static final Vector4f BLACK = new Vector4f(0, 0, 0, 1);
	private static final Identifier CLOUDS = Identifier.withDefaultNamespace("textures/environment/clouds.png");

	private static final RenderPassLayout FLOATS = RenderPassLayout.simple("360 Glow", GpuFormat.RG11B10_FLOAT);
	private static final RenderPassLayout RAY = RenderPassLayout.simple("360 Rays", GpuFormat.RG16_FLOAT);
	private static final RenderPipeline FACE = pipeline("look_face", "S360Look", ColorTargetState.DEFAULT, "InSampler",
		"DepthSampler", "SunSampler", "CloudSampler", "CloudsSampler", "RaysSampler");
	private static final RenderPipeline CLOUDS_PASS = pipeline("look_clouds", "S360Look", ColorTargetState.DEFAULT, "CloudSampler");
	private static final RenderPipeline RAYS = pipeline("look_rays", "S360Look", ColorTargetState.DEFAULT, "DepthSampler",
		"SunSampler");
	private static final RenderPipeline GLOW = pipeline("look_glow", "S360Glow", ColorTargetState.DEFAULT, "InSampler");
	private static final RenderPipeline GLOW_ADD = pipeline("look_glow", "S360Glow",
		new ColorTargetState(BlendFunction.ADDITIVE), "InSampler");
	/** Light over light never gets brighter than white. The alpha, where the glow began, becomes solid again. */
	private static final RenderPipeline GLOW_OVER = pipeline("look_glow", "S360Glow",
		new ColorTargetState(new BlendFunction(BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_COLOR, BlendFactor.ONE, BlendFactor.ZERO)),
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
		final RenderTarget rays;
		final RenderTarget clouds;
		final List<RenderTarget> glow = new ArrayList<>();

		Buffers(int width, int height) {
			this.width = width;
			this.height = height;
			rays = new TextureTarget("360 rays", Math.max(1, width / 4), Math.max(1, height / 4), GpuFormat.RG16_FLOAT, null);
			clouds = new TextureTarget("360 clouds", Math.max(1, width / 2), Math.max(1, height / 2), GpuFormat.RGBA8_UNORM, null);
			for (int i = 0, shrink = 4; i < GLOW_LEVELS; i++, shrink *= 2) {
				glow.add(new TextureTarget("360 glow", Math.max(1, width / shrink), Math.max(1, height / shrink),
					GpuFormat.RG11B10_FLOAT, null));
			}
		}

		void close() {
			rays.destroyBuffers();
			clouds.destroyBuffers();
			glow.forEach(RenderTarget::destroyBuffers);
		}
	}

	private static final Vector3f towardsLight = new Vector3f(0, 1, 0);
	private static boolean lighting;
	private static boolean leaning;

	private final @Nullable Buffers[] buffers = new Buffers[2];
	private @Nullable RenderTarget sunMap;
	private @Nullable RenderTarget clouds;
	private int cloudCells;
	private float day;
	private boolean drewLast;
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

	/** Reads the sky; gives back the view to draw the sun map with, or null when the last one still serves. */
	@Nullable SunView begin(LevelRenderState state) {
		readSky(state);
		readClouds(state);
		lighting = light.w > 0;
		if (!lighting) return null;
		Vec3 camera = state.cameraRenderState.pos;
		Object world = Minecraft.getInstance().level;
		boolean keep = sunMap != null && drewLast && world == level && System.nanoTime() - drawnAt < OLD_NANOS
			&& camera.distanceToSqr(drawnFrom) < FAR_MOVE * FAR_MOVE;
		drewLast = !keep;
		if (keep) {
			Vec3 moved = camera.subtract(drawnFrom);
			toMap.set(drawnWith).translate((float) moved.x, (float) moved.y, (float) moved.z);
			return null;
		}
		if (sunMap == null) sunMap = new FaceTarget("360 Streamer sun", MAP_SIZE, MAP_SIZE);
		level = world;
		drawnAt = System.nanoTime();
		drawnFrom = camera;

		Vector3f travel = new Vector3f(light.x, light.y, light.z).negate();
		Matrix4f view = new Matrix4f().setLookAlong(travel, new Vector3f(0, 0, 1));
		// Moved by whole points of the map only, or every edge would crawl as the camera moves.
		double point = 2.0 * REACH / MAP_SIZE;
		double x = view.m00() * camera.x + view.m10() * camera.y + view.m20() * camera.z;
		double y = view.m01() * camera.x + view.m11() * camera.y + view.m21() * camera.z;
		float dx = (float) (x - Math.floor(x / point) * point);
		float dy = (float) (y - Math.floor(y / point) * point);
		boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
		// Like the game's own: what is near has the larger depth.
		Matrix4f projection = new Matrix4f().setOrtho(-REACH - dx, REACH - dx, -REACH - dy, REACH - dy, DEEP, -DEEP, zeroToOne);
		Matrix4f culling = new Matrix4f().setOrtho(-REACH - dx, REACH - dx, -REACH - dy, REACH - dy, -DEEP, DEEP);
		drawnWith.identity().translate(0.5F, 0.5F, zeroToOne ? 0 : 0.5F).scale(0.5F, 0.5F, zeroToOne ? 1 : 0.5F)
			.mul(projection).mul(view);
		toMap.set(drawnWith);
		Vector3f right = new Vector3f(view.m00(), view.m10(), view.m20());
		Vector3f up = new Vector3f(view.m01(), view.m11(), view.m21());
		return new SunView(new Face(Face.SUN, right, up, travel, MAP_SIZE, MAP_SIZE, -1, 1, -1, 1), view, projection, culling);
	}

	RenderTarget sunMap() {
		return sunMap;
	}

	private void readSky(LevelRenderState state) {
		var sky = state.skyRenderState;
		light.set(0, 1, 0, 0);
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
			lightColor.set(1.34F + 0.10F * low, 1.27F - 0.12F * low, 1.14F - 0.34F * low, (0.85F + 0.85F * low) * strength);
			shadeColor.set(0.66F, 0.74F, 0.85F, REACH);
		} else {
			lightColor.set(1.10F, 1.20F, 1.38F, 0.16F * strength);
			shadeColor.set(0.70F, 0.76F, 0.88F, REACH);
		}
	}

	private static float smooth(float from, float to, float value) {
		float t = Math.clamp((value - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}

	private void readClouds(LevelRenderState state) {
		if (clouds == null) loadClouds();
		int argb = state.cloudColor;
		cloudColor.set((argb >> 16 & 255) / 255F, (argb >> 8 & 255) / 255F, (argb & 255) / 255F, cloudCells * CELL);
		cloudPlace.set(0, 0, 0, 0);
		if ((argb >>> 24) == 0 || cloudCells == 0) return;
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
		GpuTextureView depth = view.getDepthTextureView();
		Vector4f size = new Vector4f(block.size);
		if (first && cloudPlace.w > 0) {
			block.size(own.clouds.width, own.clouds.height);
			draw(CLOUDS_PASS, RenderPassLayouts.COLOR_ONLY, "360 clouds", own.clouds, true, uniforms(block, back, projection),
				"S360Look", null, new Bind("CloudSampler", clouds.getColorTextureView(), Filter.AROUND));
			StageTimes.mark("clouds");
		}
		if (light.w > 0) {
			block.size(own.rays.width, own.rays.height);
			int[] small = area == null ? null : new int[] {area[0] / 4, area[1] / 4,
				Math.min(area[2] / 4 + 2, own.rays.width - area[0] / 4), Math.min(area[3] / 4 + 2, own.rays.height - area[1] / 4)};
			draw(RAYS, RAY, "360 rays", own.rays, first, uniforms(block, back, projection), "S360Look", small,
				new Bind("DepthSampler", depth, Filter.POINT), new Bind("SunSampler", map.getDepthTextureView(), Filter.POINT));
			StageTimes.mark("rays");
		}
		block.size.set(size);
		draw(FACE, RenderPassLayouts.COLOR_ONLY, "360 look", to, first, uniforms(block, back, projection), "S360Look", area,
			new Bind("InSampler", view.getColorTextureView(), Filter.SMOOTH), new Bind("DepthSampler", depth, Filter.POINT),
			new Bind("SunSampler", map.getDepthTextureView(), Filter.POINT),
			new Bind("CloudSampler", clouds.getColorTextureView(), Filter.AROUND),
			new Bind("CloudsSampler", own.clouds.getColorTextureView(), Filter.SMOOTH),
			new Bind("RaysSampler", own.rays.getColorTextureView(), Filter.POINT));
	}

	/** Bloom over a picture all views are in. */
	void finish(RenderTarget picture, boolean window, StreamConfig config) {
		Buffers own = buffers(window, picture);
		boolean fisheye = !window && config.format == StreamConfig.Format.FISHEYE;
		boolean joined = !window && !fisheye;
		RenderTarget from = picture;
		for (int i = 0; i < own.glow.size(); i++) {
			RenderTarget to = own.glow.get(i);
			glow(GLOW, FLOATS, i == 0 ? 1 : 2, 1, from, to, true, fisheye, joined);
			from = to;
		}
		for (int i = own.glow.size() - 1; i > 0; i--) {
			glow(GLOW_ADD, FLOATS, 3, i == 1 ? 0.92F * GLOW_STRENGTH : 0.92F, own.glow.get(i), own.glow.get(i - 1), i == 1, fisheye, joined);
		}
		glow(GLOW_OVER, RenderPassLayouts.COLOR_ONLY, 4, 1, own.glow.getFirst(), picture, false, fisheye, joined);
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
			own = buffers[i] = new Buffers(picture.width, picture.height);
		}
		return own;
	}

	private GpuBufferSlice uniforms(Projector.Block block, Matrix4f back, Matrix4f projection) {
		boolean zeroToOne = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Std140Builder b = Std140Builder.onStack(stack, 20 * 16);
			block.put(b);
			b.putVec4(back.m00(), back.m10(), back.m20(), 0).putVec4(back.m01(), back.m11(), back.m21(), 0)
				.putVec4(back.m02(), back.m12(), back.m22(), 0)
				.putVec4(projection.m22(), projection.m32(), zeroToOne ? 1 : 0, day)
				.putVec4(toMap.m00(), toMap.m10(), toMap.m20(), toMap.m30())
				.putVec4(toMap.m01(), toMap.m11(), toMap.m21(), toMap.m31())
				.putVec4(toMap.m02(), toMap.m12(), toMap.m22(), toMap.m32())
				.putVec4(light).putVec4(lightColor).putVec4(shadeColor).putVec4(cloudPlace).putVec4(cloudColor);
			return upload(b);
		}
	}

	private static GpuBufferSlice upload(Std140Builder builder) {
		int alignment = RenderSystem.getDevice().getDeviceInfo().limits().minUniformOffsetAlignment();
		return RenderSystem.getDevice().createCommandEncoder().transientMemory().uploadGpu(builder.get(), alignment,
			GpuBuffer.USAGE_UNIFORM);
	}

	private enum Filter { POINT, SMOOTH, AROUND }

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
				pass.setUniform(bind.name, bind.view, bind.filter == Filter.AROUND ? samplers.getRepeat(FilterMode.LINEAR)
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
