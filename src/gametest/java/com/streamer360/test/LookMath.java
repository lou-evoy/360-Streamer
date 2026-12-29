package com.streamer360.test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** What the look tests measure in pictures. Rows count from the top, brightness goes from 0 to 255. */
final class LookMath {
	private LookMath() {
	}

	/**
	 * How much each pixel changes from one frame to the next: on average, what one in a thousand exceeds, and the share of
	 * pixels that go up and down again (at least two turns). {@code turns} is the size of the swing at each pixel.
	 */
	record Change(double mean, double high, double flicker, long pixels, byte[] turns) {
		@Override
		public String toString() {
			return String.format("mean %.3f, 99.9%% %.0f, flicker %.4f%% of %.1f Mpx", mean, high, flicker * 100, pixels / 1e6);
		}
	}

	/** {@code left}: pixels not to look at, or null. A swing smaller than {@code least} does not count as flicker. */
	static Change change(byte[][] light, int width, int height, boolean[] left, int least) {
		byte[] turns = new byte[width * height];
		long[][] rows = IntStream.range(0, height).parallel().mapToObj(y -> {
			long[] sums = new long[258];
			for (int j = y * width, end = j + width; j < end; j++) {
				if (left != null && left[j]) continue;
				int count = 0;
				int swing = 0;
				int way = 0;
				// The last place it came to rest or turned: small steps the same way add up.
				int from = light[0][j] & 255;
				for (int t = 1; t < light.length; t++) {
					int now = light[t][j] & 255;
					sums[Math.abs(now - (light[t - 1][j] & 255))]++;
					int step = now - from;
					if (way * step > 0) from = now;
					else if (Math.abs(step) >= least) {
						if (way != 0) {
							count++;
							swing = Math.max(swing, Math.abs(step));
						}
						way = Integer.signum(step);
						from = now;
					}
				}
				sums[257]++;
				if (count < 2) continue;
				sums[256]++;
				turns[j] = (byte) swing;
			}
			return sums;
		}).toArray(long[][]::new);
		long[] all = new long[258];
		for (long[] row : rows) for (int i = 0; i < all.length; i++) all[i] += row[i];
		long count = 0;
		double sum = 0;
		for (int i = 0; i < 256; i++) {
			count += all[i];
			sum += (double) i * all[i];
		}
		int high = 255;
		for (long above = 0; high > 0 && (above += all[high]) <= count / 1000; high--) { }
		return new Change(sum / Math.max(count, 1), high, (double) all[256] / Math.max(all[257], 1), all[257], turns);
	}

	/**
	 * The share of pixels, in percent, that change by more than {@code by} from each frame to the next. A frame that took
	 * longer than most is let off in proportion, as the sun went further.
	 */
	record Course(double median, double worst, double[] shares) {
		@Override
		public String toString() {
			int at = 0;
			for (int i = 0; i < shares.length; i++) if (shares[i] > shares[at]) at = i;
			StringBuilder around = new StringBuilder();
			for (int i = Math.max(0, at - 4); i < Math.min(shares.length, at + 5); i++) around.append(String.format(" %.2f", shares[i]));
			return String.format("%d frames, median %.3f%%, worst %.3f%% (around it%s)", shares.length + 1, median, worst, around);
		}
	}

	static Course course(Frames.Series s, boolean[] left, int by) {
		int count = s.count() - 1;
		double[] shares = new double[count];
		double[] took = new double[count];
		for (int t = 0; t < count; t++) took[t] = s.times[t + 1] - s.times[t];
		double usual = median(took);
		long pixels = IntStream.range(0, left.length).filter(j -> !left[j]).count();
		IntStream.range(0, count).parallel().forEach(t -> {
			byte[] a = s.light[t];
			byte[] b = s.light[t + 1];
			int changed = 0;
			for (int j = 0; j < a.length; j++) if (!left[j] && Math.abs((a[j] & 255) - (b[j] & 255)) > by) changed++;
			shares[t] = 100.0 * changed / Math.max(pixels, 1) / Math.max(1, took[t] / usual);
		});
		return new Course(median(shares), java.util.Arrays.stream(shares).max().orElse(0), shares);
	}

