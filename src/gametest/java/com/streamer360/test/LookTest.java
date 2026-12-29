package com.streamer360.test;

import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.capture.StageTimes;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * The mod's own look: whether it is steady, sound in every kind of place, switches cleanly and is fast. In a world made
 * from a fixed seed, so nothing else is needed: gradlew runClientGameTest -Pcase=look-steady, look-scenes, look-switch,
 * look-speed, or look-all for all of them. [-PextraMods=folder] with Sodium and others. Pictures go to build/shots.
 */
public final class LookTest implements FabricClientGameTest {
	private static final Path SHOTS = Path.of(System.getProperty("s360.shots", "shots"));
	private static final int FRAMES = 16;

	/**
	 * How much of the land, and of the water, may go up and down again in 16 frames of standing still, and from which size
	 * of a swing on. Without the look none does; with shadows that jump at every other frame it was 0.14% to 1.2% of the
	 * land, with waves too fine for the far water 0.33% of the water.
	 */
	private static final double FLICKER = 0.0002;
	private static final int SWING = 6;
	private static final double WATER_FLICKER = 0.001;
	private static final int WATER_SWING = 12;
	/** How much of the rain has to remain with the look on. */
	private static final double RAIN = 0.5;
	/** Trees and ground at the meadow, sand and water at the shore. */
	private static final int[] AREA = {200, 500, 1024, 768};

	/**
	 * Walking and turning always make leaves and waves shimmer. The limits, in percent of the land and of the water, lie a
	 * tenth above what 2.6.0 had, so that it does not get worse; turning
	 * has more since leaves are darker in their own shadow.
	 */
	private record Spot(String name, String at, double walk, double turn, double walkWater, double turnWater) {
		Spot(String name, String at) {
			this(name, at, 0, 0, 0, 0);
		}
	}

	/** Not in the middle of a block, or the edges of blocks around would lie where two views meet. */
	private static final Spot MEADOW = new Spot("meadow", "160.23 67 256.37 180 0", 9.3, 2.5, 9, 19.5);
	private static final Spot SHORE = new Spot("shore", "64.23 66 64.37 180 0", 2.3, 1.4, 11.2, 18.5);
	private static final Spot ABOVE = new Spot("above", "64.23 92 64.37 180 0", 2.3, 1.7, 1, 11.2);
	private static final Spot FOREST = new Spot("forest", "-2143.77 69 -255.63 180 0");

	/** Over the trees, where leaves throw shadows on leaves. */
	private static final Spot CROWNS = new Spot("crowns", "-2143.77 86 -255.63 180 20");

	/** Glowstone and shroomlight of the scene with the lamps; the others have hardly a pattern to lose. */
	private static final int[][] LAMPS = {{157, 69, 251}, {161, 69, 251}};

	private record Shown(BufferedImage image, String caption) {
	}

	private final List<String> failures = new ArrayList<>();
	private final List<String> logged = java.util.Collections.synchronizedList(new ArrayList<>());
	private final List<Shown> sheet = new ArrayList<>();
	private ClientGameTestContext context;
	private String which;
	private int checks;
	private volatile long deadline;

	@Override
	public void runTest(ClientGameTestContext context) {
		which = System.getProperty("s360.case", "all");
		if (!which.startsWith("look-")) return;
		this.context = context;
		watch();
		listen();
		context.runOnClient(minecraft -> {
			SHOTS.toFile().mkdirs();
			var options = minecraft.options;
			options.renderDistance().set(12);
			options.simulationDistance().set(5);
			options.enableVsync().set(false);
			options.framerateLimit().set(260);
			options.particles().set(ParticleStatus.MINIMAL);
			options.cloudStatus().set(CloudStatus.FANCY);
			options.chunkSectionFadeInTime().set(0.0);
			StreamConfig config = Streamer360.config();
			config.spout = config.ndi = config.look = false;
			config.format = StreamConfig.Format.FISHEYE;
			config.fisheyeSize = config.equirectWidth = 4096;
			config.fisheyeFov = 210;
			config.renderScale = 100;
			config.windowView = StreamConfig.WindowView.GAME;
		});
		context.getInput().resizeWindow(1920, 1080);
		try (TestSingleplayerContext world = context.worldBuilder().setUseConsistentSettings(false)
				.adjustSettings(settings -> settings.setSeed("360")).create()) {
			run("gamerule send_command_feedback false", "gamerule spawn_mobs false", "gamerule advance_weather false",
				"gamerule random_tick_speed 0", "gamerule spawn_wandering_traders false", "gamerule spawn_patrols false",
				"gamemode spectator @a", "weather clear", "time set 6000");
			change(config -> config.spout = true);
			part("look-switch", this::switching);
			part("look-steady", this::steady);
			part("look-scenes", this::scenes);
			part("look-speed", this::speed);
			change(config -> config.spout = config.ndi = config.look = false);
		}
		deadline = 0;
		if (checks == 0) throw new AssertionError("There is no case " + which);
		if (!failures.isEmpty()) {
			System.out.println("S360 LOOK " + failures.size() + " OF " + checks + " FAILED: " + String.join(", ", failures));
			throw new AssertionError("The look failed: " + String.join(", ", failures));
		}
		System.out.println("S360 LOOK ALL PASSED (" + checks + " checks)");
	}

