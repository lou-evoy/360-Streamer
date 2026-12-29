package com.streamer360.compat;

import com.streamer360.Streamer360;
import net.minecraft.resources.Identifier;

/**
 * Lets the mod's own look know what shines. Blocks that give light carry a block light of 255 in their vertices, which
 * looks the same as the usual 240; the terrain's shaders, the game's and Sodium's, then leave a mark in the alpha of the
 * pixels they draw, which nothing else reads: 1 to 0.6 for lamplight falling on something, 0.3 to 0 for what shines.
 */
public final class TerrainMarks {
	/** A bit that stands for "shines" in Sodium's packed light, where none is used. */
	public static final int SHINES = 0x100;
	private static final int LEAST = 6;

	private static final String FRAGMENT = """

		float s360_mark(vec4 color, float lamp) {
		#ifdef ALPHA_CUTOUT
		    if (ALPHA_CUTOUT < 0.3) { return color.a; } // Seen through, so its alpha has a use.
		#endif
		    if (lamp > 1.5) { return 0.3 - 0.3 * smoothstep(0.35, 0.80, max(color.r, max(color.g, color.b))); }
		    return 1.0 - 0.4 * clamp(lamp, 0.0, 1.0);
		}

		void main() {""";

	private TerrainMarks() {
	}

	public static boolean shines(int emission) {
		return emission >= LEAST;
	}

	public static String patch(Identifier shader, String source) {
		return switch (shader.toString()) {
			case "minecraft:shaders/core/terrain.vsh" -> vertex(shader, source, 5, "texCoord0 = vertexData.UV0;",
				"s360_lamp = vertexData.UV2.x > 0.97 ? 2.0 : vertexData.UV2.x / 0.9412;");
			case "minecraft:shaders/core/terrain.fsh" -> fragment(shader, source, 5);
			case "sodium:shaders/blocks/block_layer_opaque.vsh" -> vertex(shader, source, 4, "_vert_init();",
				"s360_lamp = a_LightAndData.x > 250u ? 2.0 : (float(a_LightAndData.x) - 8.0) / 240.0;");
			case "sodium:shaders/blocks/block_layer_opaque.fsh" -> fragment(shader, source, 4);
			default -> source;
		};
	}

	private static String vertex(Identifier shader, String source, int place, String after, String line) {
		String patched = replace(shader, source, "void main() {", "layout(location = " + place + ") out float s360_lamp;\n\nvoid main() {");
		return replace(shader, patched, after, after + "\n    " + line);
	}

	private static String fragment(Identifier shader, String source, int place) {
		String patched = replace(shader, source, "void main() {", "layout(location = " + place + ") in float s360_lamp;\n" + FRAGMENT);
		return replace(shader, patched, "    fragColor = calculateFinalColor(color);", """
			    float s360_alpha = s360_mark(color, s360_lamp);
			    fragColor = calculateFinalColor(color);
			#ifndef OIT_ACCUMULATE
			    fragColor.a = s360_alpha;
			#endif""");
	}

	private static String replace(Identifier shader, String source, String what, String with) {
		if (!source.contains(what)) Streamer360.LOGGER.warn("{} is not as expected; light blocks may not glow", shader);
		return source.replace(what, with);
	}
}
