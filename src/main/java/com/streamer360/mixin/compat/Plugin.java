package com.streamer360.mixin.compat;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Leaves out what is for mods that are not installed. */
public final class Plugin implements IMixinConfigPlugin {
	@Override
	public void onLoad(String mixinPackage) {
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String target, String mixin) {
		if (Boolean.getBoolean("s360.plain")) return false; // For comparing speed and pictures.
		if (mixin.contains("Times") || mixin.contains("Stages")) return Boolean.getBoolean("s360.timing");
		if (mixin.endsWith("IndigoMixin")) return FabricLoader.getInstance().isModLoaded("fabric-renderer-indigo");
		return FabricLoader.getInstance().isModLoaded(target.startsWith("net.irisshaders.") ? "iris" : "sodium");
	}

	@Override
	public void acceptTargets(Set<String> mine, Set<String> others) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {
	}

	@Override
	public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
	}
}
