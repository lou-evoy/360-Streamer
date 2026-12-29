package com.streamer360.test;

import com.mojang.blaze3d.platform.NativeImage;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.output.OutputStats;
import com.streamer360.ui.StreamScreen;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Screenshot;

/**
 * Hangs a differently coloured block in each direction around the player and looks for each colour where the picture
 * should have it. Every picture is also saved, for looking at.
 */
public final class PictureTest implements FabricClientGameTest {
	private static final Path SHOTS = Path.of(System.getProperty("s360.shots", "shots"));
	private static final double EYE = 1.62;
	private static final Capture.Method EXPECTED = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("radiante")
		? Capture.Method.TRACED : Capture.Method.FACES;

	private record Marker(String name, String block, int x, int y, int z, int red, int green, int blue) {
	}

	/** Offsets from the player's feet; red, green and blue say which channels are high. */
	private static final List<Marker> MARKERS = List.of(
		new Marker("north", "red_concrete", 0, 10, -14, 1, 0, 0),
		new Marker("east", "lime_concrete", 14, 10, 0, 0, 1, 0),
		new Marker("south", "blue_concrete", 0, 10, 14, 0, 0, 1),
		new Marker("west", "yellow_concrete", -14, 10, 0, 1, 1, 0),
		new Marker("north-east", "magenta_concrete", 10, 10, -10, 1, 0, 1),
		new Marker("up", "white_concrete", 0, 16, 0, 1, 1, 1));

	private final List<String> failures = new ArrayList<>();

	@Override
	public void runTest(ClientGameTestContext context) {
		// Radiante offers downloads over the title screen.
		context.waitTicks(20);
		context.setScreen(net.minecraft.client.gui.screens.TitleScreen::new);
		if (System.getProperty("s360.case", "all").matches("(landscape|speed|radiante.*|iris.*|look-.*)")) return;
		try {
			Files.createDirectories(SHOTS);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
		context.runOnClient(minecraft -> {
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = false;
			minecraft.options.renderDistance().set(8);
		});
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			var server = world.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("time set noon");
			server.runCommand("tp @a 0.5 40 0.5 180 0");
			context.waitTicks(20);
			for (Marker m : MARKERS) {
				server.runCommand(String.format("fill %d %d %d %d %d %d minecraft:%s", m.x - 1, 40 + m.y - 1, m.z - 1, m.x + 1,
					40 + m.y + 1, m.z + 1, m.block));
			}
			// A ring at eye height crosses every upright seam; a gap or a kink in it shows a misplaced edge.
			for (int[] r : new int[][] {{-12, -12, 12, -12}, {-12, 12, 12, 12}, {-12, -12, -12, 12}, {12, -12, 12, 12}}) {
				server.runCommand(String.format("fill %d 44 %d %d 44 %d minecraft:oak_planks", r[0], r[1], r[2], r[3]));
			}
			server.runCommand("summon minecraft:cow 6 45 -11 {NoAI:1b,NoGravity:1b}");
			context.waitTicks(60);

			check(context, "fisheye", 1024, config -> {
				config.format = StreamConfig.Format.FISHEYE;
				config.fisheyeSize = 1024;
			});
			receive(context, "spout", "fisheye");
			receive(context, "ndi", "fisheye");
			check(context, "equirect", 2048, config -> {
				config.format = StreamConfig.Format.EQUIRECT;
				config.equirectWidth = 2048;
			});
			check(context, "fisheye-output-in-window", 1024, config -> {
				config.format = StreamConfig.Format.FISHEYE;
				config.windowView = StreamConfig.WindowView.OUTPUT;
			});
			check(context, "fisheye-360-supersampled", 1024, config -> {
				config.windowView = StreamConfig.WindowView.GAME;
				config.fisheyeFov = 360;
				config.renderScale = 200;
			});
			// Turning the player must turn the picture: what was in the north is now at the left.
			server.runCommand("tp @a 0.5 40 0.5 -90 35");
			context.waitTicks(5);
			check(context, "fisheye-facing-east-looking-down", 1024, config -> {
				config.fisheyeFov = 180;
				config.renderScale = 100;
			});
			check(context, "fisheye-8k", 8192, config -> config.fisheyeSize = 8192);
			server.runCommand("tp @a 0.5 40 0.5 180 0");
			context.waitTicks(5);
			check(context, "fisheye-4k", 4096, config -> config.fisheyeSize = 4096);

			context.setScreen(() -> new StreamScreen(null));
			context.waitTicks(20);
			context.takeScreenshot("settings");
			context.setScreen(() -> null);

			context.runOnClient(minecraft -> {
				Streamer360.config().spout = Streamer360.config().ndi = false;
			});
			context.waitTicks(3);
			OutputStats off = Streamer360.capture().outputs().stats();
			if (off.spout().state() != OutputStats.State.OFF || off.ndi().state() != OutputStats.State.OFF) {
				failures.add("switched off, but shown as " + off);
			}
			context.takeScreenshot("after");
		}
		if (!failures.isEmpty()) throw new AssertionError(String.join("\n", failures));
		System.out.println("S360 ALL PASSED");
	}

