package com.streamer360.capture;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;

/** The full-screen passes between a rendered view and the finished picture. The numbers match the shaders'. */
final class Projector {
	private static final int EQUIRECT = 1;
	private static final int FISHEYE = 2;
	private static final int WINDOW = 3;
	private static final int SHARPEN_BELOW = Integer.getInteger("s360.sharpenBelow", 100);
	private static final int BLOCK_SIZE = 8 * 16;
	private static final Vector4f BLACK = new Vector4f(0, 0, 0, 1);

	private static final RenderPipeline FACE = pipeline("project_face");
	private static final RenderPipeline PICTURE = pipeline("show_picture");

	private static RenderPipeline pipeline(String name) {
		return RenderPipeline.builder()
			.withLocation(Streamer360.id("pipeline/" + name))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Streamer360.id("core/" + name))
			.withBindGroupLayout(BindGroupLayout.builder().withUniform("S360", UniformType.UNIFORM_BUFFER)
				.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.build();
	}

	/** Puts the part of the picture that this view sees into it. */
	void project(Face face, GpuTextureView view, RenderTarget picture, StreamConfig config, boolean first) {
		draw(FACE, "360 face", view, picture, block(face, picture, config), first, area(face, config, picture.width, picture.height));
	}

	Block block(Face face, RenderTarget picture, StreamConfig config) {
		Block block = new Block();
		block.mode = mode(config);
		block.halfAngle = halfAngle(config);
		// A view finer than the picture is averaged down, not skipped through; a coarser one is sharpened as it is enlarged.
		block.samples = config.renderScale > 100 ? 2 : config.renderScale < SHARPEN_BELOW ? 0 : 1;
		block.face(face);
		block.size(picture.width, picture.height);
		return block;
	}

	/** The same for the player's own view in the window. */
	void projectView(Face face, GpuTextureView view, RenderTarget window, Matrix4f playerView, Matrix4f playerProjection,
			Matrix4f surroundings, boolean first) {
		draw(FACE, "360 window from face", view, window, viewBlock(face, window, playerView, playerProjection, surroundings), first);
	}

	Block viewBlock(Face face, RenderTarget window, Matrix4f playerView, Matrix4f playerProjection, Matrix4f surroundings) {
		Block block = new Block();
		block.mode = WINDOW;
		block.samples = 1;
		block.face(face);
		block.size(window.width, window.height);
		block.window(playerView, playerProjection, surroundings);
		return block;
	}

	/** The first rows of a traced picture are one already: they are scaled, trimmed to the circle and turned the way video is stored. */
	void finish(RenderTarget traced, int rows, RenderTarget picture, StreamConfig config) {
		Block block = new Block();
		block.samples = config.format == StreamConfig.Format.FISHEYE ? 1 : 0;
		block.size(picture.width, picture.height);
		block.bounds.set(0, 0, 1, (float) rows / traced.height);
		block.first.set(1, 1, -1, 0);
		draw(PICTURE, "360 finish", traced.getColorTextureView(), picture, block, true);
	}

	/** The player's own view, which was traced after the surroundings. */
	void showStrip(RenderTarget traced, int width, int height, RenderTarget window) {
		Block block = new Block();
		block.size(window.width, window.height);
		block.bounds.set(0, (float) (traced.height - height) / traced.height, (float) width / traced.width,
			(float) height / traced.height);
		block.first.set(1, 1, 1, 0);
		draw(PICTURE, "360 window", traced.getColorTextureView(), window, block, true);
	}

	/** The whole picture in the window, with bars where its shape differs. */
	void showIn(RenderTarget window, RenderTarget picture) {
		Block block = new Block();
		block.size(window.width, window.height);
		block.bounds.set(0, 0, 1, 1);
		float windowShape = (float) window.width / window.height;
		float pictureShape = (float) picture.width / picture.height;
		block.first.set(Math.max(1, windowShape / pictureShape), Math.max(1, pictureShape / windowShape), -1, 0);
		draw(PICTURE, "360 preview", picture.getColorTextureView(), window, block, true);
	}

	private static int mode(StreamConfig config) {
		return config.format == StreamConfig.Format.FISHEYE ? FISHEYE : EQUIRECT;
	}

	private static float halfAngle(StreamConfig config) {
		return (float) Math.toRadians(config.fisheyeFov / 2.0);
	}

	private record AreaKey(int face, int mode, float halfAngle, int width, int height) {
	}

	private final Map<AreaKey, int[]> areas = new HashMap<>();

