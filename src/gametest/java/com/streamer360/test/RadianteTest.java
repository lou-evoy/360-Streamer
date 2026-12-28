package com.streamer360.test;

import com.mojang.blaze3d.platform.NativeImage;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.output.OutputStats;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;

/**
 * Playing and streaming with ray tracing in a copy of a world: the stream has to live through switching outputs and
 * through Radiante building shaders. gradlew runClientGameTest -Pcase=radiante -Pworld=folder -PextraMods=folder
 */
public final class RadianteTest implements FabricClientGameTest {
	private static final Path SHOTS = Path.of(System.getProperty("s360.shots", "shots"));
	private static final String ROOT = "com.g2806.radiante.client.";

	private final List<String> failures = new ArrayList<>();

	@Override
	public void runTest(ClientGameTestContext context) {
		String which = System.getProperty("s360.case", "all");
		if (!which.startsWith("radiante")) return;
		context.runOnClient(minecraft -> {
			SHOTS.toFile().mkdirs();
			SpeedTest.copy(Path.of(System.getProperty("s360.world")), minecraft.gameDirectory.toPath().resolve("saves/speed"));
			minecraft.options.renderDistance().set(16);
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = false;
			config.format = StreamConfig.Format.FISHEYE;
			config.windowView = StreamConfig.WindowView.GAME;
			config.fisheyeSize = 4096;
			config.fisheyeFov = 210;
			config.rayScale = 50;
			minecraft.createWorldOpenFlows().openWorld("speed", () -> { });
		});
		context.getInput().resizeWindow(2368, 1412);
		context.waitFor(minecraft -> minecraft.level != null && minecraft.player != null && minecraft.gui.screen() == null, 20 * 100);
		settle(context);
		if (which.contains("flux") && !(boolean) context.computeOnClient(minecraft -> call("pipeline.Pipeline", "usesFlux"))) {
			context.runOnClient(minecraft -> com.streamer360.compat.RadianteCompat.useFlux(true));
			settle(context);
		}
		System.out.println("S360 flux " + context.computeOnClient(minecraft -> call("pipeline.Pipeline", "usesFlux")));
		context.waitTicks(60);
		measure(context, "not streaming", config -> { });
		context.takeScreenshot(which + "-alone");
		context.runOnClient(minecraft -> Streamer360.config().ndi = true);
		context.waitFor(minecraft -> Streamer360.capture().info().method() == Capture.Method.TRACED, 20 * 200);
		settle(context);
		context.waitFor(minecraft -> Streamer360.capture().info().method() == Capture.Method.TRACED, 20 * 200);
		measure(context, "streaming, game in window", config -> { });
		context.takeScreenshot(which + "-game");
		picture(context, which + "-picture");
		measure(context, "streaming, picture in window", config -> config.windowView = StreamConfig.WindowView.OUTPUT);
		measure(context, "ray scale 25", config -> {
			config.windowView = StreamConfig.WindowView.GAME;
			config.rayScale = 25;
		});
		measure(context, "equirect", config -> {
			config.rayScale = 50;
			config.format = StreamConfig.Format.EQUIRECT;
		});
		context.takeScreenshot(which + "-equirect-game");
		picture(context, which + "-equirect");
		context.runOnClient(minecraft -> Streamer360.config().format = StreamConfig.Format.FISHEYE);
		// Turned while looking down: the window has to follow, and nothing may smear.
		for (int i = 0; i < 40; i++) {
			context.runOnClient(minecraft -> {
				minecraft.player.setYRot(minecraft.player.getYRot() + 3);
				minecraft.player.setXRot(30);
			});
			context.waitTick();
		}
		context.takeScreenshot(which + "-moving-game");
		picture(context, which + "-moving");
		context.setScreen(() -> new com.streamer360.ui.StreamScreen(null));
		context.waitTicks(10);
		context.takeScreenshot(which + "-settings");
		context.setScreen(() -> null);
		if (!which.contains("stream")) {
			leave(context);
			return;
		}

		for (int i = 0; i < 8; i++) {
			int ticks = 2 + 7 * i % 11;
			context.runOnClient(minecraft -> Streamer360.config().ndi = false);
			context.waitTicks(ticks);
			context.runOnClient(minecraft -> Streamer360.config().ndi = true);
			context.waitTicks(50);
			OutputStats.State state = Streamer360.capture().outputs().stats().ndi().state();
			if (state != OutputStats.State.LIVE) failures.add("NDI is " + state + " after switching it on for the " + (i + 2) + ". time");
		}

		// Far too much is asked of the graphics card for a while.
		context.runOnClient(minecraft -> Streamer360.config().rayScale = 100);
		settle(context);
		context.waitTicks(200);
		System.out.println("S360 overloaded: " + context.computeOnClient(Minecraft::getFps) + " fps " + Streamer360.capture().info() + " "
			+ Streamer360.capture().outputs().stats().ndi());
		context.runOnClient(minecraft -> Streamer360.config().ndi = false);
		context.waitTicks(10);
		context.runOnClient(minecraft -> Streamer360.config().ndi = true);
		context.waitTicks(60);
		context.runOnClient(minecraft -> Streamer360.config().rayScale = 50);
		settle(context);
		context.waitTicks(60);
		System.out.println("S360 after the overload: " + Streamer360.capture().outputs().stats().ndi());
		if (Streamer360.capture().outputs().stats().ndi().state() != OutputStats.State.LIVE || Streamer360.capture().outputs().stats().ndi().fps() < 10) {
			failures.add("NDI did not come back after an overload: " + Streamer360.capture().outputs().stats().ndi());
		}

		// Another window in front: Radiante slows the game down, but not while it streams.
		int streaming = limitBehindAnotherWindow(context);
		context.runOnClient(minecraft -> Streamer360.config().ndi = false);
		settle(context);
		// Radiante has no limit of its own while it rebuilds for the window's size.
		int idle = limitBehindAnotherWindow(context);
		for (int i = 0; i < 30 && idle != 15; i++) {
			context.waitTicks(20);
			idle = limitBehindAnotherWindow(context);
		}
		context.runOnClient(minecraft -> Streamer360.config().ndi = true);
		settle(context);
		System.out.println("S360 limit behind another window: streaming " + streaming + ", otherwise " + idle);
		if (streaming < 100 || idle != 15) failures.add("limit behind another window: streaming " + streaming + ", otherwise " + idle);

		// The shaders are built again in the background.
		context.runOnClient(minecraft -> {
			call("pipeline.PipelineSettings", "setShaderPackToggle", "render_pipeline.module.ray_tracing.attribute.restir",
				!(boolean) call("pipeline.PipelineSettings", "isShaderPackToggleOn", "render_pipeline.module.ray_tracing.attribute.restir"));
			call("gui.BackgroundRebuild", "apply", minecraft);
		});
		long frames = frames();
		int quiet = 0;
		int longest = 0;
		int building = 0;
		for (int i = 0; i < 20 * 90 && (i < 100 || building(context)); i += 2) {
			if (building(context)) building = i;
			context.waitTicks(2);
			quiet = frames() == frames ? quiet + 2 : 0;
			longest = Math.max(longest, quiet);
			frames = frames();
		}
		System.out.println("S360 built for " + building / 20.0 + " s, longest without a frame " + longest / 20.0 + " s");
		if (longest > 60) failures.add("no frames for " + longest + " ticks while shaders were built");

		context.runOnClient(minecraft -> {
			field(null, "frameGeneration", null, true);
			field(null, "generatedFrames", null, 1);
			call("render.FrameGeneration", "setGeneratedFrames", 1);
		});
		context.waitTicks(20);
		boolean paused = !generating(context);
		context.takeScreenshot(which + "-generation");
		context.runOnClient(minecraft -> Streamer360.config().ndi = false);
		settle(context);
		boolean back = generating(context);
		System.out.println("S360 frame generation paused " + paused + ", back " + back);
		if (!paused || !back) failures.add("frame generation: paused " + paused + ", back " + back);
		context.runOnClient(minecraft -> {
			field(null, "frameGeneration", null, false);
			call("render.FrameGeneration", "setGeneratedFrames", 0);
		});
		context.waitTicks(20);

		leave(context);
		if (!failures.isEmpty()) throw new AssertionError(String.join("\n", failures));
		System.out.println("S360 RADIANTE PASSED");
	}