	private void part(String name, Runnable part) {
		if (!which.equals("look-all") && !which.equals(name)) return;
		deadline = System.nanoTime() + 8 * 60_000_000_000L;
		logged.clear();
		long began = System.nanoTime();
		try {
			part.run();
		} catch (RuntimeException | AssertionError e) {
			e.printStackTrace(System.out);
			check(name + " runs to its end", false, "%s", e);
		}
		check(name + " log", logged.isEmpty(), "%d errors %s", logged.size(), logged.isEmpty() ? "" : logged.getFirst());
		System.out.printf("S360 %s took %.0f s%n", name, (System.nanoTime() - began) / 1e9);
	}

	// Steadiness

	private void steady() {
		for (Spot spot : List.of(MEADOW, CROWNS, SHORE, ABOVE)) {
			go(spot);
			boolean[] water = water();
			for (int time : spot == MEADOW ? new int[] {6000, 1500, 11400} : spot == CROWNS ? new int[] {10500, 2000} : new int[] {6000}) {
				run("time set " + time);
				look(false);
				Frames.Series plain = Frames.take(context, FRAMES, false, null);
				look(true);
				Frames.Series look = Frames.take(context, FRAMES, false, null);
				boolean[] moving = LookMath.moving(plain.light, plain.width, plain.height, true);
				for (int j = 0; j < moving.length; j++) moving[j] |= water[j];
				var before = LookMath.change(plain.light, plain.width, plain.height, moving, SWING);
				var now = LookMath.change(look.light, look.width, look.height, moving, SWING);
				String name = "steady " + spot.name + " " + time;
				check(name, now.flicker() < FLICKER, "%s; plain %s; %.1f ms a frame", now, before, look.milliseconds());
				worst(name, look, look.light, now);
				course(spot.name + " " + time, water, look.milliseconds());
				if (spot == MEADOW || spot == CROWNS) continue;
				boolean[] land = LookMath.others(water, plain.width);
				before = LookMath.change(plain.light, plain.width, plain.height, land, WATER_SWING);
				now = LookMath.change(look.light, look.width, look.height, land, WATER_SWING);
				check("steady water " + spot.name, now.flicker() < WATER_FLICKER, "%s; plain %s", now, before);
				worst("steady water " + spot.name, look, look.light, now);
			}
			if (spot == CROWNS) continue;
			double[] from = context.computeOnClient(m -> new double[] {m.player.getX(), m.player.getY(), m.player.getZ()});
			run("time set 3000");
			moving("walk " + spot.name, spot.walk, spot.walkWater, water, false, (minecraft, i) -> {
				minecraft.player.setPos(from[0] + 0.03 * i, from[1], from[2] + 0.02 * i);
				minecraft.player.setOldPosAndRot();
			});
			moving("turn " + spot.name, spot.turn, spot.turnWater, water, true, (minecraft, i) -> {
				minecraft.player.setPos(from[0], from[1], from[2]);
				minecraft.player.setYRot(180 + 0.1F * i);
				minecraft.player.setOldPosAndRot();
			});
		}
	}

