package com.streamer360.test;

import com.streamer360.Streamer360;
import com.streamer360.output.OutputStats;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** In a game played by hand (gradlew runJarTest -Pplay=world), logs every two seconds how many frames really went out. */
public final class StatsLog implements ClientModInitializer {
	private long since = System.nanoTime();
	private long spout;
	private long ndi;

	@Override
	public void onInitializeClient() {
		if (!Boolean.getBoolean("s360.logStats")) return;
		ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
			double seconds = (System.nanoTime() - since) / 1e9;
			if (seconds < 2) return;
			OutputStats stats = Streamer360.capture().outputs().stats();
			System.out.printf("S360 game %d fps, Spout %.0f, NDI %.0f, minimised %b, paused %b, window %dx%d%n", minecraft.getFps(),
				(stats.spout().frames() - spout) / seconds, (stats.ndi().frames() - ndi) / seconds,
				minecraft.getWindow().isIconified(), minecraft.isPaused(), minecraft.getWindow().getWidth(), minecraft.getWindow().getHeight());
			since = System.nanoTime();
			spout = stats.spout().frames();
			ndi = stats.ndi().frames();
		});
	}
}
