package com.streamer360.test;

import com.mojang.blaze3d.platform.NativeImage;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.output.OutputStats;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Screenshot;

/** An ordinary world: how fast each setting is, and pictures at rest and in motion. Only runs when asked for. */
public final class LandscapeTest implements FabricClientGameTest {
	private static final Path SHOTS = Path.of(System.getProperty("s360.shots", "shots"));
	private static final String PREFIX = FabricLoader.getInstance().isModLoaded("radiante") ? "rad-" : "land-";
	private static final boolean RADIANTE = FabricLoader.getInstance().isModLoaded("radiante");

	@Override
	public void runTest(ClientGameTestContext context) {
		if (!System.getProperty("s360.case", "all").equals("landscape")) return;
		context.runOnClient(minecraft -> {
			SHOTS.toFile().mkdirs();
			minecraft.options.renderDistance().set(12);
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = false;
		});
		try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
				.adjustSettings(settings -> settings.setSeed("360")).create()) {
			var server = world.getServer();
			server.runCommand("gamemode spectator @a");
			server.runCommand("time set 2500");
			server.runCommand("execute as @a at @s run tp @s ~ ~4 ~ 180 0");
			context.waitTicks(20 * 12);
			fps(context, "no streaming", 0);
			// The game's own view of a spot, to hold against the same spot in the pictures.
			context.runOnClient(minecraft -> minecraft.player.setYRot(100));
			context.waitTicks(10);
			context.takeScreenshot("game-west");
			context.runOnClient(minecraft -> minecraft.player.setYRot(180));
			context.waitTicks(5);
			setup(context, "fisheye-4096", config -> config.spout = true, 4096);
			picture(context, PREFIX + "fisheye-4096");
			setup(context, RADIANTE ? "fisheye-4096 rays 100" : "fisheye-4096 scale 200",
				config -> config.renderScale = 2 * (config.rayScale = 100), 4096);
			picture(context, PREFIX + "fisheye-4096-200");
			context.runOnClient(minecraft -> {
				Streamer360.config().renderScale = 100;
				Streamer360.config().rayScale = 50;
			});
			if (!RADIANTE) setup(context, "fisheye-8192", config -> {
				config.renderScale = 100;
				config.fisheyeSize = 8192;
			}, 8192);
			setup(context, "equirect-4096", config -> config.format = StreamConfig.Format.EQUIRECT, 4096);
			picture(context, PREFIX + "equirect-4096");
			if (!RADIANTE) setup(context, "equirect-8192", config -> config.equirectWidth = 8192, 8192);
			setup(context, "fisheye-4096 in motion", config -> {
				config.format = StreamConfig.Format.FISHEYE;
				config.fisheyeSize = 4096;
			}, 4096);
			// Turning and flying at once, taken on the way.
			for (int i = 0; i < 30; i++) {
				float turn = 180 + 4 * i;
				context.runOnClient(minecraft -> {
					minecraft.player.setYRot(turn);
					minecraft.player.setPos(minecraft.player.position().add(0.3, 0.05, 0));
				});
				context.waitTick();
			}
			picture(context, PREFIX + "moving");
			context.runOnClient(minecraft -> Streamer360.config().spout = false);
		}
	}

	private void setup(ClientGameTestContext context, String name, Consumer<StreamConfig> change, int width) {
		context.runOnClient(minecraft -> change.accept(Streamer360.config()));
		context.waitFor(minecraft -> Streamer360.capture().info().width() == width
			&& Streamer360.capture().info().method() == (RADIANTE ? Capture.Method.TRACED : Capture.Method.FACES), 20 * 200);
		context.waitTicks(20);
		fps(context, name, width);
	}

	private void fps(ClientGameTestContext context, String name, int width) {
		long before = Streamer360.capture().outputs().stats().spout().frames();
		long start = System.nanoTime();
		context.waitTicks(80);
		double seconds = (System.nanoTime() - start) / 1e9;
		OutputStats stats = Streamer360.capture().outputs().stats();
		int game = context.computeOnClient(minecraft -> minecraft.getFps());
		System.out.printf("S360 %-26s game %4d fps, streamed %6.1f fps, dropped %d, %s%n", name, game,
			(stats.spout().frames() - before) / seconds, stats.dropped(), Streamer360.capture().info());
	}

	private void picture(ClientGameTestContext context, String name) {
		AtomicReference<NativeImage> taken = new AtomicReference<>();
		context.runOnClient(minecraft -> Screenshot.takeScreenshot(Streamer360.capture().picture(), taken::set));
		context.waitFor(minecraft -> taken.get() != null);
		try (NativeImage image = taken.get()) {
			image.writeToFile(SHOTS.resolve(name + ".png"));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}
}
