package com.streamer360.capture;

import com.streamer360.StreamConfig;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * One rendered view. Together the views cover every direction the output shows, in a space whose front is -Z and whose
 * top is +Y. The bounds are tangents, as in a projection matrix; they reach a little past the cube's edges, so that
 * filtering at an edge finds real neighbours.
 */
public record Face(int index, Vector3fc right, Vector3fc up, Vector3fc forward, int width, int height, float left,
		float rightEdge, float bottom, float top) {
	public static final int TOP = 4;
	public static final int BOTTOM = 5;
	/** Not one of the picture's: the world seen from the sun. */
	public static final int SUN = 6;
	private static final float BORDER_PIXELS = 4;

	private static final Vector3fc[][] BASES = {
		{v(1, 0, 0), v(0, 1, 0), v(0, 0, -1)}, // front
		{v(0, 0, 1), v(0, 1, 0), v(1, 0, 0)}, // right
		{v(-1, 0, 0), v(0, 1, 0), v(0, 0, 1)}, // back
		{v(0, 0, -1), v(0, 1, 0), v(-1, 0, 0)}, // left
		{v(1, 0, 0), v(0, 0, 1), v(0, 1, 0)}, // top, the front at its lower edge
		{v(1, 0, 0), v(0, 0, -1), v(0, -1, 0)}, // bottom, the front at its upper edge
	};

	private static Vector3fc v(float x, float y, float z) {
		return new Vector3f(x, y, z);
	}

	/** The width a 90 degree view needs so that its middle, its coarsest part, is as fine as the output. */
	public static int sizeFor(StreamConfig config) {
		double pixelsPerRadian = config.format == StreamConfig.Format.FISHEYE
			? config.fisheyeSize / Math.toRadians(config.fisheyeFov)
			: config.equirectWidth / (2 * Math.PI);
		double size = 2 * pixelsPerRadian * config.renderScale / 100.0;
		return Math.clamp((int) Math.ceil(size / 8) * 8, 256, StreamConfig.MAX_SIZE);
	}

	/**
	 * @param sameSize every view whole and of one size, for shader mods that rebuild their buffers when it changes
	 * @param everything also what the output does not show, for showing the player's view from the same pictures
	 */
	public static List<Face> plan(StreamConfig config, int maxSize, boolean sameSize, boolean everything) {
		int size = Math.min(sizeFor(config), maxSize);
		float edge = 1 + 2 * BORDER_PIXELS / size;
		boolean fisheye = config.format == StreamConfig.Format.FISHEYE && !everything;
		double reach = fisheye ? config.fisheyeFov / 2.0 : 180; // How far from the top the output sees, in degrees.
		float sideBottom = -edge;
		int sideHeight = size;
		if (!sameSize && reach < 135) {
			// The lowest point needed is where the image's rim crosses a side view's edge, sqrt(2) further out.
			double lowest = reach <= 90 ? 0 : Math.tan(Math.toRadians(reach - 90)) * Math.sqrt(2);
			sideBottom = Math.max(-edge, (float) -(lowest + 2 * BORDER_PIXELS / size));
			sideHeight = Math.min(size, (int) Math.ceil(size * (edge - sideBottom) / (2 * edge) / 8) * 8);
			sideBottom = edge - 2 * edge * sideHeight / size;
		}
		List<Face> faces = new ArrayList<>(6);
		for (int i = 0; i < 6; i++) {
			boolean side = i < TOP;
			if (side && reach <= 45) continue;
			if (i == BOTTOM && reach <= 125) continue; // Its corners are 125.3 degrees from the top.
			Vector3fc[] basis = BASES[i];
			faces.add(new Face(i, basis[0], basis[1], basis[2], size, side ? sideHeight : size, -edge, edge,
				side ? sideBottom : -edge, edge));
		}
		return faces;
	}

	/** The views a flat camera looks into, one bit for each. */
	static int seen(Matrix4f camera, Matrix4f surroundings) {
		Matrix4f back = new Matrix4f(surroundings).mul(new Matrix4f(camera).invert());
		int seen = 0;
		int steps = 24;
		for (int y = 0; y <= steps; y++) {
			for (int x = 0; x <= steps; x++) {
				// Two points on the line of sight: which depth is near differs from game to game.
				float sx = 2F * x / steps - 1;
				float sy = 2F * y / steps - 1;
				Vector3f near = back.transformProject(new Vector3f(sx, sy, 0.9F));
				Vector3f way = back.transformProject(new Vector3f(sx, sy, 0.1F)).sub(near);
				if (way.dot(near) < 0) way.negate();
				float most = Math.max(Math.abs(way.x), Math.max(Math.abs(way.y), Math.abs(way.z)));
				for (int i = 0; i < BASES.length; i++) {
					// A little more than the exact share, for what lies between the points.
					if (way.dot(BASES[i][2]) > most * 0.9F) seen |= 1 << i;
				}
			}
		}
		return seen;
	}

	/** From the space of the views to this one's own, where it looks along -Z. */
	public Matrix4f view() {
		return new Matrix4f(
			right.x(), up.x(), -forward.x(), 0,
			right.y(), up.y(), -forward.y(), 0,
			right.z(), up.z(), -forward.z(), 0,
			0, 0, 0, 1);
	}

	/** The game's own projection with this view's bounds, so depth keeps the form the game chose. */
	public Matrix4f projection(Matrix4f game) {
		Matrix4f result = new Matrix4f(game);
		result.m00(2 / (rightEdge - left)).m01(0).m02(0);
		result.m10(0).m11(2 / (top - bottom)).m12(0);
		result.m20((rightEdge + left) / (rightEdge - left)).m21((top + bottom) / (top - bottom));
		return result;
	}
}
