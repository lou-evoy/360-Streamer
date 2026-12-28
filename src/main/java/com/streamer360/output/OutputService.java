package com.streamer360.output;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.mixin.FrontendGpuDeviceAccessor;

/**
 * Keeps the outputs in step with the settings and hands finished pictures to them. Render thread only, apart from
 * {@link #stats()}. Whatever fails is retried by itself, so an output never needs switching off and on again.
 */
public final class OutputService {
	private static final long RETRY_NANOS = 2_000_000_000L;

	private NativeOutput output;
	private GpuBridge bridge;
	private boolean bridgeOpen;
	private int width;
	private int height;
	private long fenceValue;
	private long retryAt;
	private boolean failed;
	private volatile String error;
	private volatile OutputStats stats = OutputStats.NONE;
	private String applied = "";
	private boolean loggedFailure;
	private final OutputStats.State[] logged = {OutputStats.State.OFF, OutputStats.State.OFF};

	/** Brings the library in line with the settings; called every frame, also without a world. */
	public void update(StreamConfig config) {
		if (!config.anyOutput()) {
			// Switched off is gone for good, so switching on again is a fresh start.
			if (output != null) close();
			applied = "";
			failed = false;
			error = null;
			stats = OutputStats.NONE;
			return;
		}
		if (output != null && !output.healthy()) {
			close();
			fail(new OutputException("The graphics card dropped the outputs; starting them again"), config);
		}
		if (output == null) {
			if (waiting()) {
				publishFailure(config);
				return;
			}
			try {
				bridge = createBridge();
				output = NativeOutput.create(bridge.luid());
				applied = "";
				succeed();
			} catch (OutputException | RuntimeException e) {
				bridge = null;
				fail(e, config);
				return;
			}
		}
		String wanted = config.spout + "|" + config.spoutName + "|" + config.ndi + "|" + config.ndiName + "|"
			+ config.ndiMaxWidth + "|" + config.ndiFps;
		if (!wanted.equals(applied)) {
			output.setSpout(config.spout, config.spoutName);
			output.setNdi(config.ndi, config.ndiName, config.ndiMaxWidth, config.ndiFps);
			applied = wanted;
		}
		if (failed) {
			publishFailure(config);
		} else {
			stats = output.stats();
		}
		log("Spout", stats.spout(), 0);
		log("NDI", stats.ndi(), 1);
	}

	/** What the outputs do goes into the log, so a stream that broke can be explained afterwards. */
	private void log(String name, OutputStats.Channel channel, int index) {
		if (channel.state() == logged[index] || channel.state() == OutputStats.State.STARTING) return;
		logged[index] = channel.state();
		Streamer360.LOGGER.info("{} is {}{}", name, channel.state().name().toLowerCase(java.util.Locale.ROOT),
			channel.error().isEmpty() ? channel.width() > 0 ? " " + channel.width() + "x" + channel.height() : "" : ": " + channel.error());
	}

	/** Sends one picture: RGBA8, its first row at the top. */
	public void send(GpuTextureView picture, StreamConfig config) {
		if (output == null || waiting()) return;
		int w = picture.getWidth(0);
		int h = picture.getHeight(0);
		try {
			if (!bridgeOpen || w != width || h != height) {
				closeBridge();
				output.configure(w, h);
				width = w;
				height = h;
				bridgeOpen = true; // Also after a failed open: close() releases what had been imported.
				bridge.open(output, w, h);
				succeed();
			}
		} catch (OutputException | RuntimeException e) {
			closeBridge();
			fail(e, config);
			return;
		}
		int slot = output.acquire();
		if (slot < 0) return;
		boolean copied = false;
		try {
			bridge.copy(picture, slot, ++fenceValue);
			copied = true;
		} finally {
			if (copied) output.submit(slot, fenceValue);
			else output.cancel(slot);
		}
	}

	public OutputStats stats() {
		return stats;
	}

	public void close() {
		closeBridge();
		if (output != null) output.close();
		output = null;
		bridge = null;
		stats = OutputStats.NONE;
		applied = "";
	}

	private void closeBridge() {
		if (bridge != null && bridgeOpen) bridge.close();
		bridgeOpen = false;
	}

	private boolean waiting() {
		return failed && System.nanoTime() - retryAt < 0;
	}

	private void succeed() {
		failed = false;
		loggedFailure = false;
		error = null;
	}

	private void fail(Exception e, StreamConfig config) {
		failed = true;
		retryAt = System.nanoTime() + RETRY_NANOS;
		error = e.getMessage() == null ? e.toString() : e.getMessage();
		if (!loggedFailure) Streamer360.LOGGER.error("The outputs could not start; trying again every two seconds", e);
		loggedFailure = true;
		publishFailure(config);
	}

	private void publishFailure(StreamConfig config) {
		OutputStats.Channel channel = OutputStats.Channel.failed(error);
		stats = new OutputStats(0, 0, config.spout ? channel : OutputStats.Channel.OFF,
			config.ndi ? channel : OutputStats.Channel.OFF);
	}

	/** The graphics card's own memory in bytes, or 0 when it is not known. */
	public static long videoMemory() {
		return ((FrontendGpuDeviceAccessor) RenderSystem.getDevice()).s360$backend() instanceof VulkanDevice device ? VulkanBridge.videoMemory(device.vkDevice()) : 0;
	}

	private static GpuBridge createBridge() {
		GpuDeviceBackend backend = ((FrontendGpuDeviceAccessor) RenderSystem.getDevice()).s360$backend();
		return backend instanceof VulkanDevice device ? new VulkanBridge(device) : new OpenGlBridge();
	}
}
