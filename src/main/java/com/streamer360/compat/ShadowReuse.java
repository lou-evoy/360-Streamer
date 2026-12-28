package com.streamer360.compat;

import com.streamer360.capture.Capture;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.util.Collection;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * Draws a shader pack's shadow map every second frame while streaming. In between, the map stays and only the way to look
 * things up in it moves along with the camera, so shadows stay where they are in the world.
 */
public final class ShadowReuse {
	private static final boolean OFF = Boolean.getBoolean("s360.everyShadow");
	private static final double FAR_MOVE = 2;
	private static final long OLD_NANOS = 150_000_000L;

	/** For tests: keeps the map however old it is. */
	public static boolean hold;

	private static @Nullable Object pipeline;
	private static @Nullable Object level;
	private static boolean possible;
	private static boolean reusing;
	private static long drawnAt;
	private static Vec3 drawnFrom = Vec3.ZERO;
	private static final Matrix4f drawnWith = new Matrix4f();

	private ShadowReuse() {
	}

	/** Before a level render with a shader pack: settles whether this frame keeps the last one's shadow map. */
	public static void begin(Object current) {
		if (Capture.face() == null) {
			pipeline = null;
			reusing = false;
			return;
		}
		if (!Capture.firstRender()) return;
		Object world = Minecraft.getInstance().level;
		if (current != pipeline || world != level) {
			pipeline = current;
			level = world;
			possible = !OFF && onlyShadows(current);
			reusing = false;
		} else {
			reusing = possible && (hold || !reusing && System.nanoTime() - drawnAt < OLD_NANOS
				&& camera().distanceToSqr(drawnFrom) < FAR_MOVE * FAR_MOVE);
		}
		if (!reusing) {
			drawnAt = System.nanoTime();
			drawnFrom = camera();
		}
	}

	/** Whether the shadow map is to be cleared and drawn in this level render. */
	public static boolean draw() {
		return Capture.firstRender() && !reusing;
	}

	/** The way from the camera to the shadow map, which belongs to where the camera was when the map was drawn. */
	public static void view(Matrix4f view) {
		if (Capture.face() == null) return;
		if (reusing) {
			Vec3 moved = camera().subtract(drawnFrom);
			view.set(drawnWith).translate((float) moved.x, (float) moved.y, (float) moved.z);
		} else {
			drawnWith.set(view);
		}
	}

	private static Vec3 camera() {
		return Minecraft.getInstance().gameRenderer.mainCamera().position();
	}

	/** Some packs also note the blocks around the player while drawing shadows. Those notes go by the current position. */
	private static boolean onlyShadows(Object pipeline) {
		try {
			if (!((Collection<?>) value(pipeline, "customImages")).isEmpty()) return false;
			if (value(pipeline, "shaderStorageBufferHolder") != null) return false;
			Object computes = value(pipeline, "shadowComputes");
			for (int i = 0; computes != null && i < Array.getLength(computes); i++) {
				if (Array.get(computes, i) != null) return false;
			}
			return true;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	private static @Nullable Object value(Object pipeline, String name) throws ReflectiveOperationException {
		Field field = pipeline.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field.get(pipeline);
	}
}