	private static double median(double[] values) {
		double[] sorted = values.clone();
		java.util.Arrays.sort(sorted);
		return sorted[sorted.length / 2];
	}

	/** The part of a mask for the whole picture that belongs to a series of a part of it. */
	static boolean[] part(boolean[] whole, int width, Frames.Series s) {
		boolean[] result = new boolean[s.width * s.height];
		for (int j = 0; j < result.length; j++) result[j] = whole[(s.upper + j / s.width) * width + s.left + j % s.width];
		return result;
	}

	/** Where there are clouds high in a dry sky by day, well within their edges: less blue than the sky. */
	static boolean[] clouds(Frames.Series s, double fov) {
		int size = s.width;
		double radius = 60 / (fov / 2) * size / 2;
		boolean[] result = new boolean[size * size];
		IntStream.range(0, size).parallel().forEach(y -> {
			for (int x = 0; x < size; x++) {
				if (Math.hypot(x - size / 2.0, y - size / 2.0) > radius) continue;
				boolean all = true;
				for (int v = -24; v <= 24 && all; v += 24) {
					for (int u = -24; u <= 24 && all; u += 24) all = s.colour(0, x + u, y + v, 2) - s.colour(0, x + u, y + v, 0) < 45;
				}
				result[y * size + x] = all;
			}
		});
		return result;
	}

	/** The share of the given pixels, in percent, that stand out from those around them, as drops of rain do. */
	static double drops(Frames.Series s, boolean[] where) {
		int size = s.width;
		long[] sums = IntStream.range(0, size).parallel().mapToObj(y -> {
			long[] row = new long[2];
			for (int x = 0; x < size; x++) {
				if (!where[y * size + x]) continue;
				row[0]++;
				double around = (s.light(0, x - 12, y) + s.light(0, x + 12, y) + s.light(0, x, y - 12) + s.light(0, x, y + 12)) / 4.0;
				if (Math.abs(s.light(0, x, y) - around) > 3) row[1]++;
			}
			return row;
		}).reduce(new long[2], (a, b) -> new long[] {a[0] + b[0], a[1] + b[1]});
		return 100.0 * sums[1] / Math.max(sums[0], 1);
	}

	/** The pixels that change by themselves, such as water, with those around them, and all outside the picture's circle. */
	static boolean[] moving(byte[][] light, int width, int height, boolean circle) {
		boolean[] own = new boolean[width * height];
		IntStream.range(0, height).parallel().forEach(y -> {
			for (int x = 0; x < width; x++) {
				int j = y * width + x;
				int low = 255;
				int high = 0;
				for (byte[] frame : light) {
					low = Math.min(low, frame[j] & 255);
					high = Math.max(high, frame[j] & 255);
				}
				own[j] = high - low > 2;
			}
		});
		boolean[] result = new boolean[own.length];
		double radius = width / 2.0 - 3;
		IntStream.range(0, height).parallel().forEach(y -> {
			for (int x = 0; x < width; x++) {
				if (circle && Math.hypot(x + 0.5 - width / 2.0, y + 0.5 - height / 2.0) > radius) {
					result[y * width + x] = true;
					continue;
				}
				search:
				for (int v = Math.max(0, y - 2); v <= Math.min(height - 1, y + 2); v++) {
					for (int u = Math.max(0, x - 2); u <= Math.min(width - 1, x + 2); u++) {
						if (!own[v * width + u]) continue;
						result[y * width + x] = true;
						break search;
					}
				}
			}
		});
		return result;
	}

