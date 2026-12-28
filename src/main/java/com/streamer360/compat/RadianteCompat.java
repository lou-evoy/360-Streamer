package com.streamer360.compat;

import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.output.OutputService;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Radiante traces one ray per pixel, so a single render can look all around: the pack this installs makes it do that.
 * Radiante is optional and reached by name; whether it traces is asked through its public API, while choosing the pack
 * uses the methods its own screen calls.
 */
public final class RadianteCompat {
	private static final String PACK = "shaderpacks/" + RadiantePack.FOLDER;
	private static final float SCALE = 1.0E-4F;

	private static final ModContainer MOD = FabricLoader.getInstance().getModContainer("radiante").orElse(null);
	private static Access access;
	private static String problem;
	private static boolean packWritten;
	/** Whether the shaders in use are the pack's: only once they were built after it was chosen. */
	private static boolean live;
	private static boolean generationPaused;

	private record Access(MethodHandle tracing, MethodHandle selected, MethodHandle select, MethodHandle rebuild,
			MethodHandle compiling, MethodHandle busy, MethodHandle generating, MethodHandle generate, Field generatedFrames, Path packs) {
	}

	private RadianteCompat() {
	}

	public static boolean installed() {
		return MOD != null;
	}

	/** Whether Radiante draws the world right now. */
	public static boolean isTracing() {
		if (MOD == null || access() == null) return false;
		try {
			return (boolean) access.tracing.invoke();
		} catch (Throwable e) {
			return false;
		}
	}

	/** Whether its camera can look all around; sets that up when it is not so yet. */
	public static boolean ready() {
		if (problem != null) return false;
		try {
			if (!packWritten) {
				RadiantePack.write(MOD, access.packs);
				packWritten = true;
			}
			String selected = (String) access.selected.invoke();
			if (selected == null) return false; // Its settings are not loaded yet.
			if (!PACK.equals(selected)) {
				if (!(boolean) access.select.invoke(PACK)) {
					problem = "Radiante did not accept the 360° camera pack";
					return false;
				}
				Streamer360.LOGGER.info("Switched Radiante to the 360 degree camera pack");
				live = false;
				access.rebuild.invoke(Minecraft.getInstance());
				return false;
			}
			// Later builds, for another size or setting, are of the same pack, and the stream need not wait for them.
			if (!live) live = !building();
			return live;
		} catch (Throwable e) {
			problem = "Radiante cannot be used for 360°: " + e.getMessage();
			Streamer360.LOGGER.error("Could not set up Radiante's 360 degree camera", e);
			return false;
		}
	}

	/** Whether a change of the shaders is under way: waiting to be built, behind the wait screen, or being built. */
	private static boolean building() throws Throwable {
		var screen = Minecraft.getInstance().gui.screen();
		return (boolean) access.compiling.invoke() || (boolean) access.busy.invoke()
			|| screen != null && screen.getClass().getSimpleName().equals("ApplyingSettingsScreen");
	}

	/**
	 * The pack stays chosen between sessions and is an ordinary Radiante while nothing streams. It is made anew at every
	 * start, as an updated Radiante brings other shaders; one that cannot be edited gets its own pack back.
	 */
	public static void refreshPack() {
		if (MOD == null || access() == null) return;
		try {
			if (!PACK.equals((String) access.selected.invoke())) return;
			try {
				boolean changed = RadiantePack.write(MOD, access.packs);
				packWritten = true;
				if (changed) access.rebuild.invoke(Minecraft.getInstance());
			} catch (java.io.IOException e) {
				problem = "Radiante cannot be used for 360°: " + e.getMessage();
				Streamer360.LOGGER.error("Could not update Radiante's 360 degree camera; using its own pack", e);
				access.select.invoke((String) null);
				access.rebuild.invoke(Minecraft.getInstance());
			}
		} catch (Throwable e) {
			Streamer360.LOGGER.error("Could not reach Radiante", e);
		}
	}

	public static String status() {
		return problem != null ? problem : "Radiante is preparing its 360° camera…";
	}

	/**
	 * Radiante's frame generation makes up window frames from the traced picture's motion and depth, which are those of
	 * the surroundings, not of the window. None of its frames would be in a stream either, so it rests while one runs.
	 */
	public static void pauseFrameGeneration(boolean pause) {
		if (MOD == null || access() == null) return;
		try {
			if (pause && (boolean) access.generating.invoke()) {
				access.generate.invoke(0);
				generationPaused = true;
			} else if (!pause && generationPaused) {
				generationPaused = false;
				access.generate.invoke(access.generatedFrames.getInt(null)); // Stays off if it was switched off meanwhile.
			}
		} catch (Throwable e) {
			Streamer360.LOGGER.error("Could not pause Radiante's frame generation", e);
		}
	}

	private static long videoMemory = -1;

	private static Class<?> radiante(String name) throws ClassNotFoundException {
		return Class.forName("com.g2806.radiante.client." + name);
	}

