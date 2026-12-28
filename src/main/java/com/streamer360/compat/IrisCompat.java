package com.streamer360.compat;

import com.streamer360.Streamer360;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.fabricmc.loader.api.FabricLoader;

/** Whether Iris is drawing with a shader pack, asked through its public API. */
public final class IrisCompat {
	private static final MethodHandle SHADERS_IN_USE = find();

	private IrisCompat() {
	}

	public static boolean shadersInUse() {
		if (SHADERS_IN_USE == null) return false;
		try {
			return (boolean) SHADERS_IN_USE.invoke();
		} catch (Throwable e) {
			return false;
		}
	}

	private static MethodHandle find() {
		if (!FabricLoader.getInstance().isModLoaded("iris")) return null;
		try {
			Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
			MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			Object instance = lookup.findStatic(api, "getInstance", MethodType.methodType(api)).invoke();
			return lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class)).bindTo(instance);
		} catch (Throwable e) {
			Streamer360.LOGGER.warn("Iris is installed but its API was not found", e);
			return null;
		}
	}
}