	/** Two seconds of a part of the picture: shadows that stand still and then jump are missed by a few frames. */
	private void course(String name, boolean[] water, double milliseconds) {
		int count = Math.clamp((int) (2600 / milliseconds) + 1, 100, 450);
		Frames.Series s = Frames.take(context, count, false, null, AREA);
		int whole = Streamer360.config().fisheyeSize;
		boolean[] wet = LookMath.part(water, whole, s);
		var land = LookMath.course(s, wet, 8);
		check("even " + name, land.worst() < Math.max(3 * land.median(), 0.1) && land.median() < 0.2, "%s in %.1f s", land,
			(s.times[count - 1] - s.times[0]) / 1e9);
		int wetPixels = 0;
		boolean[] dry = new boolean[wet.length];
		for (int j = 0; j < wet.length; j++) {
			dry[j] = !wet[j] || Math.hypot(s.left + j % s.width - whole / 2.0, s.upper + j / s.width - whole / 2.0) > whole / 2.0 - 3;
			if (!dry[j]) wetPixels++;
		}
		if (wetPixels < dry.length / 20) return;
		var water8 = LookMath.course(s, dry, 8);
		check("even water " + name, water8.worst() < Math.max(3 * water8.median(), 1), "%s", water8);
	}

	private void moving(String name, double most, double mostWater, boolean[] water, boolean turning, Frames.Move move) {
		look(false);
		Frames.Series plain = Frames.take(context, FRAMES, false, move);
		look(true);
		Frames.Series look = Frames.take(context, FRAMES, false, move);
		byte[][] a = plain.light;
		byte[][] b = look.light;
		if (turning) {
			double step = Math.toRadians(0.1);
			byte[][] first = {a[0], a[1]};
			if (LookMath.difference(LookMath.turnedBack(first, plain.width, step)[1], a[0])
				> LookMath.difference(LookMath.turnedBack(first, plain.width, -step)[1], a[0])) step = -step;
			a = LookMath.turnedBack(a, plain.width, step);
			b = LookMath.turnedBack(b, plain.width, step);
		}
		boolean[] land = LookMath.others(water, plain.width);
		boolean[] dry = LookMath.others(land, plain.width);
		byte[][] shading = LookMath.shading(a, b);
		var shade = LookMath.change(shading, plain.width, plain.height, dry, 24);
		check(name, shade.flicker() * 100 < most, "%.2f%% of land flickers, at most %.1f%%", shade.flicker() * 100, most);
		worst(name, look, b, shade);
		var wet = LookMath.change(shading, plain.width, plain.height, land, 12);
		check(name + " water", wet.flicker() * 100 < mostWater, "%.2f%% of water flickers, at most %.1f%%", wet.flicker() * 100, mostWater);
		worst(name + " water", look, b, wet);
	}

	/** Where the picture shows water, found by following the line of sight of every eighth pixel. */
	private boolean[] water() {
		int size = Streamer360.config().fisheyeSize;
		double half = Math.toRadians(Streamer360.config().fisheyeFov / 2.0);
		int cells = size / 8;
		boolean[] found = context.computeOnClient(minecraft -> {
			boolean[] wet = new boolean[cells * cells];
			Vec3 eye = minecraft.player.getEyePosition();
			for (int i = 0; i < wet.length; i++) {
				double x = (i % cells + 0.5) / cells * 2 - 1;
				double y = 1 - (i / cells + 0.5) / cells * 2;
				double r = Math.hypot(x, y);
				if (r > 1 || r * half < Math.PI / 2) continue;
				double flat = Math.sin(r * half) / r;
				var hit = minecraft.level.clip(new ClipContext(eye, eye.add(x * flat * 250, Math.cos(r * half) * 250, y * flat * 250),
					ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, CollisionContext.empty()));
				wet[i] = hit.getType() == HitResult.Type.BLOCK && !minecraft.level.getFluidState(hit.getBlockPos()).isEmpty();
			}
			return wet;
		});
		boolean[] result = new boolean[size * size];
		for (int j = 0; j < result.length; j++) result[j] = found[j / size / 8 * cells + j % size / 8];
		return result;
	}

