package com.streamer360.capture;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.GpuFormat;

/** A texture the world is drawn to in place of the window. */
final class FaceTarget extends TextureTarget {
	private static int made;
	private final int version = --made;

	FaceTarget(String name, int width, int height) {
		super(name, width, height, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
	}

	/**
	 * In place of the counters Iris adds to every target. It knows a target only by them, and with the window's number
	 * here it would go on using the window's depth.
	 */
	public int iris$getDepthBufferVersion() {
		return version;
	}

	public int iris$getColorBufferVersion() {
		return version;
	}
}