	private static void leave(ClientGameTestContext context) {
		context.runOnClient(minecraft -> Streamer360.config().ndi = false);
		context.runOnClient(Minecraft::disconnectWithSavingScreen);
		context.waitFor(minecraft -> minecraft.level == null && minecraft.getSingleplayerServer() == null, 20 * 60);
		context.waitTicks(40);
		context.setScreen(TitleScreen::new);
	}

	private static int limitBehindAnotherWindow(ClientGameTestContext context) {
		return context.computeOnClient(minecraft -> {
			field(null, "backgroundFrameRate", null, 15);
			boolean focused = (boolean) field(minecraft.getWindow().getClass(), "focused", minecraft.getWindow(), null);
			field(minecraft.getWindow().getClass(), "focused", minecraft.getWindow(), false);
			int limit = minecraft.getFramerateLimitTracker().getFramerateLimit();
			field(minecraft.getWindow().getClass(), "focused", minecraft.getWindow(), focused);
			return limit;
		});
	}

	private static long frames() {
		return Streamer360.capture().outputs().stats().ndi().frames();
	}

	private static boolean generating(ClientGameTestContext context) {
		return context.computeOnClient(minecraft -> (boolean) call("render.FrameGeneration", "isActive"));
	}

	private static boolean building(ClientGameTestContext context) {
		return context.computeOnClient(minecraft -> (boolean) call("gui.PipelineCompile", "running") || (boolean) call("gui.BackgroundRebuild", "busy"));
	}

