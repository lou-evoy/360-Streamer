package com.streamer360.compat;

import com.streamer360.Streamer360;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.HangingMossBlock;
import net.minecraft.world.level.block.HangingRootsBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

/**
 * Lets the mod's own look know what shines and what is fluid. Blocks that give light carry a block light of 255 in their
 * vertices, which looks the same as the usual 240; the terrain's shaders, the game's and Sodium's, then leave a mark in the
 * alpha of the pixels they draw, which nothing else reads: 1 to 0.6 for lamplight falling on something, 0.585 to 0.475 for
 * the same on leaves and plants, 0.45 to 0.32 for lava, 0.3 to 0 for what shines. In the vertices leaves and plants have an
 * odd block light, everything else an even one. Water carries how deep it is at each corner, and while the look is on it is drawn in one
 * colour that hides more of the ground the deeper it is, instead of with the game's texture.
 */
public final class TerrainMarks {
	/** Bits of the packed light that nothing uses. */
	public static final int SHINES = 0x100;
	public static final int LAVA = 0x200;
	public static final int PLANT = 0x400;
	public static final int WATER_SHIFT = 24;
	/** The fog's opacity, which the terrain's shaders are given anyway, while the look is on. Too close to 1 to be seen. */
	public static final float LOOK_FOG = 0.997F;
	private static final int LEAST = 6;
	/** Blocks of water under a corner, for codes from 1 on; the last code is water that flows. */
	private static final float[] DEPTHS = {0, 0.25F, 0.5F, 0.75F, 1, 1.5F, 2, 2.75F, 3.5F, 4.5F, 6, 8, 11};
	private static final int FLOWING = 14;
	private static final int MOST = 11;

	private static final String DEPTH_TABLE = """
		// Blocks of water under a corner; see compat/TerrainMarks.java.
		const float S360_DEPTHS[15] = float[](0.0, 0.0, 0.25, 0.5, 0.75, 1.0, 1.5, 2.0, 2.75, 3.5, 4.5, 6.0, 8.0, 11.0, 40.0);
		""";

	private static final String FRAGMENT = """

		// s360_lamp: up to 1 lamplight, -1 to -2 the same on leaves and plants, 2 what shines, 3 lava, from 4 on water and its depth, from 30 on water that flows.
		vec4 s360_fluid(vec4 color, vec4 tint, vec4 fog, bool inside) {
		    if (s360_lamp < 2.5 || fog.a < 0.99 || fog.a > 0.999) { return color; }
		    if (s360_lamp < 3.5) {
		        float heat = smoothstep(0.30, 0.76, dot(color.rgb / max(tint.rgb, 0.05), vec3(0.3, 0.59, 0.11)));
		        vec3 molten = mix(vec3(0.60, 0.125, 0.012), vec3(1.0, 0.44, 0.045), smoothstep(0.0, 0.55, heat));
		        return vec4(mix(molten, vec3(1.0, 0.80, 0.30), smoothstep(0.55, 1.0, heat)), color.a);
		    }
		    vec3 body = mix(vec3(dot(tint.rgb, vec3(0.3, 0.59, 0.11))), tint.rgb, 0.65) * 0.27;
		    if (s360_lamp > 30.0) {
		        float streak = dot(color.rgb, vec3(0.333)) / max(dot(tint.rgb, vec3(0.333)), 0.02);
		        // It mirrors a little of the sky at every angle, and foams.
		        float light = max(tint.r, max(tint.g, tint.b));
		        body = body * 1.5 + fog.rgb * light * (0.14 + 0.34 * smoothstep(0.62, 1.0, streak));
		        return vec4(body, inside ? 0.35 : 0.52 + 0.2 * smoothstep(0.62, 1.0, streak));
		    }
		    return vec4(body, inside ? 0.3 : 1.0 - exp(-0.62 - 0.18 * (s360_lamp - 4.0)));
		}

		float s360_mark(vec4 color, float lamp) {
		#ifdef ALPHA_CUTOUT
		    if (ALPHA_CUTOUT < 0.3) { return color.a; } // Seen through, so its alpha has a use.
		#endif
		    float most = max(color.r, max(color.g, color.b));
		    if (lamp > 2.5) { return 0.45 - 0.13 * smoothstep(0.15, 0.75, color.g); }
		    if (lamp > 1.5) { return 0.3 - 0.3 * smoothstep(0.35, 0.80, most); }
		    if (lamp < -0.5) { return 0.585 - 0.11 * clamp(-1.0 - lamp, 0.0, 1.0); }
		    return 1.0 - 0.4 * clamp(lamp, 0.0, 1.0);
		}

		void main() {""";

	private TerrainMarks() {
	}

	public static boolean shines(int emission) {
		return emission >= LEAST;
	}

	/** Whether the sun shines through it. */
	public static boolean plant(BlockState state) {
		Block block = state.getBlock();
		return block instanceof LeavesBlock || block instanceof VegetationBlock || block instanceof VineBlock
			|| block instanceof SugarCaneBlock || block instanceof GrowingPlantBlock || block instanceof HangingMossBlock
			|| block instanceof HangingRootsBlock;
	}

	/** The mark of a block in the light of its vertices, for the game's own terrain and Fabric's. */
	public static int light(int light, boolean shines, boolean plant) {
		return shines ? light | 0xFF : plant ? light | 1 : light & ~1;
	}

	/** What a fluid's corners carry, 4 bits each: north-west, south-west, south-east, north-east. 0 when it is not water. */
	public static int corners(BlockGetter level, BlockPos pos, FluidState fluid, Vec3 flow) {
		if (!fluid.is(FluidTags.WATER)) return 0;
		if (flow.x != 0 || flow.z != 0) return FLOWING * 0x1111;
		float[] deep = new float[9];
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (int i = 0; i < 9; i++) deep[i] = depth(level, pos, at, i % 3 - 1, i / 3 - 1);
		return code(deep[0] + deep[1] + deep[3] + deep[4]) | code(deep[3] + deep[4] + deep[6] + deep[7]) << 4
			| code(deep[4] + deep[5] + deep[7] + deep[8]) << 8 | code(deep[1] + deep[2] + deep[4] + deep[5]) << 12;
	}

