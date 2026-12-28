package com.streamer360.compat;

import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;

/** Sodium picks the terrain once a frame, for all around; it is drawn region by region, 128 x 64 x 128 blocks each. */
public final class SodiumCompat {
	private static final String REGION = "net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion";
	private static MethodHandle region;
	private static MethodHandle x;
	private static MethodHandle y;
	private static MethodHandle z;

	static {
		try {
			MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			Class<?> type = Class.forName(REGION);
			Class<?> list = Class.forName("net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList");
			MethodType origin = MethodType.methodType(int.class);
			x = lookup.findVirtual(type, "getOriginX", origin).asType(MethodType.methodType(int.class, Object.class));
			y = lookup.findVirtual(type, "getOriginY", origin).asType(MethodType.methodType(int.class, Object.class));
			z = lookup.findVirtual(type, "getOriginZ", origin).asType(MethodType.methodType(int.class, Object.class));
			region = lookup.findVirtual(list, "getRegion", MethodType.methodType(type)).asType(MethodType.methodType(Object.class, Object.class));
		} catch (ReflectiveOperationException | LinkageError e) {
			Streamer360.LOGGER.warn("This Sodium is not known: every view draws all the terrain, which is slower", e);
		}
	}

	private SodiumCompat() {
	}

	public static Iterator<?> cull(Iterator<?> lists) {
		Frustum frustum = Capture.faceFrustum();
		if (frustum == null || region == null || IrisCompat.drawingShadows()) return lists;
		List<Object> seen = new ArrayList<>();
		try {
			while (lists.hasNext()) {
				Object list = lists.next();
				Object r = (Object) region.invokeExact(list);
				int left = (int) x.invokeExact(r);
				int bottom = (int) y.invokeExact(r);
				int back = (int) z.invokeExact(r);
				// A little more than the region: models reach over the edges of their blocks.
				if (frustum.isVisible(new AABB(left - 2, bottom - 2, back - 2, left + 130, bottom + 66, back + 130))) seen.add(list);
			}
		} catch (Throwable e) {
			throw new IllegalStateException("Sodium's terrain could not be read", e);
		}
		return seen.iterator();
	}
}