	/** Two frames in a row where they flicker most, side by side, and what goes up and down between all of them. */
	private void worst(String name, Frames.Series s, byte[][] light, LookMath.Change change) {
		final int tile = 256;
		int across = s.width / tile;
		long[] sums = new long[across * (s.height / tile)];
		for (int j = 0; j < change.turns().length; j++) {
			int row = j / s.width / tile;
			int column = j % s.width / tile;
			if (row * across + column < sums.length && column < across) sums[row * across + column] += change.turns()[j] & 255;
		}
		int most = 0;
		for (int i = 0; i < sums.length; i++) if (sums[i] > sums[most]) most = i;
		int x0 = Math.clamp(most % across * tile - tile / 2, 0, s.width - 2 * tile);
		int y0 = Math.clamp(most / across * tile - tile / 2, 0, s.height - 2 * tile);
		BufferedImage image = new BufferedImage(6 * tile + 20, 2 * tile, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 2 * tile; y++) {
			for (int x = 0; x < 2 * tile; x++) {
				int j = (y0 + y) * s.width + x0 + x;
				image.setRGB(x, y, (light[light.length - 2][j] & 255) * 0x10101);
				image.setRGB(x + 2 * tile + 10, y, (light[light.length - 1][j] & 255) * 0x10101);
				image.setRGB(x + 4 * tile + 20, y, Math.min(255, (change.turns()[j] & 255) * 6) * 0x10101);
			}
		}
		save(image, name);
		BufferedImage all = new BufferedImage(s.width / 4, s.height / 4, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < all.getHeight(); y++) {
			for (int x = 0; x < all.getWidth(); x++) {
				int high = 0;
				for (int i = 0; i < 16; i++) high = Math.max(high, change.turns()[(y * 4 + i / 4) * s.width + x * 4 + i % 4] & 255);
				all.setRGB(x, y, Math.min(255, high * 6) * 0x10101);
			}
		}
		save(all, name + " all");
	}

	// Scenes

	private void scenes() {
		run("gamerule advance_time false");
		go(MEADOW);
		scene("day", 3000, 0.6, 1.5);
		scene("sunset", 12300, 0.6, 1.6);
		scene("night", 18000, 0.5, 2.3); // The moon lights the sky.
		scene("sunrise", 23300, 0.6, 1.6);
		run("weather rain");
		context.waitTicks(120);
		scene("rain", 3000, 0.6, 1.5);
		rain();
		// In front of the player, who looks north; the light blocks in a row, then a pool of lava behind them.
		run("fill 156 66 248 165 70 254 air", "fill 156 65 246 165 65 254 stone", "setblock 157 69 251 glowstone",
			"setblock 159 69 251 sea_lantern", "setblock 161 69 251 shroomlight", "setblock 163 69 251 pearlescent_froglight",
			"setblock 165 66 251 lantern", "setblock 156 66 251 torch");
		context.waitTicks(40);
		scene("lamps", 18000, 0.5, 1.8);
		run("fill 156 65 246 165 65 253 lava");
		context.waitTicks(40);
		scene("lava", 18000, 0.5, 1.8);
		scene("lava by day", 6000, 0.5, 1.6);
		go(SHORE);
		scene("water near", 3000, 0.5, 1.5);
		scene("water at sunset", 12300, 0.5, 1.6);
		go(ABOVE);
		scene("water far", 3000, 0.5, 1.5);
		change(config -> config.format = StreamConfig.Format.EQUIRECT);
		scene("water far equirect", 3000, 0.5, 1.5);
		change(config -> config.format = StreamConfig.Format.FISHEYE);
		run("fill 28 54 -4 36 62 4 water");
		go(new Spot("under water", "32.23 57 0.37 180 0"));
		scene("under water", 6000, 0.5, 1.8);
		// One low in the air, one where the clouds are.
		for (int y : new int[] {120, 190}) {
			run("fill 28 " + y + " -4 36 " + (y + 6) + " 4 stone hollow");
			go(new Spot("room", "32.23 " + (y + 2) + " 0.37 180 0"));
			look(true);
			context.waitTicks(60); // The mist takes a moment to stay outside.
			scene(y == 120 ? "closed room" : "closed room in the clouds", 6000, 0.5, 1.5);
			run("fill 28 " + y + " -4 36 " + (y + 6) + " 4 air");
		}
		go(FOREST);
		scene("forest", 3000, 0.5, 1.5);
		run("execute in minecraft:the_nether run tp @a 0.23 45 0.37 180 0");
		settle();
		run("execute in minecraft:the_nether run fill -16 33 -16 16 56 16 air");
		settle();
		scene("nether", -1, 0.5, 1.8);
		run("execute in minecraft:the_end run tp @a 60.23 75 0.37 90 0");
		settle();
		scene("end", -1, 0.5, 1.8);
		run("execute in minecraft:overworld run tp @a " + MEADOW.at, "gamerule advance_time true");
		settle();
		sheet();
	}

