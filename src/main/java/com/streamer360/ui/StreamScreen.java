package com.streamer360.ui;

import com.streamer360.StreamConfig;
import com.streamer360.Streamer360;
import com.streamer360.capture.Capture;
import com.streamer360.compat.RadianteCompat;
import com.streamer360.output.OutputStats;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The settings, with what each output is doing right now. The switches say what is wanted; the lamps next to them are
 * lit by the frames that were really delivered.
 */
public final class StreamScreen extends Screen {
	private static final int ROW = 21; // Nine rows, the title and Done just fit the smallest window.
	private static final int GAP = 10;
	private static final List<Integer> SIZES = List.of(1024, 2048, 3072, 4096, 5120, 6144, 8192);

	private static final int LIVE = 0xFF4CD964;
	private static final int WAITING = 0xFFFFCC33;
	private static final int BAD = 0xFFFF5555;
	private static final int IDLE = 0xFF808080;
	private static final int TEXT = 0xFFFFFFFF;
	private static final int DIM = 0xFFA8A8A8;

	private final @Nullable Screen parent;
	private int left;
	private int right;
	private int columnWidth;
	private int top;

	public StreamScreen(@Nullable Screen parent) {
		super(Component.translatable("streamer360.title"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		StreamConfig config = Streamer360.config();
		columnWidth = Math.min(200, (width - 3 * GAP) / 2);
		left = width / 2 - GAP / 2 - columnWidth;
		right = width / 2 + GAP / 2;
		top = Math.max(20, (height - 9 * ROW) / 2 - 4);

		// Left: where the picture goes. Each output has a status line of its own under its switch.
		int y = top;
		int nameWidth = columnWidth - 74;
		toggle(left, y, 70, "spout", config.spout, on -> {
			config.spout = on;
			Streamer360.capture().retry();
		});
		name(left + 74, y, nameWidth, config.spoutName, text -> config.spoutName = text);
		y += 2 * ROW;
		toggle(left, y, 70, "ndi", config.ndi, on -> {
			config.ndi = on;
			Streamer360.capture().retry();
		});
		name(left + 74, y, nameWidth, config.ndiName, text -> config.ndiName = text);
		y += 2 * ROW;
		choice(left, y, "ndi_width", List.of(0, 1920, 2048, 3840, 4096, 6144, 8192), config.ndiMaxWidth,
			value -> value == 0 ? tr("ndi_width.full") : Component.literal(value + " px"), value -> config.ndiMaxWidth = value);
		y += ROW;
		choice(left, y, "ndi_fps", List.of(24, 25, 30, 50, 60, 120), config.ndiFps, value -> Component.literal(value + " fps"),
			value -> config.ndiFps = value);
		y += ROW;
		add(CycleButton.<StreamConfig.WindowView>builder(view -> tr("window." + view.name().toLowerCase(Locale.ROOT)),
				config.windowView).withValues(StreamConfig.WindowView.values())
			.create(left, y, columnWidth, 20, tr("window"), (button, view) -> config.windowView = view), "window");

		// Right: what the picture is.
		y = top;
		boolean fisheye = config.format == StreamConfig.Format.FISHEYE;
		add(CycleButton.<StreamConfig.Format>builder(format -> tr("format." + format.name().toLowerCase(Locale.ROOT)),
				config.format).withValues(StreamConfig.Format.values())
			.create(right, y, columnWidth, 20, tr("format"), (button, format) -> {
				config.format = format;
				rebuildWidgets();
			}), "format");
		y += ROW;
		if (fisheye) {
			choice(right, y, "size", SIZES, config.fisheyeSize, value -> Component.literal(value + " x " + value),
				value -> config.fisheyeSize = value);
			y += ROW;
			slider(right, y, "fov", 90, 360, 5, config.fisheyeFov, value -> value + "°", value -> config.fisheyeFov = value);
			y += ROW;
			slider(right, y, "tilt", 0, 90, 1, config.domeTilt, value -> value + "°", value -> config.domeTilt = value);
		} else {
			choice(right, y, "size", SIZES, config.equirectWidth, value -> Component.literal(value + " x " + value / 2),
				value -> config.equirectWidth = value);
		}
		y += ROW;
		toggle(right, y, columnWidth, "follow", config.followYaw, on -> config.followYaw = on);
		y += ROW;
		slider(right, y, "yaw", -180, 180, 5, config.yawOffset, value -> value + "°", value -> config.yawOffset = value);
		y += ROW;
		// Only what does something with the renderer in use.
		if (!RadianteCompat.inUse()) {
			slider(right, y, "scale", 50, 200, 5, config.renderScale, value -> value + "%", value -> config.renderScale = value);
			y += ROW;
			toggle(right, y, columnWidth, "look", config.look, on -> config.look = on);
			y += ROW;
		} else {
			if (RadianteCompat.fluxAvailable()) {
				add(CycleButton.<Boolean>builder(fast -> tr(fast ? "tracer.fast" : "tracer.full"), RadianteCompat.usesFlux())
					.withValues(false, true)
					.create(right, y, columnWidth, 20, tr("tracer"), (button, fast) -> RadianteCompat.useFlux(fast)), "tracer");
				y += ROW;
			}
			slider(right, y, "rays", 25, 100, 5, config.rayScale, value -> value + "%", value -> config.rayScale = value);
			y += ROW;
		}
		toggle(right, y, columnWidth, "outline", config.blockOutline, on -> config.blockOutline = on);

		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
			.bounds(width / 2 - 100, Math.min(height - 21, top + 9 * ROW + 4), 200, 20).build());
	}

	private static Component tr(String key) {
		return Component.translatable("streamer360." + key);
	}

	private <T extends AbstractWidget> T add(T widget, String key) {
		widget.setTooltip(Tooltip.create(tr(key + ".tooltip")));
		return addRenderableWidget(widget);
	}

	private void toggle(int x, int y, int w, String key, boolean value, Consumer<Boolean> change) {
		add(CycleButton.onOffBuilder(value).create(x, y, w, 20, tr(key), (button, on) -> change.accept(on)), key);
	}

	private void choice(int x, int y, String key, List<Integer> values, int current, IntFunction<Component> label, IntConsumer change) {
		// A value written into the file by hand stays among the choices.
		List<Integer> all = values.contains(current) ? values
			: IntStream.concat(values.stream().mapToInt(i -> i), IntStream.of(current)).sorted().boxed().toList();
		add(CycleButton.<Integer>builder(label::apply, current).withValues(all)
			.create(x, y, columnWidth, 20, tr(key), (button, value) -> change.accept(value)), key);
	}

	private void name(int x, int y, int w, String value, Consumer<String> change) {
		EditBox box = new EditBox(font, x, y, w, 20, tr("name"));
		box.setMaxLength(60);
		box.setValue(value);
		box.setResponder(text -> {
			if (!text.isBlank()) change.accept(text.trim());
		});
		add(box, "name");
	}

	private void slider(int x, int y, String key, int min, int max, int step, int current, IntFunction<String> label, IntConsumer change) {
		add(new AbstractSliderButton(x, y, columnWidth, 20, Component.empty(), (double) (current - min) / (max - min)) {
			{
				updateMessage();
			}

			private int current() {
				return Math.clamp(min + Math.round(value * (max - min) / step) * step, min, max);
			}

			@Override
			protected void updateMessage() {
				setMessage(CommonComponents.optionNameValue(tr(key), Component.literal(label.apply(current()))));
			}

			@Override
			protected void applyValue() {
				change.accept(current());
			}
		}, key);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		graphics.centeredText(font, title, width / 2, top - 13, TEXT);
		OutputStats stats = Streamer360.capture().outputs().stats();
		status(graphics, left, top + ROW, stats.spout());
		status(graphics, left, top + 3 * ROW, stats.ndi());
		picture(graphics, left, top + 7 * ROW + 4, stats);
	}

	private void status(GuiGraphicsExtractor graphics, int x, int y, OutputStats.Channel channel) {
		boolean inWorld = minecraft.level != null;
		int color;
		Component text;
		switch (channel.state()) {
			case LIVE -> {
				color = LIVE;
				String numbers = String.format(Locale.ROOT, "%dx%d  %.0f fps", channel.width(), channel.height(), channel.fps());
				text = channel.receivers() >= 0 ? Component.translatable("streamer360.state.live_receivers", numbers, channel.receivers())
					: Component.translatable("streamer360.state.live", numbers);
			}
			case STARTING, STALLED -> {
				color = WAITING;
				String note = Streamer360.capture().info().note();
				text = !inWorld ? tr("state.no_world") : !note.isEmpty() ? Component.literal(note)
					: tr(channel.state() == OutputStats.State.STARTING ? "state.starting" : "state.stalled");
			}
			case ERROR -> {
				color = BAD;
				text = Component.literal(channel.error());
			}
			default -> {
				color = IDLE;
				text = tr("state.off");
			}
		}
		graphics.fill(x + 2, y + 2, x + 8, y + 8, color);
		int row = 0;
		for (var line : font.split(text, columnWidth - 14)) {
			if (row == 2) break;
			graphics.text(font, line, x + 13, y + 1 + 10 * row++, channel.state() == OutputStats.State.OFF ? DIM : TEXT);
		}
	}

	private void picture(GuiGraphicsExtractor graphics, int x, int y, OutputStats stats) {
		Capture.Info info = Streamer360.capture().info();
		if (info.method() == Capture.Method.NONE) return;
		Component how = info.method() == Capture.Method.TRACED ? Component.translatable(info.limited() ? "streamer360.how.limited" : "streamer360.how.traced", info.faceSize())
			: Component.translatable("streamer360.how.faces", info.faces(), info.faceSize());
		graphics.text(font, how, x, y, DIM);
		if (stats.submitted() > 0) {
			graphics.text(font, Component.translatable("streamer360.dropped", stats.dropped(), stats.submitted() + stats.dropped()),
				x, y + 11, DIM);
		}
		if (RadianteCompat.frameGenerationPaused()) graphics.text(font, tr("generation_paused"), x, y + 22, DIM);
	}

	@Override
	public boolean isPauseScreen() {
		return false; // A paused game would stand still in the stream.
	}

	@Override
	public void removed() {
		Streamer360.config().save();
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
