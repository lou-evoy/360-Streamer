package com.streamer360.test;

import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import org.lwjgl.sdl.SDLVideo;

/** What each setting costs, in a copy of a world: gradlew runClientGameTest -Pcase=speed -Pworld=folder */
public final class SpeedTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		if (!System.getProperty("s360.case", "all").equals("speed")) return;
		context.runOnClient(minecraft -> {
			copy(Path.of(System.getProperty("s360.world")), minecraft.gameDirectory.toPath().resolve("saves/speed"));
			minecraft.options.renderDistance().set(16);
			minecraft.options.simulationDistance().set(12);
			minecraft.options.enableVsync().set(false);
			minecraft.options.textureFiltering().set(net.minecraft.client.TextureFilteringMethod.RGSS);
			minecraft.options.framerateLimit().set(260);
			SDLVideo.SDL_SetWindowSize(minecraft.getWindow().handle(), 1920, 1080);
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = false;
			config.fisheyeSize = 4096;
			config.fisheyeFov = 210;
			config.renderScale = 200;
			minecraft.createWorldOpenFlows().openWorld("speed", () -> { });
		});
		context.waitFor(minecraft -> minecraft.level != null && minecraft.player != null && minecraft.gui.screen() == null, 20 * 60);
		context.waitTicks(20 * 15);

		measure(context, "not streaming", config -> { });
		measure(context, "210 deg, scale 100", config -> {
			config.spout = true;
			config.renderScale = 100;
		});
		measure(context, "210 deg, scale 150", config -> config.renderScale = 150);
		measure(context, "210 deg, scale 200", config -> config.renderScale = 200);
		measure(context, "equirect 4096, scale 200", config -> config.format = StreamConfig.Format.EQUIRECT);
		context.runOnClient(minecraft -> Streamer360.config().format = StreamConfig.Format.FISHEYE);
		context.runOnClient(minecraft -> Streamer360.config().spout = false);
		context.runOnClient(Minecraft::disconnectWithSavingScreen);
		context.waitFor(minecraft -> minecraft.level == null && minecraft.getSingleplayerServer() == null, 20 * 60);
		context.waitTicks(40);
		context.setScreen(TitleScreen::new);
	}

	private static void measure(ClientGameTestContext context, String name, Consumer<StreamConfig> change) {
		context.runOnClient(minecraft -> change.accept(Streamer360.config()));
		context.waitTicks(50);
		context.computeOnClient(minecraft -> com.streamer360.capture.StageTimes.report());
		int[] fps = new int[3];
		for (int i = 0; i < 3; i++) {
			context.waitTicks(21);
			fps[i] = context.computeOnClient(Minecraft::getFps);
		}
		System.out.printf("S360 %-30s %4d %4d %4d fps  %s%n", name, fps[0], fps[1], fps[2], Streamer360.capture().info());
		System.out.println("S360    ms, card/thread: " + context.computeOnClient(minecraft -> com.streamer360.capture.StageTimes.report()));
	}

	private static void copy(Path from, Path to) {
		try (Stream<Path> files = Files.walk(from)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				Path target = to.resolve(from.relativize(file).toString());
				if (Files.isDirectory(file)) Files.createDirectories(target);
				else Files.copy(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}
}
