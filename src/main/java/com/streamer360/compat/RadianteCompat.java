package com.streamer360.compat;

import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;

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

	private record Access(MethodHandle tracing, MethodHandle selected, MethodHandle select, MethodHandle rebuild,
			MethodHandle compiling, Path packs) {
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
				access.rebuild.invoke(Minecraft.getInstance());
				return false;
			}
			return !(boolean) access.compiling.invoke();
		} catch (Throwable e) {
			problem = "Radiante cannot be used for 360°: " + e.getMessage();
			Streamer360.LOGGER.error("Could not set up Radiante's 360 degree camera", e);
			return false;
		}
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

	/** An ordinary projection that also tells the pack's shaders which way to look (camera.glsl). */
	public static Matrix4f projection(Matrix4f game, StreamConfig config) {
		boolean fisheye = config.format == StreamConfig.Format.FISHEYE;
		// Ninety degrees each way, for the parts of Radiante that only know a flat picture.
		return new Matrix4f(game).m00(1).m11(1).m20(0).m21(0)
			.m03((fisheye ? 2 : 1) * SCALE).m13((float) Math.toRadians(fisheye ? config.fisheyeFov : 360) * SCALE);
	}

	private static Access access() {
		if (access != null || problem != null) return access;
		try {
			MethodHandles.Lookup lookup = MethodHandles.lookup();
			String root = "com.g2806.radiante.";
			Class<?> pack = Class.forName(root + "client.pipeline.PipelineShaderPack");
			Path folder = (Path) Class.forName(root + "client.RadianteClient").getField("radianceDir").get(null);
			if (folder == null) return null; // Not started yet.
			access = new Access(
				lookup.findStatic(Class.forName(root + "api.RadianteApi"), "isRayTracingEnabled",
					MethodType.methodType(boolean.class)),
				lookup.findStatic(pack, "shaderPackPath", MethodType.methodType(String.class)),
				lookup.findStatic(pack, "selectShaderPack", MethodType.methodType(boolean.class, String.class)),
				lookup.findStatic(Class.forName(root + "client.gui.BackgroundRebuild"), "apply",
					MethodType.methodType(void.class, Minecraft.class)),
				lookup.findStatic(Class.forName(root + "client.gui.PipelineCompile"), "running",
					MethodType.methodType(boolean.class)),
				folder.resolve("shaderpacks"));
		} catch (ReflectiveOperationException e) {
			problem = "This version of Radiante is not one this mod knows";
			Streamer360.LOGGER.error("Could not reach Radiante", e);
		}
		return access;
	}
}