	private static void settle(ClientGameTestContext context) {
		context.waitTicks(40);
		context.waitFor(minecraft -> !(boolean) call("gui.PipelineCompile", "running") && !(boolean) call("gui.BackgroundRebuild", "busy")
			&& minecraft.gui.screen() == null, 20 * 400);
	}

	private static void measure(ClientGameTestContext context, String name, Consumer<StreamConfig> change) {
		context.runOnClient(minecraft -> change.accept(Streamer360.config()));
		settle(context);
		context.waitTicks(25);
		int[] fps = new int[3];
		for (int i = 0; i < 3; i++) {
			context.waitTicks(21);
			fps[i] = context.computeOnClient(Minecraft::getFps);
		}
		System.out.printf("S360 %-30s %4d %4d %4d fps  %s %s%n", name, fps[0], fps[1], fps[2], Streamer360.capture().info(),
			Streamer360.capture().outputs().stats().ndi());
	}

	private static void picture(ClientGameTestContext context, String name) {
		AtomicReference<NativeImage> taken = new AtomicReference<>();
		context.runOnClient(minecraft -> Screenshot.takeScreenshot(Streamer360.capture().picture(), taken::set));
		context.waitFor(minecraft -> taken.get() != null);
		try (NativeImage image = taken.get()) {
			image.writeToFile(SHOTS.resolve(name + ".png"));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	/** Reads a field, or writes it when given a value; of Radiante's options unless a type is given. */
	private static Object field(Class<?> type, String name, Object of, Object value) {
		try {
			java.lang.reflect.Field field = (type == null ? Class.forName(ROOT + "option.Options") : type).getDeclaredField(name);
			field.setAccessible(true);
			if (value != null) field.set(of, value);
			return field.get(of);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}

	/** Radiante is not on the test's class path. */
	private static Object call(String type, String name, Object... arguments) {
		try {
			for (Method method : Class.forName(ROOT + type).getDeclaredMethods()) {
				if (!method.getName().equals(name) || method.getParameterCount() != arguments.length) continue;
				method.setAccessible(true);
				return method.invoke(null, arguments);
			}
			throw new NoSuchMethodException(type + "." + name);
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}
}
