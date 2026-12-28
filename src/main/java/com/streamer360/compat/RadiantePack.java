package com.streamer360.compat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import net.fabricmc.loader.api.ModContainer;

/**
 * Makes a Radiante shader pack out of the shaders of the Radiante that is installed, with the camera taught to look all
 * around. Nothing of Radiante is shipped with this mod. An edit that no longer finds its place stops the whole pack:
 * half a 360 degree camera would be worse than none.
 */
final class RadiantePack {
	static final String FOLDER = "360-streamer";
	private static final String BASE = "radiante-native/shaders/world/ray_tracing/radiante-pt.zip";
	private static final String CAMERA = "s360/camera.glsl";
	private static final String P = "worldUBO.cameraProjMat";
	private static final String V = "worldUBO.cameraEffectedViewMat";

	private final Map<String, String> base;
	private final Map<String, String> changed = new LinkedHashMap<>();

	private RadiantePack(Map<String, String> base) {
		this.base = base;
	}

	/** Writes the pack where it is missing or out of date; true when something was written. */
	static boolean write(ModContainer radiante, Path packs) throws IOException {
		Path zip = radiante.findPath(BASE).orElseThrow(() -> new IOException("Radiante's shaders were not found in it"));
		RadiantePack pack = new RadiantePack(read(Files.readAllBytes(zip)));
		pack.edit();
		pack.changed.put(CAMERA, resource());
		pack.changed.put("configs.json", """
			{
			    "radiante": {
			        "display_name": "360 Streamer",
			        "version": "1",
			        "author": "lou-evoy",
			        "description": "Radiante PT with a camera that sees all around, used while 360 Streamer streams. Made from the installed Radiante's own shaders.",
			        "license": "GPL-3.0",
			        "api_version": 0,
			        "extends": "radiante-pt@1"
			    }
			}
			""");
		return pack.save(packs.resolve(FOLDER));
	}

	private boolean save(Path folder) throws IOException {
		boolean written = false;
		for (Map.Entry<String, String> file : changed.entrySet()) {
			Path path = folder.resolve(file.getKey());
			if (Files.isRegularFile(path) && Files.readString(path).equals(file.getValue())) continue;
			Files.createDirectories(path.getParent());
			Files.writeString(path, file.getValue());
			written = true;
		}
		return written;
	}

