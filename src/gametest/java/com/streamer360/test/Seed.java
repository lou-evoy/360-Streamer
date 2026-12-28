package com.streamer360.test;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/** The game's folder is emptied before every test: brings files into it, such as DLSS and Radiante's settings. */
public final class Seed implements PreLaunchEntrypoint {
	@Override
	public void onPreLaunch() {
		Path seed = Path.of(System.getProperty("s360.seed", ""));
		if (!seed.toString().isEmpty() && Files.isDirectory(seed)) SpeedTest.copy(seed, FabricLoader.getInstance().getGameDir());
	}
}
