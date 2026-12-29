package com.streamer360.test;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/** The textures and buffers made while a look test runs and not closed since. What is dropped without closing still counts. */
public final class GpuMemory {
	private static final boolean ON = System.getProperty("s360.case", "all").matches("look-(switch|all)");
	private static final Map<GpuTexture, String> textures = Collections.synchronizedMap(new IdentityHashMap<>());
	private static final Set<GpuBuffer> buffers = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

	record Use(int textures, double textureMegabytes, int buffers, double bufferMegabytes, int own, String names) {
	}

	private GpuMemory() {
	}

	public static void made(GpuTexture texture, String label) {
		if (ON && texture != null) textures.merge(texture, label, (a, b) -> a.isEmpty() ? b : a);
	}

	public static void made(GpuBuffer buffer) {
		if (ON && buffer != null) buffers.add(buffer);
	}

	/** {@code own} and {@code names}: those of the mod, by their labels. */
	static Use use() {
		synchronized (textures) {
			textures.keySet().removeIf(GpuTexture::isClosed);
			double bytes = 0;
			int own = 0;
			Map<String, Integer> names = new java.util.TreeMap<>();
			for (var entry : textures.entrySet()) {
				GpuTexture texture = entry.getKey();
				for (int i = 0; i < texture.getMipLevels(); i++) {
					bytes += (double) texture.getWidth(i) * texture.getHeight(i) * texture.getDepthOrLayers() * texture.getFormat().blockSize();
				}
				if (!entry.getValue().startsWith("360 ")) continue;
				own++;
				names.merge(entry.getValue().replaceAll(" / .*", ""), 1, Integer::sum);
			}
			synchronized (buffers) {
				buffers.removeIf(GpuBuffer::isClosed);
				return new Use(textures.size(), bytes / (1 << 20), buffers.size(),
					buffers.stream().mapToLong(GpuBuffer::size).sum() / (double) (1 << 20), own, names.toString());
			}
		}
	}
}