	/** All but the pixels left out by the given ones, still without those outside the circle. */
	static boolean[] others(boolean[] left, int size) {
		boolean[] result = new boolean[left.length];
		double radius = size / 2.0 - 3;
		for (int j = 0; j < result.length; j++) {
			result[j] = !left[j] || Math.hypot(j % size + 0.5 - size / 2.0, j / size + 0.5 - size / 2.0) > radius;
		}
		return result;
	}

	/** Every frame of a turn brought back to where the first one looked. {@code step}: radians from frame to frame. */
	static byte[][] turnedBack(byte[][] light, int size, double step) {
		byte[][] result = new byte[light.length][];
		result[0] = light[0];
		for (int t = 1; t < light.length; t++) {
			byte[] from = light[t];
			byte[] to = result[t] = new byte[from.length];
			double cos = Math.cos(step * t);
			double sin = Math.sin(step * t);
			IntStream.range(0, size).parallel().forEach(y -> {
				for (int x = 0; x < size; x++) {
					double px = x + 0.5 - size / 2.0;
					double py = y + 0.5 - size / 2.0;
					to[y * size + x] = (byte) Math.round(at(from, size, size, px * cos - py * sin + size / 2.0, px * sin + py * cos + size / 2.0));
				}
			});
		}
		return result;
	}

	/**
	 * What the look does to each pixel, 128 for nothing and 64 more for twice as bright. With both seen from the same places
	 * this leaves out the textures, which flicker in any moving picture; shadows, mist and mirrored light remain.
	 */
	static byte[][] shading(byte[][] plain, byte[][] look) {
		byte[][] result = new byte[plain.length][plain[0].length];
		IntStream.range(0, plain.length).parallel().forEach(t -> {
			for (int j = 0; j < plain[t].length; j++) {
				double times = ((look[t][j] & 255) + 12.0) / ((plain[t][j] & 255) + 12.0);
				result[t][j] = (byte) Math.clamp(Math.round(128 + 64 * Math.log(times) / Math.log(2)), 0, 255);
			}
		});
		return result;
	}

	static double difference(byte[] a, byte[] b) {
		return IntStream.range(0, a.length).parallel().mapToLong(i -> Math.abs((a[i] & 255) - (b[i] & 255))).sum() / (double) a.length;
	}

	/** Brightness at a point between pixels; pixel centres lie at halves. */
	private static double at(byte[] light, int width, int height, double x, double y) {
		x = Math.clamp(x - 0.5, 0, width - 1.001);
		y = Math.clamp(y - 0.5, 0, height - 1.001);
		int i = (int) x;
		int j = (int) y;
		double u = x - i;
		double v = y - j;
		int k = j * width + i;
		return ((light[k] & 255) * (1 - u) + (light[k + 1] & 255) * u) * (1 - v)
			+ ((light[k + width] & 255) * (1 - u) + (light[k + width + 1] & 255) * u) * v;
	}

	/** Where a direction is in the picture, as in look.glsl's direction(): front -Z, top +Y. */
	static double[] place(double x, double y, double z, int width, int height, boolean fisheye, double fov) {
		double flat = Math.hypot(x, z);
		double u;
		double v;
		if (fisheye) {
			double r = Math.atan2(flat, y) / Math.toRadians(fov / 2);
			u = flat == 0 ? 0 : x / flat * r;
			v = flat == 0 ? 0 : z / flat * r;
		} else {
			u = Math.atan2(x, -z) / Math.PI;
			v = Math.atan2(y, flat) / (Math.PI / 2);
		}
		return new double[] {(u + 1) / 2 * width, (1 - v) / 2 * height};
	}

	/** The edges where two views meet: how much the brightness jumps there beyond what it does just beside them. */
	record Seams(double worst, String where, double rough) {
	}