	/** Whether drops are seen in front of the clouds and the open sky as they are without the look. */
	private void rain() {
		run("weather clear");
		context.waitTicks(140);
		// Everything stands still, drops as well, so that only what is switched differs.
		run("tick freeze");
		look(true);
		double fov = Streamer360.config().fisheyeFov;
		Frames.Series dry = null;
		boolean[] clouds = null;
		double x = 0;
		// High above the ground, wherever there are clouds overhead: they drift, so it is another place each time.
		for (int i = 0; i < 12 && (clouds == null || count(clouds) < 300_000); i++) {
			x = 160.23 + 40 * i;
			run("tp @a " + x + " 150 256.37 180 0");
			context.waitTicks(20);
			dry = Frames.take(context, 1, true, null);
			clouds = LookMath.clouds(dry, fov);
		}
		check("clouds overhead", count(clouds) >= 300_000, "%d pixels", count(clouds));
		clouds(CloudStatus.OFF);
		int none = count(LookMath.clouds(Frames.take(context, 1, true, null), fov));
		// The sky close to the sun is as pale as a cloud and counts as one.
		check("clouds can be switched off", none < count(clouds) / 7, "%d pixels are left", none);
		clouds(CloudStatus.FANCY);
		look(false);
		Frames.Series plainDry = Frames.take(context, 1, false, null);
		long then = context.computeOnClient(minecraft -> minecraft.level.getGameTime());
		run("tick unfreeze", "weather rain");
		context.waitTicks(140);
		run("tick freeze");
		context.waitTicks(10);
		// Back under the same clouds.
		run("tp @a " + (x - 0.03 * (context.computeOnClient(minecraft -> minecraft.level.getGameTime()) - then)) + " 150 256.37 180 0");
		context.waitTicks(20);
		Frames.Series plain = Frames.take(context, 1, true, null);
		look(true);
		Frames.Series look = Frames.take(context, 1, true, null);
		run("tick unfreeze", "weather clear");
		boolean[] open = new boolean[clouds.length];
		int size = look.width;
		for (int j = 0; j < open.length; j++) {
			open[j] = !clouds[j] && Math.hypot(j % size - size / 2.0, j / size - size / 2.0) < 30 / (fov / 2) * size / 2;
		}
		for (boolean[] where : new boolean[][] {clouds, open}) {
			double seen = LookMath.drops(look, where) - LookMath.drops(dry, where);
			double usual = LookMath.drops(plain, where) - LookMath.drops(plainDry, where);
			check("rain in front of the " + (where == clouds ? "clouds" : "sky"), usual > 0.5 && seen > usual * RAIN,
				"drops on %.2f%% of pixels, plain %.2f%%", seen, usual);
		}
		show("rain and clouds", look, plain);
		context.waitTicks(100);
		go(MEADOW);
	}

	private static int count(boolean[] pixels) {
		int count = 0;
		for (boolean pixel : pixels) if (pixel) count++;
		return count;
	}

	private void clouds(CloudStatus status) {
		context.runOnClient(minecraft -> minecraft.options.cloudStatus().set(status));
		context.waitTicks(10);
	}