	/** Water that has no still surface. */
	public static int flowing(FluidState fluid) {
		return fluid.is(FluidTags.WATER) ? FLOWING * 0x1111 : 0;
	}

	private static float depth(BlockGetter level, BlockPos pos, BlockPos.MutableBlockPos at, int x, int z) {
		for (int y = 0; y < MOST; y++) {
			BlockState state = level.getBlockState(at.setWithOffset(pos, x, -y, z));
			// Under water there is no air: this is where the copy of the world that is drawn from ends.
			if (y > 0 && state.isAir()) return y + 3;
			if (!state.getFluidState().is(FluidTags.WATER)) return y;
		}
		return MOST;
	}

	private static int code(float four) {
		float depth = four / 4;
		int best = 0;
		for (int i = 1; i < DEPTHS.length; i++) {
			if (Math.abs(DEPTHS[i] - depth) < Math.abs(DEPTHS[best] - depth)) best = i;
		}
		return best + 1;
	}

	/** Two bytes of light as Sodium stores them. It uses 8 to 248 of each, so the others are free for marks. */
	public static int sodiumLight(int packed, int light) {
		int code = light >>> WATER_SHIFT & 15;
		if (code != 0) return (code <= 8 ? code - 1 : 240 + code) | (level(light) << 4 | level(light >>> 16)) << 8;
		if ((light & LAVA) != 0) return 0xFF | level(light >>> 16) >> 1 << 8;
		if ((light & SHINES) != 0) return packed | 0xFF;
		return packed & ~0xFF | ((light & PLANT) != 0 ? Math.min(packed & 0xFE, 246) | 1 : packed & 0xFE);
	}

	private static int level(int light) {
		return Math.min((light & 0xFF) + 8 >> 4, 15);
	}

	public static String patch(Identifier shader, String source) {
		return switch (shader.toString()) {
			case "minecraft:shaders/core/terrain.vsh" -> {
				String patched = replace(shader, source, "struct VertexData {", DEPTH_TABLE + "uint s360_kind;\n\nstruct VertexData {");
				patched = replace(shader, patched, "int posPacked = int(packedData1.x);",
					"int posPacked = int(packedData1.x);\n    s360_kind = packedData1.x >> 24; // 1 water, 2 lava, 3 a plant, see SectionBufferBuilderMixin.");
				yield vertex(shader, patched, 5, "VertexData vertexData = decodeVertex(TerrainVertexBuffer, BufferStartOffsets, gl_VertexIndex);", """

				    s360_lamp = vertexData.UV2.x > 0.97 ? 2.0 : vertexData.UV2.x / 0.9412;
				    if (s360_kind == 1u) {
				        uint s360_light = uint(vertexData.UV2.x * 255.0 + 0.5);
				        s360_lamp = 4.0 + S360_DEPTHS[s360_light & 15u];
				        vertexData.UV2.x = float(s360_light & 240u) / 255.0;
				    } else if (s360_kind == 2u) {
				        s360_lamp = 3.0;
				    } else if (s360_kind == 3u) {
				        s360_lamp = -1.0 - s360_lamp;
				    }""");
			}
			case "minecraft:shaders/core/terrain.fsh" -> fragment(shader, fluid(shader, source, " * vertexColor;",
				"vertexColor, FogColor, FogEnvironmentalStart < 0.0"), 5);
			case "sodium:shaders/blocks/block_layer_opaque.vsh" -> {
				String patched = replace(shader, source, "uniform isamplerBuffer u_SectionTimeInfo;", DEPTH_TABLE + "uniform isamplerBuffer u_SectionTimeInfo;");
				yield vertex(shader, patched, 4, "_vert_init();", """

				    s360_lamp = a_LightAndData.x > 250u ? 2.0 : (float(a_LightAndData.x) - 8.0) / 240.0;
				    if (a_LightAndData.x == 255u && a_LightAndData.y < 8u) {
				        s360_lamp = 3.0;
				        _vert_tex_light_coord.y = float(a_LightAndData.y * 32u + 8u) / 256.0;
				    } else if (a_LightAndData.x != 255u && (a_LightAndData.x < 8u || a_LightAndData.x > 248u)) {
				        s360_lamp = 4.0 + S360_DEPTHS[a_LightAndData.x < 8u ? a_LightAndData.x + 1u : a_LightAndData.x - 240u];
				        _vert_tex_light_coord = vec2(uvec2(a_LightAndData.y >> 4, a_LightAndData.y & 15u) * 16u + 8u) / 256.0;
				    } else if (a_LightAndData.x < 249u && (a_LightAndData.x & 1u) == 1u) {
				        s360_lamp = -1.0 - s360_lamp;
				    }""");
			}
			case "sodium:shaders/blocks/block_layer_opaque.fsh" -> fragment(shader, fluid(shader, source, "color *= v_Color;",
				"v_Color, u_FogColor, u_EnvironmentFog.x < 0.0"), 4);
			default -> source;
		};
	}

	private static String vertex(Identifier shader, String source, int place, String after, String lines) {
		String patched = replace(shader, source, "void main() {", "layout(location = " + place + ") out float s360_lamp;\n\nvoid main() {");
		return replace(shader, patched, after, after + lines);
	}

	private static String fluid(Identifier shader, String source, String after, String with) {
		return replace(shader, source, after, after + " color = s360_fluid(color, " + with + ");");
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