	/** Whether Radiante is switched on, also while it is busy building. */
	public static boolean inUse() {
		if (MOD == null || access() == null) return false;
		try {
			return radiante("option.Options").getField("rayTracingEnabled").getBoolean(null);
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}

	/** Whether this graphics card can draw with Flux, Radiante's lighter tracer. */
	public static boolean fluxAvailable() {
		try {
			return inUse() && (boolean) radiante("pipeline.Pipeline").getMethod("fluxAvailable").invoke(null);
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}

	public static boolean usesFlux() {
		try {
			return (boolean) radiante("pipeline.Pipeline").getMethod("fluxChosen").invoke(null);
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}

	/** Does what choosing the tracer in Radiante's own settings does; the rest of the settings stay. */
	public static void useFlux(boolean flux) {
		try {
			Class<?> pipeline = radiante("pipeline.Pipeline");
			Class<?> presets = radiante("pipeline.Presets");
			Object active = pipeline.getMethod("getActivePresetName").invoke(pipeline.getField("INSTANCE").get(null));
			Object preset = presets.getMethod("byKey", String.class).invoke(null, active);
			if (preset != null) {
				active = presets.getField("key").get(pipeline.getMethod("byDefault", presets, boolean.class).invoke(null, preset, flux));
			}
			pipeline.getMethod("switchTracer", boolean.class, String.class).invoke(null, flux, active);
			pipeline.getMethod("savePipeline").invoke(null);
			access.rebuild.invoke(Minecraft.getInstance());
		} catch (Throwable e) {
			Streamer360.LOGGER.error("Could not switch Radiante's tracer", e);
		}
	}

	/**
	 * How many pixels can be traced before the card's memory runs out, next to a streamed picture of this many pixels.
	 * Measured: the path tracer takes about 320 bytes for a pixel and Flux about 210, the rest of the game 1.2 GB, and
	 * the picture with its copies for the outputs 20 bytes a pixel. Other programs, TouchDesigner for one, need some too.
	 */
	public static double affordablePixels(long picturePixels) {
		if (videoMemory < 0) videoMemory = OutputService.videoMemory();
		if (videoMemory == 0) return Double.MAX_VALUE;
		double left = videoMemory * 0.6 - 1.2e9 - 20.0 * picturePixels;
		return Math.max(500_000, left / (usesFlux() ? 210 : 320));
	}

	public static boolean frameGenerationPaused() {
		return generationPaused;
	}

	/**
	 * An ordinary projection that also tells the pack's shaders which way to look (camera.glsl).
	 *
	 * @param stripWidth share of the picture's width that the player's view takes, and stripHeight of its height; or 0
	 * @param toPicture turns the player's view into the picture's surroundings
	 */
	public static Matrix4f projection(Matrix4f game, StreamConfig config, float stripWidth, float stripHeight,
			Matrix4f toPicture) {
		boolean fisheye = config.format == StreamConfig.Format.FISHEYE;
		Matrix4f projection = new Matrix4f(game).m20(0).m21(0)
			.m03(((fisheye ? 2 : 1) + stripWidth / 2) * SCALE)
			.m13((float) Math.toRadians(fisheye ? config.fisheyeFov : 360) * SCALE);
		if (stripHeight <= 0) return projection;
		// The shaders look along +z, the game along -z.
		Quaternionf turn = toPicture.getNormalizedRotation(new Quaternionf());
		float sign = turn.w < 0 ? -SCALE : SCALE;
		return projection.m10(-turn.x * sign).m20(-turn.y * sign).m30(turn.z * sign).m33(stripHeight * SCALE);
	}

	private static Access access() {
		if (access != null || problem != null) return access;
		try {
			MethodHandles.Lookup lookup = MethodHandles.lookup();
			String root = "com.g2806.radiante.";
			Class<?> pack = Class.forName(root + "client.pipeline.PipelineShaderPack");
			Class<?> background = Class.forName(root + "client.gui.BackgroundRebuild");
			Class<?> generation = Class.forName(root + "client.render.FrameGeneration");
			Path folder = (Path) Class.forName(root + "client.RadianteClient").getField("radianceDir").get(null);
			if (folder == null) return null; // Not started yet.
			access = new Access(
				lookup.findStatic(Class.forName(root + "api.RadianteApi"), "isRayTracingEnabled",
					MethodType.methodType(boolean.class)),
				lookup.findStatic(pack, "shaderPackPath", MethodType.methodType(String.class)),
				lookup.findStatic(pack, "selectShaderPack", MethodType.methodType(boolean.class, String.class)),
				lookup.findStatic(background, "apply",
					MethodType.methodType(void.class, Minecraft.class)),
				lookup.findStatic(Class.forName(root + "client.gui.PipelineCompile"), "running",
					MethodType.methodType(boolean.class)),
				MethodHandles.privateLookupIn(background, lookup).findStatic(background, "busy",
					MethodType.methodType(boolean.class)),
				lookup.findStatic(generation, "isActive", MethodType.methodType(boolean.class)),
				lookup.findStatic(generation, "setGeneratedFrames", MethodType.methodType(void.class, int.class)),
				Class.forName(root + "client.option.Options").getField("generatedFrames"),
				folder.resolve("shaderpacks"));
		} catch (ReflectiveOperationException e) {
			problem = "This version of Radiante is not one this mod knows";
			Streamer360.LOGGER.error("Could not reach Radiante", e);
		}
		return access;
	}
}