	private void scene(String name, int time, double darkest, double brightest) {
		if (time >= 0) run("time set " + time);
		look(false);
		Frames.Series plain = Frames.take(context, 1, true, null);
		look(true);
		Frames.Series look = Frames.take(context, 1, true, null);
		StreamConfig config = Streamer360.config();
		boolean circle = config.format == StreamConfig.Format.FISHEYE;
		var broken = LookMath.broken(look, plain, circle);
		int before = failures.size();
		check("scene " + name + " whole", broken.black() < 0.0002 && broken.white() < 0.02 && broken.specks() < 40 && broken.outside() == 0
			&& broken.alpha() == 255, "%s", broken);
		var seams = LookMath.seams(look, circle, config.fisheyeFov);
		var plainSeams = LookMath.seams(plain, circle, config.fisheyeFov);
		check("scene " + name + " seams", seams.rough() < Math.max(1.3, Math.min(plainSeams.rough(), 2.2) * 1.25), "%s, plain %s", seams, plainSeams);
		double[] was = LookMath.brightness(plain, circle);
		double[] is = LookMath.brightness(look, circle);
		check("scene " + name + " brightness", is[0] > was[0] * darkest - 2 && is[0] < was[0] * brightest + 4 && is[1] < was[1] + 0.03,
			"mean %.1f, plain %.1f; full white %.2f%%, plain %.2f%%", is[0], was[0], is[1] * 100, was[1] * 100);
		if (name.startsWith("closed room")) {
			double brighter = LookMath.brighter(look, plain);
			check("scene " + name + " lets no light in", brighter < 0.0001, "%.4f%% of pixels clearly brighter", brighter * 100);
		}
		if (name.equals("lamps")) {
			for (int[] lamp : LAMPS) {
				double[] eye = context.computeOnClient(m -> new double[] {m.player.getX(), m.player.getEyeY(), m.player.getZ()});
				double[] at = LookMath.place(lamp[0] + 0.5 - eye[0], lamp[1] + 0.5 - eye[1], lamp[2] + 1 - eye[2], look.width, look.height, true,
					config.fisheyeFov);
				double[] lit = LookMath.spread(look, at, 50);
				double[] own = LookMath.spread(plain, at, 50);
				check("lamp " + lamp[0] + " keeps its pattern", lit[1] > own[1] * 0.4, "contrast %.1f at %.0f, plain %.1f at %.0f", lit[1], lit[0], own[1], own[0]);
			}
		}
		show(name + (failures.size() > before ? "  FAILED" : ""), look, plain);
	}

	/** With the look on the left, without it on the right. */
	private void show(String name, Frames.Series look, Frames.Series plain) {
		int shrink = look.width / 1024;
		int width = look.width / shrink;
		BufferedImage image = new BufferedImage(width * 2, look.height / shrink, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < image.getHeight(); y++) {
			for (int x = 0; x < width * 2; x++) {
				Frames.Series s = x < width ? look : plain;
				int rgb = 0;
				for (int c = 0; c < 3; c++) {
					int sum = 0;
					for (int i = 0; i < shrink * shrink; i++) sum += s.colour(0, x % width * shrink + i % shrink, y * shrink + i / shrink, c);
					rgb = rgb << 8 | sum / (shrink * shrink);
				}
				image.setRGB(x, y, rgb);
			}
		}
		save(image, "scene " + name.replace("  FAILED", ""));
		sheet.add(new Shown(image, name));
	}

