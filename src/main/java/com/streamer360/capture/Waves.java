package com.streamer360.capture;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.util.Random;
import org.lwjgl.system.MemoryUtil;

/**
 * A tile of water waves for include/look_water.glsl, the sum of many in all directions, so there is no grid in it. Holds
 * their slope, the mean square of the slope and their height. The square lets the smaller copies, for water far away, say how
 * rough what they average away is.
 */
final class Waves {
	private static final int SIZE = 256;
	private static final int LEVELS = 8;
	private static final int COUNT = 90;

	private final GpuTexture texture;
	final GpuTextureView view;

	Waves() {
		texture = RenderSystem.getDevice().createTexture("360 Streamer waves", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
			GpuFormat.RGBA16_FLOAT, SIZE, SIZE, 1, LEVELS);
		view = RenderSystem.getDevice().createTextureView(texture);
		float[] level = make();
		for (int i = 0, size = SIZE; i < LEVELS; i++, size /= 2) {
			ByteBuffer data = MemoryUtil.memAlloc(size * size * 8);
			try {
				for (float value : level) data.putShort(Float.floatToFloat16(value));
				RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data.flip(), i, 0, 0, 0, size, size);
			} finally {
				MemoryUtil.memFree(data);
			}
			level = halved(level, size);
		}
	}

	private static float[] make() {
		float[] sine = new float[SIZE];
		for (int i = 0; i < SIZE; i++) sine[i] = (float) Math.sin(2 * Math.PI * i / SIZE);
		float[] height = new float[SIZE * SIZE];
		Random random = new Random(11);
		double power = 0;
		for (int i = 0; i < COUNT; i++) {
			// Evenly over the octaves from 3 to 30 waves across the tile, more of them along one way than across it.
			double k = 3 * Math.pow(10, (i + random.nextDouble()) / COUNT);
			double angle = random.nextGaussian() * 0.75 + (random.nextBoolean() ? Math.PI : 0);
			int kx = (int) Math.round(Math.cos(angle) * k);
			int ky = (int) Math.round(Math.sin(angle) * k);
			int phase = random.nextInt(SIZE);
			float strength = (float) Math.pow(Math.max(Math.hypot(kx, ky), 2), -1.35);
			power += strength * strength / 2;
			for (int y = 0; y < SIZE; y++) {
				for (int x = 0; x < SIZE; x++) height[y * SIZE + x] += strength * sine[kx * x + ky * y + phase & SIZE - 1];
			}
		}
		// Real waves have narrower crests than troughs.
		float scale = (float) (0.55 / Math.sqrt(power));
		for (int i = 0; i < height.length; i++) height[i] = (float) Math.exp(height[i] * scale);
		float[] texels = new float[SIZE * SIZE * 4];
		double square = 0;
		for (int y = 0; y < SIZE; y++) {
			for (int x = 0; x < SIZE; x++) {
				float dx = height[y * SIZE + (x + 1 & SIZE - 1)] - height[y * SIZE + (x - 1 & SIZE - 1)];
				float dy = height[(y + 1 & SIZE - 1) * SIZE + x] - height[(y - 1 & SIZE - 1) * SIZE + x];
				int at = (y * SIZE + x) * 4;
				texels[at] = dx;
				texels[at + 1] = dy;
				texels[at + 3] = height[y * SIZE + x];
				square += dx * dx + dy * dy;
			}
		}
		float even = (float) (1 / Math.sqrt(square / (SIZE * SIZE)));
		for (int at = 0; at < texels.length; at += 4) {
			texels[at] *= even;
			texels[at + 1] *= even;
			texels[at + 2] = texels[at] * texels[at] + texels[at + 1] * texels[at + 1];
		}
		return texels;
	}

	private static float[] halved(float[] from, int size) {
		int half = size / 2;
		float[] to = new float[half * half * 4];
		for (int y = 0; y < half; y++) {
			for (int x = 0; x < half; x++) {
				for (int c = 0; c < 4; c++) {
					int at = (y * 2 * size + x * 2) * 4 + c;
					to[(y * half + x) * 4 + c] = (from[at] + from[at + 4] + from[at + size * 4] + from[at + size * 4 + 4]) / 4;
				}
			}
		}
		return to;
	}

	void close() {
		view.close();
		texture.close();
	}
}
