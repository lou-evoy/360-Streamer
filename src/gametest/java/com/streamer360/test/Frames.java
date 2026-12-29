package com.streamer360.test;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.streamer360.Streamer360;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.stream.IntStream;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;

/** Takes the streamed picture of many frames in a row, without one left out, and the time each frame takes. */
public final class Frames {
	/** Frames drawn before the first one kept, with the movement already going on. */
	private static final int LEAD = 6;

	/** Puts the player where frame {@code i} is seen from; the first ones have numbers below 0. */
	interface Move {
		void to(Minecraft minecraft, int i);
	}

	/** Pictures of one series, their first row at the top: brightness from 0 to 255, and all four channels of some. */
	static final class Series {
		final int width;
		final int height;
		final byte[][] light;
		final byte[][] colours;
		final long[] times;
		/** The left and upper end of the part of the picture that was taken. */
		final int left;
		final int upper;

		private final GpuBuffer[] buffers;
		private final Move move;
		private int next = -LEAD;
		private volatile boolean done;
		private volatile String problem;

		private Series(int left, int upper, int width, int height, int count, Move move) {
			this.left = left;
			this.upper = upper;
			this.width = width;
			this.height = height;
			this.move = move;
			light = new byte[count][];
			colours = new byte[count][];
			times = new long[count];
			buffers = new GpuBuffer[count];
		}

		int count() {
			return light.length;
		}

		int light(int frame, int x, int y) {
			return light[frame][y * width + x] & 255;
		}

		int colour(int frame, int x, int y, int channel) {
			return colours[frame][(y * width + x) * 4 + channel] & 255;
		}

		double milliseconds() {
			return count() < 2 ? 0 : (times[count() - 1] - times[0]) / 1e6 / (count() - 1);
		}

		private void read(boolean allColours) {
			for (int i = 0; i < buffers.length; i++) {
				try (GpuBufferSlice.MappedView view = buffers[i].map(true, false)) {
					ByteBuffer data = view.data();
					byte[] all = new byte[width * height * 4];
					data.get(0, all);
					byte[] grey = new byte[width * height];
					IntStream.range(0, height).parallel().forEach(y -> {
						for (int j = y * width, end = j + width; j < end; j++) {
							grey[j] = (byte) (((all[j * 4] & 255) * 54 + (all[j * 4 + 1] & 255) * 183 + (all[j * 4 + 2] & 255) * 19) >> 8);
						}
					});
					light[i] = grey;
					if (allColours || i == 0) colours[i] = all;
				}
				buffers[i].close();
			}
		}
	}

	private static volatile Series series;
	private static boolean allColours;
	private static volatile long[] ends;
	private static int ended;

	private Frames() {
	}

	public static void begin(Minecraft minecraft) {
		long[] times = ends;
		if (times != null && ended < times.length) times[ended++] = System.nanoTime();
		Series s = series;
		if (s != null && s.move != null && s.next < s.count() && minecraft.player != null) s.move.to(minecraft, s.next);
	}

	public static void drawn() {
		Series s = series;
		if (s == null || s.next >= s.count()) return;
		RenderTarget picture = Streamer360.capture().picture();
		if (picture == null || picture.width < s.left + s.width || picture.height < s.upper + s.height) {
			s.problem = "The picture changed its size or went away";
			s.next = s.count();
			s.done = true;
			return;
		}
		int i = s.next++;
		if (i < 0) return;
		s.times[i] = System.nanoTime();
		RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(picture.getColorTexture(), s.buffers[i], 0L, 0, s.left, s.upper, s.width, s.height);
		boolean colours = allColours;
		// Read after the last one only, so that the frames come as fast as in play.
		if (i == s.count() - 1) RenderSystem.queueFencedTask(() -> {
			s.read(colours);
			s.done = true;
		});
	}

	static Series take(ClientGameTestContext context, int count, boolean colours, Move move) {
		return take(context, count, colours, move, null);
	}

	/** {@code area}: x, y, width and height of the part to take, or null for all; long series need a small one. */
	static Series take(ClientGameTestContext context, int count, boolean colours, Move move, int[] area) {
		Series s = context.computeOnClient(minecraft -> {
			RenderTarget picture = Streamer360.capture().picture();
			if (picture == null) throw new AssertionError("There is no picture");
			Series made = area == null ? new Series(0, 0, picture.width, picture.height, count, move)
				: new Series(area[0], area[1], area[2], area[3], count, move);
			for (int i = 0; i < count; i++) {
				made.buffers[i] = RenderSystem.getDevice().createBuffer(() -> "Look test", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
					(long) made.width * made.height * 4);
			}
			allColours = colours;
			series = made;
			return made;
		});
		context.waitFor(minecraft -> s.done, 20 * 60);
		series = null;
		if (s.problem != null) throw new AssertionError(s.problem);
		return s;
	}

	/** Milliseconds each frame takes while so many ticks go by, the shortest first. */
	static double[] times(ClientGameTestContext context, int ticks) {
		context.runOnClient(minecraft -> {
			ended = 0;
			ends = new long[100_000];
		});
		context.waitTicks(ticks);
		return context.computeOnClient(minecraft -> {
			double[] result = IntStream.range(1, ended).mapToDouble(i -> (ends[i] - ends[i - 1]) / 1e6).toArray();
			ends = null;
			Arrays.sort(result);
			return result;
		});
	}
}