	private void sheet() {
		final int size = 560;
		final int columns = 3;
		int rows = (sheet.size() + columns - 1) / columns;
		BufferedImage all = new BufferedImage((size * 2 + 20) * columns, (size + 30) * rows, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = all.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 22));
		for (int i = 0; i < sheet.size(); i++) {
			Shown shown = sheet.get(i);
			int x = i % columns * (size * 2 + 20);
			int y = i / columns * (size + 30);
			int height = size * 2 * shown.image.getHeight() / shown.image.getWidth();
			g.drawImage(shown.image, x, y + 30 + (size - height) / 2, size * 2, height, null);
			g.setColor(shown.caption.endsWith("FAILED") ? Color.RED : Color.WHITE);
			g.drawString(shown.caption + "   (right: without the look)", x + 8, y + 23);
		}
		g.dispose();
		save(all, "sheet");
	}

	// Switching

	private void switching() {
		go(MEADOW);
		run("tick freeze");
		context.waitTicks(20);
		Frames.Series never = Frames.take(context, 1, true, null);
		Frames.Series again = Frames.take(context, 1, true, null);
		var neverUse = use();
		look(true);
		context.waitTicks(20);
		Frames.Series on = Frames.take(context, 1, true, null);
		look(false);
		context.waitTicks(20);
		Frames.Series off = Frames.take(context, 1, true, null);
		var offUse = use();
		// By more than one step of 255: the game itself is not exact to the last one.
		double same = LookMath.differing(never, again, 1);
		double after = LookMath.differing(never, off, 1);
		if (after > 0 || same > 0) System.out.println("S360 LOOK differ " + LookMath.where(never, again) + " / " + LookMath.where(never, off));
		check("off is as before", after <= same + 1e-6, "%.5f%% of pixels differ, %.5f%% without switching, %.1f%% with the look",
			after * 100, same * 100, LookMath.differing(never, on, 0) * 100);
		check("off gives its memory back", offUse.own() == neverUse.own(), "%s, before %s", offUse.names(), neverUse.names());
		run("tick unfreeze");
		look(true);
		GpuMemory.Use before = null;
		for (int round = 0; round < 3; round++) {
			String r = " round " + (round + 1);
			step("stream off" + r, config -> config.spout = false);
			var none = use();
			check("stream off gives its memory back" + r, none.own() == 0, "%s", none.names());
			step("stream on" + r, config -> config.spout = true);
			step("fisheye 1024" + r, config -> config.fisheyeSize = 1024);
			step("fisheye 8192" + r, config -> config.fisheyeSize = 8192);
			step("fisheye 180 degrees" + r, config -> {
				config.fisheyeSize = 4096;
				config.fisheyeFov = 180;
			});
			step("equirect 4096" + r, config -> config.format = StreamConfig.Format.EQUIRECT);
			step("equirect 2048" + r, config -> config.equirectWidth = 2048);
			step("scale 50" + r, config -> config.renderScale = 50);
			step("scale 200" + r, config -> config.renderScale = 200);
			step("picture in window" + r, config -> config.windowView = StreamConfig.WindowView.OUTPUT);
			step("look off" + r, config -> config.look = false);
			step("look on" + r, config -> {
				config.look = true;
				config.windowView = StreamConfig.WindowView.GAME;
				config.format = StreamConfig.Format.FISHEYE;
				config.fisheyeFov = 210;
				config.equirectWidth = 4096;
				config.renderScale = 100;
			});
			context.getInput().resizeWindow(1280, 720);
			step("smaller window" + r, config -> { });
			context.getInput().resizeWindow(1920, 1080);
			var reload = context.computeOnClient(Minecraft::reloadResourcePacks);
			context.waitFor(minecraft -> reload.isDone() && minecraft.gui.overlay() == null, 20 * 120);
			step("resources loaded again" + r, config -> { });
			for (String to : List.of("the_nether run tp @a 0.5 45 0.5", "the_end run tp @a 60.5 75 0.5", "overworld run tp @a " + MEADOW.at)) {
				run("execute in minecraft:" + to);
				settle();
				step(to.replaceAll(" .*", "") + r, config -> { });
			}
			// The game takes and drops some of its own from one moment to the next, so the most of two seconds counts.
			var use = use();
			for (int i = 0; i < 40; i++) {
				context.waitTick();
				var now = use();
				if (now.textureMegabytes() > use.textureMegabytes()) use = now;
			}
			System.out.printf("S360    memory%s %s%n", r, use);
			// The first round also fills what the game keeps for good.
			if (round == 2) check("memory stays the same", use.own() == before.own() && use.textures() <= before.textures() + 2
				&& use.textureMegabytes() < before.textureMegabytes() + 8, "%s, a round before %s", use, before);
			before = use;
		}
	}

	/** A change while streaming, after which there has to be a sound picture of the size asked for. */
	private void step(String name, Consumer<StreamConfig> change) {
		int errors = logged.size();
		change(change);
		context.waitTicks(15);
		StreamConfig config = Streamer360.config();
		Capture.Info info = Streamer360.capture().info();
		if (!config.anyOutput()) {
			check(name, info.method() == Capture.Method.NONE && logged.size() == errors, "%s", info);
			return;
		}
		boolean right = info.method() == Capture.Method.FACES && info.width() == config.width() && info.height() == config.height()
			&& info.note().isEmpty() && logged.size() == errors;
		Frames.Series s = Frames.take(context, 1, true, null);
		double[] bright = LookMath.brightness(s, config.format == StreamConfig.Format.FISHEYE);
		check(name, right && bright[0] > 4 && bright[0] < 250, "%dx%d, brightness %.0f%s", s.width, s.height, bright[0], right ? "" : ", " + info);
	}

	private GpuMemory.Use use() {
		return context.computeOnClient(minecraft -> GpuMemory.use());
	}

	// Speed

	private void speed() {
		context.runOnClient(minecraft -> minecraft.options.renderDistance().set(16));
		change(config -> {
			config.spout = false;
			config.ndi = true;
		});
		List<String> table = new ArrayList<>();
		table.add(String.format("%-28s %9s %9s %9s %9s", "", "ms", "fps", "worst 1%", "fps"));
		for (Spot spot : List.of(MEADOW, SHORE, FOREST)) {
			go(spot);
			run("time set 3000");
			for (StreamConfig.Format format : StreamConfig.Format.values()) {
				change(config -> config.format = format);
				double plain = 0;
				for (boolean on : new boolean[] {false, true}) {
					look(on);
					context.waitTicks(30);
					context.runOnClient(minecraft -> StageTimes.report());
					double[] times = Frames.times(context, 100);
					String stages = context.computeOnClient(minecraft -> StageTimes.report());
					double mean = java.util.Arrays.stream(times).average().orElse(0);
					int few = Math.max(1, times.length / 100);
					double worst = java.util.Arrays.stream(times, times.length - few, times.length).average().orElse(0);
					String name = spot.name + " " + format.name().toLowerCase() + (on ? " look" : " plain");
					table.add(String.format("%-28s %9.2f %9.0f %9.2f %9.0f", name, mean, 1000 / mean, worst, 1000 / worst));
					System.out.println("S360    " + name + ", card/thread: " + stages);
					if (on) check("speed " + spot.name + " " + format.name().toLowerCase(), mean < 1000 / 60.0 && worst < 1000 / 30.0,
						"%.2f ms, worst 1%% %.2f ms, plain %.2f ms", mean, worst, plain);
					else plain = mean;
				}
			}
		}
		table.forEach(line -> System.out.println("S360 TABLE " + line));
		change(config -> {
			config.format = StreamConfig.Format.FISHEYE;
			config.ndi = false;
			config.spout = true;
		});
		context.runOnClient(minecraft -> minecraft.options.renderDistance().set(12));
	}

	// Helpers

	private void check(String name, boolean right, String numbers, Object... values) {
		checks++;
		if (!right) failures.add(name);
		System.out.println("S360 LOOK " + (right ? "PASS " : "FAIL ") + name + ": " + String.format(numbers, values));
	}

	private void change(Consumer<StreamConfig> change) {
		context.runOnClient(minecraft -> change.accept(Streamer360.config()));
	}

	private void look(boolean on) {
		change(config -> config.look = on);
		context.waitTicks(25);
	}

	/** On the server's own thread: a teleport waits for chunks, which only that thread can load. */
	private void run(String... commands) {
		context.runOnClient(minecraft -> {
			var server = minecraft.getSingleplayerServer();
			for (String command : commands) server.execute(() -> server.getCommands().performPrefixedCommand(
				server.createCommandSourceStack().withSuppressedOutput(), command));
		});
		context.waitTicks(2);
	}

	private void go(Spot spot) {
		run("tp @a " + spot.at, "kill @e[type=!player]");
		settle();
	}

	/** Until the terrain around the player is there: no new chunk for two seconds and all of it drawn. */
	private void settle() {
		int still = 0;
		int before = -1;
		context.waitTicks(10);
		for (int i = 0; i < 20 * 40 && still < 40; i++) {
			context.waitTick();
			int now = context.computeOnClient(minecraft -> minecraft.level == null || !minecraft.levelRenderer.hasRenderedAllSections() ? -1
				: minecraft.level.getChunkSource().getLoadedChunksCount());
			still = now >= 0 && now == before ? still + 1 : 0;
			before = now;
		}
	}

	private void save(BufferedImage image, String name) {
		try {
			ImageIO.write(image, "png", SHOTS.resolve(which + "-" + name.replace(' ', '-') + ".png").toFile());
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	private void listen() {
		AbstractAppender appender = new AbstractAppender("look test", null, null, true, Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				if (event.getLevel().isMoreSpecificThan(Level.ERROR) || event.getLevel() == Level.WARN && event.getLoggerName().contains("360")) {
					logged.add(event.getLoggerName() + ": " + event.getMessage().getFormattedMessage());
				}
			}
		};
		appender.start();
		((Logger) LogManager.getRootLogger()).addAppender(appender);
	}

	private void watch() {
		deadline = System.nanoTime() + 8 * 60_000_000_000L;
		Thread.ofPlatform().daemon().start(() -> {
			while (deadline != 0) {
				if (System.nanoTime() > deadline) {
					System.out.println("S360 LOOK FAIL stuck for 8 minutes, giving up");
					Runtime.getRuntime().halt(3);
				}
				try {
					Thread.sleep(1000);
				} catch (InterruptedException e) {
					return;
				}
			}
		});
	}
}
