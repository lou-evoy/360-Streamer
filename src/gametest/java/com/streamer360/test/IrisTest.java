package com.streamer360.test;

import com.mojang.blaze3d.platform.NativeImage;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.capture.StageTimes;
import com.streamer360.compat.ShadowReuse;
import com.streamer360.output.OutputStats;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;

/**
 * Speed and pictures with Sodium, Iris and a shader pack, in a copy of a world:
 * gradlew runClientGameTest -Pcase=iris -Pworld=folder -PextraMods=folder -Pseed=folder
 */
public final class IrisTest implements FabricClientGameTest {
	private static final Path SHOTS = Path.of(System.getProperty("s360.shots", "shots"));
	private static String which;

	@Override
	public void runTest(ClientGameTestContext context) {
		which = System.getProperty("s360.case", "all");
		if (!which.startsWith("iris")) return;
		context.runOnClient(minecraft -> {
			SpeedTest.copy(Path.of(System.getProperty("s360.world")), minecraft.gameDirectory.toPath().resolve("saves/speed"));
			minecraft.options.renderDistance().set(12);
			minecraft.options.simulationDistance().set(8);
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = false;
			config.format = StreamConfig.Format.FISHEYE;
			config.fisheyeSize = 4096;
			config.fisheyeFov = 210;
			config.renderScale = 100;
			config.windowView = StreamConfig.WindowView.GAME;
			minecraft.createWorldOpenFlows().openWorld("speed", () -> { });
		});
		context.getInput().resizeWindow(1920, 1080);
		context.waitFor(minecraft -> minecraft.level != null && minecraft.player != null && minecraft.gui.screen() == null, 20 * 60);
		context.waitTicks(20 * 10);

		if (which.startsWith("iris-sheep")) sheep(context);
		Thread.ofPlatform().daemon().start(() -> {
			try {
				Thread.sleep(8 * 60_000);
			} catch (InterruptedException e) {
				return;
			}
			System.out.println("S360 stuck for 8 minutes, giving up");
			Runtime.getRuntime().halt(3);
		});
		if (which.startsWith("iris-look")) {
			context.runOnClient(minecraft -> {
				if (minecraft.options.renderDistance().get() != 16) minecraft.options.renderDistance().set(16);
			});
			context.waitTicks(60);
			if (which.endsWith("-q")) context.runOnClient(minecraft -> minecraft.options.cloudStatus().set(net.minecraft.client.CloudStatus.FANCY));
			measure(context, "plain", config -> config.ndi = true);
			picture(context, which + "-none");
			measure(context, "look", config -> config.look = true);
			picture(context, which + "-fisheye");
			context.takeScreenshot(which + "-window");
			String where = "";
			float began = context.computeOnClient(minecraft -> minecraft.player.getYRot());
			for (String time : System.getProperty("s360.more", "").split(",")) {
				if (time.isEmpty()) continue;
				if (time.equals("off")) {
					context.runOnClient(minecraft -> Streamer360.config().look = false);
					context.waitTicks(10);
					picture(context, which + "-off");
					continue;
				}
				// Where to look for the pictures that follow, such as yaw100 (from where it began), pitch-20, up30, rain.
				if (time.matches("(yaw|pitch|up)-?\\d+")) {
					int value = Integer.parseInt(time.replaceAll("[a-z]", ""));
					where = "-" + time;
					context.runOnClient(minecraft -> {
						var player = minecraft.player;
						if (time.startsWith("yaw")) player.setYRot(began + value);
						else if (time.startsWith("pitch")) player.setXRot(value);
						else {
							var server = minecraft.getSingleplayerServer();
							server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack()
								.withSuppressedOutput(), "gamemode spectator @a"));
							server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack()
								.withSuppressedOutput(), "execute as @a at @s run tp @s ~ ~" + value + " ~"));
						}
					});
					context.waitTicks(30);
					continue;
				}
				if (time.equals("still")) { // Frame after frame from the same place: only what flickers changes.
					for (int i = 0; i < 24; i++) {
						context.waitTicks(2);
						picture(context, which + "-still" + where + "-" + (char) ('a' + i));
					}
					continue;
				}
				if (time.equals("moving")) { // One step after the picture before, so that what is kept from it would show.
					context.runOnClient(minecraft -> {
						var player = minecraft.player;
						player.setPos(player.getX() + 0.7, player.getY(), player.getZ() + 0.4);
						player.setYRot(player.getYRot() + 8);
						player.setOldPosAndRot();
					});
					context.waitTicks(1);
					context.takeScreenshot(which + "-window-moving");
					continue;
				}
				if (time.equals("lamps") || time.equals("frogs")) {
					String[] blocks = time.equals("frogs") ? new String[] {"^2 ^ ^4 pearlescent_froglight", "^-1 ^ ^4 glowstone"} : new String[] {"^-3 ^ ^5 glowstone", "^-1 ^ ^6 sea_lantern", "^1 ^ ^6 lava", "^3 ^ ^5 torch", "^-2 ^1 ^7 shroomlight",
						"^2 ^1 ^7 redstone_lamp[lit=true]", "^4 ^ ^6 soul_lantern", "^-5 ^ ^6 lantern"};
					context.runOnClient(minecraft -> {
						var server = minecraft.getSingleplayerServer();
						for (String block : blocks) server.execute(() -> server.getCommands().performPrefixedCommand(
							server.createCommandSourceStack().withSuppressedOutput(),
							"execute as @a at @s rotated ~ 0 run setblock " + block));
					});
					context.waitTicks(20);
					continue;
				}
				// On the server's own thread: a teleport waits for chunks, which only that thread can load.
				context.runOnClient(minecraft -> {
					var server = minecraft.getSingleplayerServer();
					server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack()
						.withSuppressedOutput(), time.equals("nether") ? "execute in minecraft:the_nether run tp @a 0 80 0"
						: time.equals("rain") ? "weather rain" : "time set " + time));
				});
				context.waitTicks(time.equals("nether") || time.equals("rain") ? 160 : 30);
				picture(context, which + "-at" + time + where);
				context.takeScreenshot(which + "-window-at" + time + where);
			}
			context.runOnClient(minecraft -> minecraft.options.cloudStatus().set(net.minecraft.client.CloudStatus.FANCY));
			measure(context, "look, equirect", config -> config.format = StreamConfig.Format.EQUIRECT);
			picture(context, which + "-equirect");
			leave(context);
			return;
		}
		if (which.startsWith("iris-quick")) {
			context.runOnClient(minecraft -> minecraft.options.renderDistance().set(16));
			context.waitTicks(100);
			measure(context, "game in window", config -> config.ndi = true);
			picture(context, which + "-fisheye");
			context.takeScreenshot(which + "-window");
			// The same shadows from a map drawn 1.5 blocks away and from a new one.
			context.runOnClient(minecraft -> {
				ShadowReuse.hold = true;
			});
			context.waitTicks(5);
			context.runOnClient(minecraft -> {
				var player = minecraft.player;
				player.setPos(player.getX() + 1.2, player.getY() + 0.5, player.getZ() + 0.9);
				player.setNoGravity(true);
				player.setOldPosAndRot();
			});
			context.waitTicks(5);
			picture(context, which + "-held");
			context.runOnClient(minecraft -> {
				ShadowReuse.hold = false;
			});
			context.waitTicks(5);
			picture(context, which + "-fresh");
			for (String more : System.getProperty("s360.more", "").split(",")) {
				if (more.isEmpty()) continue;
				int value = Integer.parseInt(more.substring(1));
				measure(context, more, config -> {
					if (more.charAt(0) == 's') config.renderScale = value;
					if (more.charAt(0) == 'c') Minecraft.getInstance().options.renderDistance().set(value);
				});
				if (more.charAt(0) == 's') picture(context, which + "-" + more);
			}
			leave(context);
			return;
		}
		measure(context, "shaders, not streaming", config -> { });
		measure(context, "shaders, game in window", config -> config.ndi = true);
		picture(context, which + "-fisheye");
		context.takeScreenshot(which + "-window");
		context.runOnClient(minecraft -> minecraft.player.setYRot(minecraft.player.getYRot() + 40));
		context.waitTicks(1);
		picture(context, which + "-moving");
		context.runOnClient(minecraft -> minecraft.player.setXRot(50));
		context.waitTicks(10);
		context.takeScreenshot(which + "-window-down");
		measure(context, "shaders, looking down", config -> { });
		context.runOnClient(minecraft -> minecraft.player.setXRot(0));
		measure(context, "shaders, picture in window", config -> config.windowView = StreamConfig.WindowView.OUTPUT);
		measure(context, "shaders, equirect", config -> config.format = StreamConfig.Format.EQUIRECT);
		picture(context, which + "-equirect");
		measure(context, "shaders, fisheye 200%", config -> {
			config.format = StreamConfig.Format.FISHEYE;
			config.renderScale = 200;
			config.windowView = StreamConfig.WindowView.GAME;
		});
		picture(context, which + "-200");
		measure(context, "shaders, back to 100%", config -> config.renderScale = 100);
		if (Streamer360.capture().outputs().stats().ndi().fps() < 10) throw new AssertionError("Slow after 200%");
		context.runOnClient(minecraft -> shaders(false));
		context.runOnClient(minecraft -> Streamer360.config().format = StreamConfig.Format.EQUIRECT);
		measure(context, "no shaders, equirect", config -> { });
		measure(context, "no shaders, fisheye", config -> config.format = StreamConfig.Format.FISHEYE);
		measure(context, "no shaders, not streaming", config -> config.ndi = false);

		leave(context);
	}

	private static void leave(ClientGameTestContext context) {
		context.runOnClient(Minecraft::disconnectWithSavingScreen);
		context.waitFor(minecraft -> minecraft.level == null && minecraft.getSingleplayerServer() == null, 20 * 60);
		context.waitTicks(40);
		context.setScreen(TitleScreen::new);
	}

	/** A ring of sheep, to see that nothing leaves out those the player does not face. */
	private static void sheep(ClientGameTestContext context) {
		context.runOnClient(minecraft -> {
			var server = minecraft.getSingleplayerServer();
			var player = minecraft.player;
			server.execute(() -> {
				var source = server.createCommandSourceStack().withSuppressedOutput();
				for (int i = 0; i < 16; i++) {
					double angle = Math.PI * i / 8;
					server.getCommands().performPrefixedCommand(source, String.format(java.util.Locale.ROOT,
						"summon sheep %.2f %.2f %.2f {NoAI:1b,NoGravity:1b,Color:%db}", player.getX() + 4 * Math.cos(angle),
						player.getY() + 1.5, player.getZ() + 4 * Math.sin(angle), i));
				}
			});
		});
		context.waitTicks(60);
	}

	private static void shaders(boolean on) {
		try {
			Object api = Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod("getInstance").invoke(null);
			Object config = Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod("getConfig").invoke(api);
			Class.forName("net.irisshaders.iris.api.v0.IrisApiConfig").getMethod("setShadersEnabledAndApply", boolean.class).invoke(config, on);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	private static void measure(ClientGameTestContext context, String name, Consumer<StreamConfig> change) {
		context.runOnClient(minecraft -> change.accept(Streamer360.config()));
		if (System.getProperty("s360.case", "").endsWith("-q")) { // Pictures only.
			context.waitTicks(10);
			return;
		}
		context.waitTicks(80);
		context.computeOnClient(minecraft -> StageTimes.report());
		int[] fps = new int[2];
		for (int i = 0; i < 2; i++) {
			context.waitTicks(21);
			fps[i] = context.computeOnClient(Minecraft::getFps);
		}
		OutputStats stats = Streamer360.capture().outputs().stats();
		System.out.printf("S360 %-28s %4d %4d fps  %s NDI %s %.0f%n", name, fps[0], fps[1], Streamer360.capture().info(), stats.ndi().state(), stats.ndi().fps());
		System.out.println("S360    ms, card/thread: " + context.computeOnClient(minecraft -> StageTimes.report()));
	}

	private static void picture(ClientGameTestContext context, String name) {
		AtomicReference<NativeImage> taken = new AtomicReference<>();
		context.runOnClient(minecraft -> Screenshot.takeScreenshot(Streamer360.capture().picture(), taken::set));
		context.waitFor(minecraft -> taken.get() != null);
		try (NativeImage image = taken.get()) { // Upside down: the picture's first row is its top.
			image.writeToFile(SHOTS.resolve(name + ".png"));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}
}
