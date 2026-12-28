package com.streamer360.capture;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.stream.Collectors;

/** How long the graphics card and the game's thread take for each stage; only with -Ds360.timing=true. */
public final class StageTimes {
	private static final boolean ON = Boolean.getBoolean("s360.timing");
	private static final int FRAMES = 4;
	private static final int MARKS = 512;

	private static GpuQueryPool pool;
	@SuppressWarnings("unchecked")
	private static final List<String>[] names = new List[FRAMES];
	private static int frame = -1;
	private static long cpuMark;
	private static final Map<String, double[]> sums = new LinkedHashMap<>();
	private static int counted;

	private StageTimes() {
	}

	static void begin() {
		if (!ON) return;
		if (pool == null) pool = RenderSystem.getDevice().createTimestampQueryPool(FRAMES * MARKS);
		frame = (frame + 1) % FRAMES;
		collect(frame);
		names[frame] = new ArrayList<>();
		cpuMark = System.nanoTime();
		mark("");
	}

	/** The end of a stage, which began at the mark before. */
	public static void mark(String stage) {
		if (!ON || names[frame].size() == MARKS) return;
		long now = System.nanoTime();
		if (!stage.isEmpty()) sums.computeIfAbsent(stage, s -> new double[2])[1] += now - cpuMark;
		cpuMark = now;
		RenderSystem.getDevice().createCommandEncoder().writeTimestamp(pool, frame * MARKS + names[frame].size());
		names[frame].add(stage);
	}

	private static void collect(int index) {
		List<String> stages = names[index];
		if (stages == null) return;
		OptionalLong[] values = pool.getValues(index * MARKS, stages.size());
		float period = RenderSystem.getDevice().getDeviceInfo().timestampPeriod();
		for (int i = 1; i < stages.size(); i++) {
			if (values[i].isEmpty() || values[i - 1].isEmpty()) return;
		}
		for (int i = 1; i < stages.size(); i++) {
			sums.computeIfAbsent(stages.get(i), s -> new double[2])[0] += (values[i].getAsLong() - values[i - 1].getAsLong()) * (double) period;
		}
		counted++;
	}

	/** The averages in milliseconds since the last call: graphics card / thread. */
	public static String report() {
		if (counted == 0) return "";
		String text = sums.entrySet().stream().map(e -> String.format("%s %.2f/%.2f", e.getKey(), e.getValue()[0] / counted / 1e6,
			e.getValue()[1] / counted / 1e6)).collect(Collectors.joining(", "));
		sums.clear();
		counted = 0;
		return text;
	}
}