	/** The rectangle of the picture that this view's part lies in, x, y, width and height, so the rest is not gone through. */
	int[] area(Face face, StreamConfig config, int width, int height) {
		if (areas.size() > 64) areas.clear();
		return areas.computeIfAbsent(new AreaKey(face.index(), mode(config), halfAngle(config), width, height), key -> {
			final int steps = 64;
			float left = 1, right = -1, low = 1, high = -1;
			Vector3f d = new Vector3f();
			for (int i = 0; i <= steps; i++) {
				for (int j = 0; j <= steps; j++) {
					d.set(face.forward()).fma(2F * i / steps - 1, face.right()).fma(2F * j / steps - 1, face.up()).normalize();
					float x;
					float y;
					if (key.mode == EQUIRECT) {
						x = (float) (Math.atan2(d.x, -d.z) / Math.PI);
						y = (float) (Math.asin(d.y) / (Math.PI / 2));
					} else {
						float flat = Math.max((float) Math.hypot(d.x, d.z), 1e-6F);
						float r = Math.min((float) Math.acos(Math.clamp(d.y, -1, 1)) / key.halfAngle, 1);
						x = d.x / flat * r;
						y = d.z / flat * r;
					}
					left = Math.min(left, x);
					right = Math.max(right, x);
					low = Math.min(low, y);
					high = Math.max(high, y);
				}
			}
			// The view behind lies across both ends of an equirectangular picture; the poles touch its whole width.
			if (key.mode == EQUIRECT && (face.index() == 2 || face.index() >= Face.TOP)) {
				left = -1;
				right = 1;
				if (face.index() == Face.TOP) high = 1;
				if (face.index() == Face.BOTTOM) low = -1;
			}
			// Between the points looked at, an edge can bulge a little further.
			int margin = 4 + Math.max(width, height) / 500;
			int x0 = Math.max(0, (int) ((left + 1) / 2 * width) - margin);
			int x1 = Math.min(width, (int) ((right + 1) / 2 * width) + margin);
			int y0 = Math.max(0, (int) ((1 - high) / 2 * height) - margin);
			int y1 = Math.min(height, (int) ((1 - low) / 2 * height) + margin);
			return new int[] {x0, y0, x1 - x0, y1 - y0};
		});
	}

	private static void draw(RenderPipeline pipeline, String name, GpuTextureView source, RenderTarget target, Block block,
			boolean clear) {
		draw(pipeline, name, source, target, block, clear, null);
	}

	private static void draw(RenderPipeline pipeline, String name, GpuTextureView source, RenderTarget target, Block block,
			boolean clear, int @Nullable [] area) {
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		GpuBufferSlice uniforms = block.upload(encoder);
		try (RenderPass pass = encoder.createRenderPass(() -> name, RenderPassLayouts.COLOR_ONLY,
				target.getColorTextureView(), clear ? Optional.of(BLACK) : Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
			pass.setUniform("S360", uniforms);
			pass.setUniform("InSampler", source, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			if (area != null) pass.enableScissor(area[0], area[1], area[2], area[3]);
			pass.draw(3, 1, 0, 0);
		}
	}

	static final class Block {
		int mode;
		int face;
		int samples;
		float halfAngle;
		final Vector4f size = new Vector4f();
		final Vector4f bounds = new Vector4f();
		/** The view's axes, or those of the player's view; which depends on the pass. */
		final Vector4f first = new Vector4f();
		final Vector4f second = new Vector4f();
		final Vector4f third = new Vector4f();
		final Vector4f windowRight = new Vector4f();
		final Vector4f windowUp = new Vector4f();

		void size(int width, int height) {
			size.set(width, height, 1F / width, 1F / height);
		}

		void face(Face f) {
			face = f.index();
			bounds.set(f.left(), f.bottom(), f.rightEdge() - f.left(), f.top() - f.bottom());
			axis(first, f.right());
			axis(second, f.up());
			axis(third, f.forward());
		}

		private static void axis(Vector4f to, Vector3fc from) {
			to.set(from.x(), from.y(), from.z(), to.w);
		}

		/** Which way each edge of the window looks, in the space of the picture. The forward axis goes into w. */
		void window(Matrix4f playerView, Matrix4f projection, Matrix4f surroundings) {
			Matrix4f toPicture = new Matrix4f(surroundings).mul(new Matrix4f(playerView).invert());
			Vector3f right = toPicture.transformDirection(new Vector3f(1 / projection.m00(), 0, 0));
			Vector3f up = toPicture.transformDirection(new Vector3f(0, 1 / projection.m11(), 0));
			Vector3f forward = toPicture.transformDirection(new Vector3f(0, 0, -1));
			windowRight.set(right, forward.x);
			windowUp.set(up, forward.y);
			first.w = forward.z;
		}

		Std140Builder put(Std140Builder builder) {
			return builder.putVec4(mode, halfAngle, face, samples).putVec4(size).putVec4(bounds).putVec4(first).putVec4(second)
				.putVec4(third).putVec4(windowRight).putVec4(windowUp);
		}

		GpuBufferSlice upload(CommandEncoder encoder) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				Std140Builder builder = put(Std140Builder.onStack(stack, BLOCK_SIZE));
				int alignment = RenderSystem.getDevice().getDeviceInfo().limits().minUniformOffsetAlignment();
				return encoder.transientMemory().uploadGpu(builder.get(), alignment, GpuBuffer.USAGE_UNIFORM);
			}
		}
	}
}