	static Seams seams(Frames.Series s, boolean fisheye, double fov) {
		final int points = 3000;
		double worst = 0;
		String where = "";
		double across = 0;
		double beside = 0;
		for (int edge = 0; edge < 12; edge++) {
			// Four upright edges, then four around the top and four around the bottom.
			int a = (edge & 1) * 2 - 1;
			int b = (edge & 2) - 1;
			// In parts, so that a step at one end is not lost among the rest.
			for (int part = 0; part < 4; part++) {
				double jump = 0;
				int count = 0;
				for (int i = 0; i < points; i++) {
					double t = -1 + 2 * (part + (i + 0.5) / points) / 4;
					double[] d;
					double[] way;
					if (edge < 4) {
						d = new double[] {a, t, b};
						way = new double[] {a, 0, -b};
					} else {
						int up = edge < 8 ? 1 : -1;
						d = (edge & 2) == 0 ? new double[] {t, up, a} : new double[] {a, up, t};
						way = (edge & 2) == 0 ? new double[] {0, up, -a} : new double[] {-a, up, 0};
					}
					if (fisheye && Math.toDegrees(Math.atan2(Math.hypot(d[0], d[2]), d[1])) > fov / 2 * 0.985) continue;
					double[] p = place(d[0], d[1], d[2], s.width, s.height, fisheye, fov);
					double[] q = place(d[0] + way[0] * 1e-4, d[1] + way[1] * 1e-4, d[2] + way[2] * 1e-4, s.width, s.height, fisheye, fov);
					double nx = q[0] - p[0];
					double ny = q[1] - p[1];
					double length = Math.hypot(nx, ny);
					if (length == 0 || length > 10) continue;
					nx /= length;
					ny /= length;
					double[] l = new double[4];
					for (int k = 0; k < 4; k++) l[k] = at(s.light[0], s.width, s.height, p[0] + nx * (2 * k - 3), p[1] + ny * (2 * k - 3));
					jump += l[2] - l[1] - (l[1] - l[0] + l[3] - l[2]) / 2;
					across += Math.abs(l[2] - l[1]);
					beside += (Math.abs(l[1] - l[0]) + Math.abs(l[3] - l[2])) / 2;
					count++;
				}
				if (count < points / 4) continue;
				if (Math.abs(jump / count) <= worst) continue;
				worst = Math.abs(jump / count);
				where = (edge < 4 ? "upright " : edge < 8 ? "top " : "bottom ") + (edge & 3) + " part " + part;
			}
		}
		return new Seams(worst, where, across / Math.max(beside, 1));
	}

	/** Blocks of 8 x 8 pixels, and single pixels, that are black or white without a reason in the picture without the look. */
	record Broken(double black, double white, int specks, double outside, int alpha) {
	}

	static Broken broken(Frames.Series look, Frames.Series plain, boolean circle) {
		int width = look.width;
		int height = look.height;
		double radius = width / 2.0;
		long[] sums = IntStream.range(0, height / 8).parallel().mapToObj(row -> {
			long[] found = new long[6]; // Tiles, black, white, specks, brightest outside, least alpha.
			found[5] = 255;
			for (int x0 = 0; x0 + 8 <= width; x0 += 8) {
				int y0 = row * 8;
				double away = Math.hypot(x0 + 4 - radius, y0 + 4 - height / 2.0);
				boolean inside = !circle || away < radius - 12;
				int most = 0;
				int least = 255;
				double before = 0;
				for (int y = y0; y < y0 + 8; y++) {
					for (int x = x0; x < x0 + 8; x++) {
						found[5] = Math.min(found[5], look.colour(0, x, y, 3));
						for (int c = 0; c < 3; c++) {
							int value = look.colour(0, x, y, c);
							most = Math.max(most, value);
							least = Math.min(least, value);
						}
						before += plain.light(0, x, y) / 64.0;
						if (circle && away > radius + 12) {
							found[4] = Math.max(found[4], look.light(0, x, y));
						} else if (inside && x > 0 && y > 0 && x < width - 1 && y < height - 1 && plain.light(0, x, y) > 24) {
							int here = look.light(0, x, y);
							int low = 255;
							int high = 0;
							for (int n = 0; n < 9; n++) {
								if (n == 4) continue;
								int value = look.light(0, x + n % 3 - 1, y + n / 3 - 1);
								low = Math.min(low, value);
								high = Math.max(high, value);
							}
							if (here == 0 && low > 24 || here == 255 && high < 200) found[3]++;
						}
					}
				}
				if (!inside) continue;
				found[0]++;
				if (most <= 1 && before > 16) found[1]++;
				if (least >= 254 && before < 180) found[2]++;
			}
			return found;
		}).reduce((a, b) -> new long[] {a[0] + b[0], a[1] + b[1], a[2] + b[2], a[3] + b[3], Math.max(a[4], b[4]), Math.min(a[5], b[5])}).orElseThrow();
		return new Broken((double) sums[1] / sums[0], (double) sums[2] / sums[0], (int) sums[3], sums[4], (int) sums[5]);
	}