	private void edit() throws IOException {
		// The camera's rays.
		include("world/world.rgen", "#include \"common/shared.hpp\"");
		replace("world/world.rgen", "fovYFromProj(" + P + ")", "s360FovY(" + P + ", fovYFromProj(" + P + "))", 1);
		replace("world/world.rgen", "fovXFromProj(" + P + ")", "s360FovX(" + P + ", fovXFromProj(" + P + "))", 1);
		aroundView("world/world.rgen");
		replace("world/world.rgen", "if (worldUBO.cameraLens.x > 1e-5) {",
			"if (worldUBO.cameraLens.x > 1e-5 && s360Mode(" + P + ") == 0) {", 1);
		aroundView("pt/pt_outputs.glsl");
		include("froxel/march.comp", "#include \"common/shared.hpp\"");
		aroundView("froxel/march.comp");

		// Where a point was in the last picture.
		String last = "s360Motion(lastWorldUBO.cameraProjMat, lastWorldUBO.cameraEffectedViewMat, pixelCenter, "
			+ "vec2(gl_LaunchSizeEXT.xy), ";
		for (String file : new String[] {"world/main/main_guides.glsl", "world/main/main_paths.glsl"}) {
			replace(file, "computeCameraMotionVector(prevRelativeMVP, pixelCenter, ", last, -1);
		}
		String light = "common/block_light.glsl";
		regex(light, "vptLastWorldUBO\\.cameraProjMat \\* vptLastWorldUBO\\.cameraEffectedViewMat \\*\\s*"
			+ "vec4\\(previousScenePos, 1\\.0\\)",
			"s360Clip(vptLastWorldUBO.cameraProjMat, vptLastWorldUBO.cameraEffectedViewMat, vec4(previousScenePos, 1.0))", 1);
		replace(light, "(" + P + " * " + V + " * vec4(worldPos, 1.0)).w",
			"s360ClipW(" + P + ", " + V + ", vec4(worldPos, 1.0))", 1);
		includeFirst(light);
		String bounce = "pt/pt_restir_gi.glsl";
		replace(bounce, "prevViewProj * vec4(x1 + cameraDelta, 1.0)", "(s360Mode(" + P + ") == 0 ? prevViewProj * "
			+ "vec4(x1 + cameraDelta, 1.0) : s360Clip(lastWorldUBO.cameraProjMat, lastWorldUBO.cameraEffectedViewMat, "
			+ "vec4(x1 + cameraDelta, 1.0)))", 1);
		replace(bounce, "(" + P + " * " + V + " * vec4(x1, 1.0)).w", "s360ClipW(" + P + ", " + V + ", vec4(x1, 1.0))", 1);
		includeFirst(bounce);

		// Everything is in view.
		String fog = "pt/pt_froxel.glsl";
		regex(fog, "bool inView = (all\\(lessThan\\(abs\\(clip\\.xy\\)[^;]*);", "bool inView = s360Mode(" + P + ") != 0 || $1;", 1);
		includeFirst(fog);

		// The depth the denoisers and upscalers compare.
		for (String file : new String[] {"pt/pt_primary.glsl", "world/main/main_guides.glsl"}) {
			regex(file, "\\((worldUBO\\.cameraEffectedViewMat \\* vec4\\(\\w+, 1\\.0\\))\\)\\.z",
				"s360Depth(" + P + ", ($1).xyz)", -1);
		}
		regex("pt/pt_primary.glsl", "\\((mat3\\(worldUBO\\.cameraEffectedViewMat\\) \\* \\w+)\\)\\.z",
			"s360Depth(" + P + ", $1)", -1);
		includeFirst("pt/pt_primary.glsl");

		// Stars are drawn as triangles; one across the seam of the picture would reach from edge to edge.
		String stars = "post_render/render_star.vert";
		include(stars, "#include \"common/shared.hpp\"");
		regex(stars, "(vec4 clip = worldUBO\\.cameraProjMat [^;]*;)", "$1\n"
			+ "    if (s360Mode(" + P + ") != 0) {\n"
			+ "        vec3 starView = mat3(" + V + ") * position;\n"
			+ "        vec4 ahead = " + P + " * vec4(0.0, 0.0, length(starView), 1.0);\n"
			+ "        clip = vec4(s360Ndc(" + P + ", starView), ahead.z / ahead.w, 1.0);\n"
			+ "        if (s360Mode(" + P + ") == 1 && abs(clip.x) > 0.997) { clip = vec4(2.0, 2.0, 2.0, 1.0); }\n"
			+ "    }", 1);
	}

	/** The direction of a pixel, in all three places that work it out alike. */
	private void aroundView(String file) throws IOException {
		replace(file, "viewNear /= viewNear.w;", "viewNear /= viewNear.w;\n    if (s360Mode(" + P + ") != 0) { viewNear = "
			+ "vec4(s360ViewDirection(" + P + ", ndc), 1.0); }", 1);
	}

	private void include(String file, String after) throws IOException {
		replace(file, after, after + "\n#include \"" + CAMERA + "\"", 1);
	}

	/** Before a shared file's own lines, inside its include guard's file: the camera file has a guard of its own. */
	private void includeFirst(String file) throws IOException {
		changed.put(file, "#include \"" + CAMERA + "\"\n" + text(file));
	}

	private String text(String file) throws IOException {
		String text = changed.getOrDefault(file, base.get(file));
		if (text == null) throw new IOException("this Radiante version has no " + file);
		return text;
	}

	private void replace(String file, String from, String to, int times) throws IOException {
		regex(file, Pattern.quote(from), Matcher.quoteReplacement(to), times);
	}

	/** @param times how often it must be found, or -1 for at least once */
	private void regex(String file, String from, String to, int times) throws IOException {
		Matcher matcher = Pattern.compile(from).matcher(text(file));
		int[] found = {0};
		StringBuilder result = new StringBuilder();
		while (matcher.find()) {
			matcher.appendReplacement(result, to);
			found[0]++;
		}
		matcher.appendTail(result);
		if (times < 0 ? found[0] == 0 : found[0] != times) {
			throw new IOException("this Radiante version's " + file + " is not one this mod knows");
		}
		changed.put(file, result.toString());
	}

	private static Map<String, String> read(byte[] zip) throws IOException {
		Map<String, String> files = new HashMap<>();
		try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
			for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
				String name = entry.getName();
				if (name.matches(".*\\.(glsl|rgen|comp|vert)")) {
					files.put(name, new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n"));
				}
			}
		}
		return files;
	}

	private static String resource() throws IOException {
		try (InputStream in = RadiantePack.class.getResourceAsStream("/radiante-pack/camera.glsl")) {
			if (in == null) throw new IOException("the camera shader is missing from the mod's jar");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
		}
	}
}
