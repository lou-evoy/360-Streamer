package com.streamer360.output;

import com.mojang.renderpearl.api.textures.GpuTextureView;

/** Copies a finished picture from the game's graphics API into a texture shared with the output library. */
interface GpuBridge extends AutoCloseable {
	byte[] luid();

	/** Imports the shared textures and fence. Any earlier ones have been released. */
	void open(NativeOutput output, int width, int height) throws OutputException;

	/** Records the copy; the fence reaches {@code fenceValue} once the GPU has done it. */
	void copy(GpuTextureView source, int slot, long fenceValue);

	/** Lets go of everything imported, waiting for the GPU where it must. */
	@Override
	void close();
}