	/** Mean brightness within the circle, and the share of pixels as bright as can be. */
	static double[] brightness(Frames.Series s, boolean circle) {
		double radius = s.width / 2.0 - 3;
		double[] sums = IntStream.range(0, s.height).parallel().mapToObj(y -> {
			double[] row = new double[3];
			for (int x = 0; x < s.width; x++) {
				if (circle && Math.hypot(x + 0.5 - s.width / 2.0, y + 0.5 - s.height / 2.0) > radius) continue;
				int value = s.light(0, x, y);
				row[0]++;
				row[1] += value;
				if (value >= 250) row[2]++;
			}
			return row;
		}).reduce((a, b) -> new double[] {a[0] + b[0], a[1] + b[1], a[2] + b[2]}).orElseThrow();
		return new double[] {sums[1] / sums[0], sums[2] / sums[0]};
	}

	/** The share of pixels of which any channel differs by more than {@code by}. */
	static double differing(Frames.Series a, Frames.Series b, int by) {
		byte[] x = a.colours[0];
		byte[] y = b.colours[0];
		return IntStream.range(0, x.length / 4).parallel().filter(i -> {
			for (int c = 0; c < 4; c++) if (Math.abs((x[i * 4 + c] & 255) - (y[i * 4 + c] & 255)) > by) return true;
			return false;
		}).count() / (x.length / 4.0);
	}

	/** The first few places where two pictures differ, and by how much. */
	static String where(Frames.Series a, Frames.Series b) {
		byte[] x = a.colours[0];
		byte[] y = b.colours[0];
		StringBuilder places = new StringBuilder();
		for (int i = 0, last = -10_000, found = 0; i < x.length && found < 12; i++) {
			if (x[i] == y[i] || i - last < 10_000) continue;
			last = i;
			found++;
			places.append(String.format("%d,%d %d>%d  ", i / 4 % a.width, i / 4 / a.width, x[i] & 255, y[i] & 255));
		}
		return places.toString();
	}

	/** The share of pixels the look makes clearly brighter, for places no light gets into. */
	static double brighter(Frames.Series look, Frames.Series plain) {
		return IntStream.range(0, look.light[0].length).parallel()
			.filter(j -> (look.light[0][j] & 255) > (plain.light[0][j] & 255) * 1.7 + 10).count() / (double) look.light[0].length;
	}

	/** Mean and spread of the brightness in a square around a place. */
	static double[] spread(Frames.Series s, double[] middle, int half) {
		List<Integer> values = new ArrayList<>();
		for (int y = (int) middle[1] - half; y <= middle[1] + half; y++) {
			for (int x = (int) middle[0] - half; x <= middle[0] + half; x++) values.add(s.light(0, x, y));
		}
		double mean = values.stream().mapToInt(i -> i).average().orElse(0);
		return new double[] {mean, Math.sqrt(values.stream().mapToDouble(i -> (i - mean) * (i - mean)).average().orElse(0))};
	}
}