	private void check(ClientGameTestContext context, String name, int width, java.util.function.Consumer<StreamConfig> change) {
		String only = System.getProperty("s360.case", "all");
		if (!only.equals("all") && !List.of(only.split(",")).contains(name)) {
			context.runOnClient(minecraft -> change.accept(Streamer360.config()));
			return;
		}
		context.runOnClient(minecraft -> {
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = true;
			change.accept(config);
		});
		// A new size is taken over a little later when traced.
		if (EXPECTED == Capture.Method.TRACED) context.waitTicks(20);
		context.waitFor(minecraft -> Streamer360.capture().info().width() == width
			&& Streamer360.capture().info().method() == EXPECTED, 20 * 200);
		context.waitTicks(40);
		OutputStats stats = Streamer360.capture().outputs().stats();
		Capture.Info info = Streamer360.capture().info();
		System.out.println("S360 " + name + " " + info + " " + stats);
		if (stats.spout().state() != OutputStats.State.LIVE) failures.add(name + ": Spout is " + stats.spout());
		if (stats.ndi().state() != OutputStats.State.LIVE) failures.add(name + ": NDI is " + stats.ndi());
		context.takeScreenshot("window-" + name);

		AtomicReference<NativeImage> taken = new AtomicReference<>();
		context.runOnClient(minecraft -> Screenshot.takeScreenshot(Streamer360.capture().picture(), taken::set));
		context.waitFor(minecraft -> taken.get() != null);
		try (NativeImage image = taken.get()) {
			float yaw = context.computeOnClient(minecraft -> minecraft.player.getYRot());
			for (Marker marker : MARKERS) look(name, turned(image), marker, yaw);
			try {
				image.writeToFile(SHOTS.resolve(name + ".png"));
			} catch (IOException e) {
				throw new RuntimeException(e);
			}
		}
	}

	private interface Pixels {
		int width();

		int height();

		/** RGB, y from the top. */
		int at(int x, int y);
	}

	/** Screenshots turn the game's textures over, so in the image the streamed picture's first row is the last. */
	private static Pixels turned(NativeImage image) {
		return new Pixels() {
			public int width() {
				return image.getWidth();
			}

			public int height() {
				return image.getHeight();
			}

			public int at(int x, int y) {
				return image.getPixel(x, image.getHeight() - 1 - y);
			}
		};
	}

	/** Looks at what another program gets, not only at what was sent. */
	private void receive(ClientGameTestContext context, String kind, String name) {
		String tool = System.getProperty("s360.receiver", "");
		if (tool.isEmpty() || !Files.exists(Path.of(tool))) {
			System.out.println("S360 no receiver tool, " + kind + " not received");
			return;
		}
		Path file = SHOTS.resolve(name + "-" + kind + ".ppm");
		try {
			Files.deleteIfExists(file);
			Process process = new ProcessBuilder(tool, "receive", kind, Streamer360.config().spoutName, file.toString())
				.redirectErrorStream(true).start();
			context.waitFor(minecraft -> !process.isAlive(), 20 * 60);
			System.out.println("S360 " + kind + " receiver: " + new String(process.getInputStream().readAllBytes()).trim());
			if (process.exitValue() != 0) {
				failures.add(name + ": nothing received over " + kind);
				return;
			}
			byte[] data = Files.readAllBytes(file);
			int start = 0;
			while (data[start++] != '\n') { }
			String[] header = new String(data, 0, start).trim().split(" ");
			int offset = start;
			int width = Integer.parseInt(header[1]);
			int height = Integer.parseInt(header[2]);
			Pixels pixels = new Pixels() {
				public int width() {
					return width;
				}

				public int height() {
					return height;
				}

				public int at(int x, int y) {
					int i = offset + (y * width + x) * 3;
					return (data[i] & 255) << 16 | (data[i + 1] & 255) << 8 | data[i + 2] & 255;
				}
			};
			float yaw = context.computeOnClient(minecraft -> minecraft.player.getYRot());
			for (Marker marker : MARKERS) look(name + " received over " + kind, pixels, marker, yaw);
		} catch (IOException e) {
			failures.add(name + ": " + kind + " receiver: " + e);
		}
	}

	private void look(String name, Pixels image, Marker marker, float yaw) {
		StreamConfig config = Streamer360.config();
		double turn = Math.toRadians(yaw - 180); // From north, clockwise.
		double x = marker.x * Math.cos(turn) + marker.z * Math.sin(turn);
		double z = -marker.x * Math.sin(turn) + marker.z * Math.cos(turn);
		double y = marker.y + 0.5 - EYE;
		double flat = Math.hypot(x, z);
		double u;
		double v; // From the top.
		if (config.format == StreamConfig.Format.FISHEYE) {
			double r = Math.atan2(flat, y) / Math.toRadians(config.fisheyeFov / 2.0);
			u = 0.5 + (flat == 0 ? 0 : x / flat * r / 2);
			v = 0.5 + (flat == 0 ? 0 : -z / flat * r / 2);
		} else {
			u = 0.5 + Math.atan2(x, -z) / (2 * Math.PI);
			v = 0.5 - Math.atan2(y, flat) / Math.PI;
		}
		int px = Math.clamp((int) (u * image.width()), 0, image.width() - 1);
		int py = Math.clamp((int) (v * image.height()), 0, image.height() - 1);
		int argb = image.at(px, py);
		int[] seen = {argb >> 16 & 255, argb >> 8 & 255, argb & 255};
		int[] want = {marker.red, marker.green, marker.blue};
		int high = Math.max(seen[0], Math.max(seen[1], seen[2]));
		for (int i = 0; i < 3; i++) {
			if (high < 30 || want[i] == 1 != seen[i] > high * 0.7) {
				failures.add(name + ": " + marker.name + " at " + px + "," + py + " is " + seen[0] + "," + seen[1] + "," + seen[2]);
				return;
			}
		}
	}
}
