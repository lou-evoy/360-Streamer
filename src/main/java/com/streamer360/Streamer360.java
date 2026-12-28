package com.streamer360;

import com.mojang.blaze3d.platform.InputConstants;
import com.streamer360.capture.Capture;
import com.streamer360.compat.RadianteCompat;
import com.streamer360.ui.StreamScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Streamer360 implements ClientModInitializer {
	public static final String ID = "streamer360";
	public static final Logger LOGGER = LoggerFactory.getLogger("360 Streamer");

	private static StreamConfig config;
	private static final Capture CAPTURE = new Capture();

	public static StreamConfig config() {
		if (config == null) config = StreamConfig.load();
		return config;
	}

	public static Capture capture() {
		return CAPTURE;
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}

	@Override
	public void onInitializeClient() {
		config();
		KeyMapping.Category category = KeyMapping.Category.register(id("main"));
		KeyMapping open = KeyMappingHelper.registerKeyMapping(
			new KeyMapping("key.streamer360.settings", InputConstants.KEY_F8, category));
		ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
			while (open.consumeClick()) minecraft.gui.setScreen(new StreamScreen(null));
			// Without a world nothing calls the capture, and the outputs' state would stand still.
			if (minecraft.level == null) CAPTURE.outputs().update(config());
		});
		ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> RadianteCompat.refreshPack());
		ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> CAPTURE.close());
	}
}
