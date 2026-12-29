package com.streamer360;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.fabricmc.loader.api.FabricLoader;

/** Everything the player can choose. Saved to config/360-streamer.json. */
public final class StreamConfig {
	public enum Format { FISHEYE, EQUIRECT }

	/** What the game window shows while streaming. */
	public enum WindowView { GAME, OUTPUT }

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final int MIN_SIZE = 512;
	public static final int MAX_SIZE = 16384;

	public Format format = Format.FISHEYE;
	/** Fisheye: width and height. Equirectangular: width, the height is half of it. */
	public int fisheyeSize = 4096;
	public int equirectWidth = 4096;
	public int fisheyeFov = 180;
	/** Degrees the dome's centre leans from straight up towards the front horizon. */
	public int domeTilt = 0;
	public boolean followYaw = true;
	public int yawOffset = 0;
	/** Resolution of the rendered faces against what the output needs, in percent. */
	public int renderScale = 100;
	/** Resolution rays are traced at against the output's, in percent. */
	public int rayScale = 50;
	public boolean blockOutline = false;
	/** Sun shadows, solid clouds, godrays and bloom over Minecraft's own look. */
	public boolean look = false;
	public WindowView windowView = WindowView.GAME;

	public boolean spout = false;
	public String spoutName = "Minecraft 360";
	public boolean ndi = false;
	public String ndiName = "Minecraft 360";
	public int ndiMaxWidth = 4096;
	public int ndiFps = 60;

	public int width() {
		return format == Format.FISHEYE ? fisheyeSize : equirectWidth;
	}

	public int height() {
		return format == Format.FISHEYE ? fisheyeSize : equirectWidth / 2;
	}

	public boolean anyOutput() {
		return spout || ndi;
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("360-streamer.json");
	}

	public static StreamConfig load() {
		Path file = file();
		StreamConfig config = null;
		if (Files.isRegularFile(file)) {
			try {
				config = GSON.fromJson(Files.readString(file), StreamConfig.class);
			} catch (IOException | JsonParseException e) {
				Streamer360.LOGGER.warn("Could not read {}; using the defaults", file, e);
			}
		}
		if (config == null) config = new StreamConfig();
		config.sanitize();
		return config;
	}

	public void sanitize() {
		if (format == null) format = Format.FISHEYE;
		if (windowView == null) windowView = WindowView.GAME;
		if (spoutName == null || spoutName.isBlank()) spoutName = "Minecraft 360";
		if (ndiName == null || ndiName.isBlank()) ndiName = "Minecraft 360";
		// Multiples of four keep the equirectangular height even, which NDI needs.
		fisheyeSize = Math.clamp(fisheyeSize, MIN_SIZE, MAX_SIZE) & ~3;
		equirectWidth = Math.clamp(equirectWidth, MIN_SIZE, MAX_SIZE) & ~3;
		fisheyeFov = Math.clamp(fisheyeFov, 90, 360);
		domeTilt = Math.clamp(domeTilt, 0, 90);
		yawOffset = Math.clamp(yawOffset, -180, 180);
		renderScale = Math.clamp(renderScale, 50, 200);
		rayScale = Math.clamp(rayScale, 25, 100);
		ndiMaxWidth = Math.clamp(ndiMaxWidth, 0, MAX_SIZE);
		ndiFps = Math.clamp(ndiFps, 1, 240);
	}

	public void save() {
		sanitize();
		Path file = file();
		Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(temporary, GSON.toJson(this));
			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			Streamer360.LOGGER.warn("Could not save {}", file, e);
		}
	}
}
