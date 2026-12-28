package com.streamer360.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.streamer360.Streamer360;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;

/** What Iris is doing, asked through its public API, and shadows for all faces at once. */
public final class IrisCompat {
	private static final MethodHandle SHADERS_IN_USE = find("isShaderPackInUse");
	private static final MethodHandle DRAWING_SHADOWS = find("isRenderingShadowPass");
	private static boolean unknown;
	private static Uniforms uniforms;

	private IrisCompat() {
	}

	public static boolean shadersInUse() {
		return ask(SHADERS_IN_USE);
	}

	public static boolean drawingShadows() {
		return ask(DRAWING_SHADOWS);
	}

	/** Makes Iris draw shadows of everything within the pack's distance; null if this Iris is not known. */
	public static Object shadowsAllAround(Object holder, float halfPlane, float multiplier) {
		if (unknown) return null;
		try {
			String shadows = "net.irisshaders.iris.shadows.frustum.";
			int sight = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16;
			double distance = multiplier < 0
				? Class.forName("net.irisshaders.iris.gui.option.IrisVideoSettings").getField("shadowDistance").getInt(null) * 16
				: halfPlane * multiplier;
			Object frustum;
			if (distance <= 0 || distance >= sight) {
				frustum = Class.forName(shadows + "fallback.NonCullingFrustum").getConstructor().newInstance();
			} else {
				Class<?> box = Class.forName(shadows + "BoxCuller");
				frustum = Class.forName(shadows + "fallback.BoxCullingFrustum").getConstructor(box)
					.newInstance(box.getConstructor(double.class).newInstance(distance));
			}
			return holder.getClass().getMethod("setInfo", Frustum.class, String.class, String.class)
				.invoke(holder, frustum, distance + " blocks", "all around, for 360 Streamer");
		} catch (ReflectiveOperationException | LinkageError e) {
			unknown = true;
			Streamer360.LOGGER.warn("This Iris is not known: some shadows may be missing", e);
			return null;
		}
	}

	/** Writes the values for the next face over those of the one before, in the order the card draws; null if not known. */
	public static GpuBufferSlice rewriteUniforms(Object frame) {
		if (uniforms == null) uniforms = Uniforms.find(frame.getClass());
		return uniforms.rewrite(frame);
	}

	private record Uniforms(Field current, Field values, Field uploads, Method slice, Method update, Method data) {
		static Uniforms find(Class<?> frame) {
			try {
				Field current = frame.getDeclaredField("current");
				Field values = frame.getDeclaredField("values");
				Field uploads = frame.getDeclaredField("uploads");
				for (Field f : new Field[] {current, values, uploads}) f.setAccessible(true);
				return new Uniforms(current, values, uploads, current.getType().getMethod("slice"),
					values.getType().getMethod("update", long.class, long.class), values.getType().getMethod("data"));
			} catch (ReflectiveOperationException | RuntimeException e) {
				Streamer360.LOGGER.warn("This Iris is not known: shaders may look wrong in the stream", e);
				return new Uniforms(null, null, null, null, null, null);
			}
		}

		GpuBufferSlice rewrite(Object frame) {
			if (current == null) return null;
			try {
				Object slot = current.get(frame);
				if (slot == null) return null;
				Object holder = values.get(frame);
				int count = uploads.getInt(frame);
				update.invoke(holder, 0L, (long) count);
				GpuBufferSlice buffer = (GpuBufferSlice) slice.invoke(slot);
				RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer, (ByteBuffer) data.invoke(holder));
				uploads.setInt(frame, count + 1);
				return buffer;
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException("Iris' values could not be written", e);
			}
		}
	}

	private static boolean ask(MethodHandle question) {
		if (question == null) return false;
		try {
			return (boolean) question.invoke();
		} catch (Throwable e) {
			return false;
		}
	}

	private static MethodHandle find(String question) {
		if (!FabricLoader.getInstance().isModLoaded("iris")) return null;
		try {
			Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
			MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			Object instance = lookup.findStatic(api, "getInstance", MethodType.methodType(api)).invoke();
			return lookup.findVirtual(api, question, MethodType.methodType(boolean.class)).bindTo(instance);
		} catch (Throwable e) {
			Streamer360.LOGGER.warn("Iris is installed but its API was not found", e);
			return null;
		}
	}
}
