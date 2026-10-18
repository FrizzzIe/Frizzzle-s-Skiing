package dev.ski.client;

import net.minecraft.util.Mth;

/**
 * The snow that a track pushes up at its sides: a low rim along each edge of each groove, steeper on the side of
 * the groove than away from it. A track lies flat on the snow, and these are all of it that stand up; but with
 * them, and with the sun on the one side of each and not on the other, the groove between them reads as one that
 * is pressed into the snow.
 */
final class SkiTrackRims {
	/** What is kept of a corner: where it is, east and south; where it is in the picture; and how far it is over the snow. */
	static final int STRIDE = 5;
	/** The most grooves that a track has, and so the most bands that its rims are made of: two to a side of each. */
	static final int GROOVES = 2, BANDS = GROOVES * 2 * 2;
	/** Where the two grooves are across the track of skis that ran straight, from its left; and the one groove of any other. */
	static final double[] PAIR = {1 / 8.0, 3 / 8.0, 5 / 8.0, 7 / 8.0}, ONE = {0, 1};
	/** How much of a rim's width is the side of it that faces the groove. */
	private static final double INNER = 0.35;
	/**
	 * Where the sun is put off to the south of the line that it goes over by, so that it lights the sides of a track
	 * that runs east and west unlike as well; how much one side of a rim is darkened for how much less it faces the
	 * sun than flat snow does, and the darkest that it gets; and how much the moon does of what the sun does, and
	 * how much of it rain takes away.
	 */
	private static final float TILT = 0.3F, GAIN = 1.5F, DARKEST = 0.6F, NIGHT = 0.4F, WET = 0.8F;

	private SkiTrackRims() {
	}

	/**
	 * Makes the bands that the rims of a stretch of track are made of. A rim goes along each edge of each groove;
	 * one between two grooves is no wider than half of what is between them, so that the two rims there meet and
	 * do not cross. What the stretch is in the picture is not wanted of a band, and is left as nothing.
	 *
	 * @param stretch the four corners of the stretch, of {@link #STRIDE} each: where it begins on the left, where it
	 *        ends on the left and on the right, and where it begins on the right
	 * @param grooves where each groove begins and ends, as much of the way across the stretch from its left
	 * @param wide how wide a rim is, at the most
	 * @param high how far the top of a rim is over its foot at the groove
	 * @param inner how far over the snow the foot of a rim is at its groove
	 * @param outer how far over the snow the foot of a rim is away from its groove
	 * @param bands where the bands are put, one after another, each of four corners in the same order as a stretch
	 * @param normals where the way that each band faces is put, three to a band
	 * @return how many bands there are; those that would be folded over are left out
	 */
	static int bands(double[] stretch, double[] grooves, double wide, double high, double inner, double outer, double[] bands, double[] normals) {
		double fromAcross = across(stretch, 0, 3 * STRIDE), toAcross = across(stretch, STRIDE, 2 * STRIDE);
		if (fromAcross < 1.0E-6 || toAcross < 1.0E-6) {
			return 0;
		}
		double top = inner + high;
		int count = 0;
		for (int groove = 0; groove < grooves.length; groove += 2) {
			for (int side = 0; side < 2; side++) {
				double at = grooves[groove + side];
				double room = side == 0 ? groove == 0 ? Double.POSITIVE_INFINITY : (at - grooves[groove - 1]) / 2
						: groove + 2 == grooves.length ? Double.POSITIVE_INFINITY : (grooves[groove + 2] - at) / 2;
				// Out from the groove to the left of the stretch from its left edge, and to the right from its right.
				double out = side == 0 ? 1 : -1;
				double fromWide = Math.min(wide, room * fromAcross), toWide = Math.min(wide, room * toAcross);
				if (fromWide < 1.0E-4 || toWide < 1.0E-4) continue;
				double[] edge = new double[4], peak = new double[4], foot = new double[4];
				end(stretch, 0, 3 * STRIDE, fromAcross, at, out, fromWide, edge, peak, foot, 0);
				end(stretch, STRIDE, 2 * STRIDE, toAcross, at, out, toWide, edge, peak, foot, 2);
				if (side == 0) {
					count = band(bands, normals, count, foot, outer, peak, top);
					count = band(bands, normals, count, peak, top, edge, inner);
				} else {
					count = band(bands, normals, count, edge, inner, peak, top);
					count = band(bands, normals, count, peak, top, foot, outer);
				}
			}
		}
		return count;
	}

	/** How far apart a stretch's two corners at one of its ends are. */
	private static double across(double[] stretch, int left, int right) {
		return Math.hypot(stretch[left] - stretch[right], stretch[left + 1] - stretch[right + 1]);
	}

	/** Where a rim's edge, top and foot are at one end of a stretch, put at {@code to} and the one after it of each. */
	private static void end(double[] stretch, int left, int right, double across, double at, double out, double wide,
			double[] edge, double[] peak, double[] foot, int to) {
		double edgeX = Mth.lerp(at, stretch[left], stretch[right]), edgeZ = Mth.lerp(at, stretch[left + 1], stretch[right + 1]);
		double outX = (stretch[left] - stretch[right]) / across * out, outZ = (stretch[left + 1] - stretch[right + 1]) / across * out;
		edge[to] = edgeX;
		edge[to + 1] = edgeZ;
		peak[to] = edgeX + outX * wide * INNER;
		peak[to + 1] = edgeZ + outZ * wide * INNER;
		foot[to] = edgeX + outX * wide;
		foot[to + 1] = edgeZ + outZ * wide;
	}

	/**
	 * Adds the band between two lines along a stretch, the one to its left and the other to its right, each at the
	 * one height over the snow along it; if it is one that is not folded over.
	 */
	private static int band(double[] bands, double[] normals, int count, double[] left, double leftOver, double[] right, double rightOver) {
		int at = count * 4 * STRIDE;
		corner(bands, at, left[0], left[1], leftOver);
		corner(bands, at + STRIDE, left[2], left[3], leftOver);
		corner(bands, at + 2 * STRIDE, right[2], right[3], rightOver);
		corner(bands, at + 3 * STRIDE, right[0], right[1], rightOver);
		if (!convex(bands, at)) {
			return count;
		}
		// Across its two diagonals, which is the way that it faces on the whole if it is not quite flat.
		double ax = bands[at + 2 * STRIDE] - bands[at], ay = bands[at + 2 * STRIDE + 4] - bands[at + 4], az = bands[at + 2 * STRIDE + 1] - bands[at + 1];
		double bx = bands[at + 3 * STRIDE] - bands[at + STRIDE], by = bands[at + 3 * STRIDE + 4] - bands[at + STRIDE + 4], bz = bands[at + 3 * STRIDE + 1] - bands[at + STRIDE + 1];
		double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
		double length = Math.sqrt(nx * nx + ny * ny + nz * nz) * Math.signum(ny);
		if (Math.abs(length) < 1.0E-12) {
			return count;
		}
		normals[count * 3] = nx / length;
		normals[count * 3 + 1] = ny / length;
		normals[count * 3 + 2] = nz / length;
		return count + 1;
	}

	private static void corner(double[] to, int at, double x, double z, double over) {
		to[at] = x;
		to[at + 1] = z;
		to[at + 2] = 0;
		to[at + 3] = 0;
		to[at + 4] = over;
	}

	/** Whether four corners of {@link #STRIDE} from {@code at} bulge nowhere inwards, and are seen from above in the order that they go. */
	static boolean convex(double[] corners, int at) {
		for (int i = 0; i < 4; i++) {
			int a = at + i * STRIDE, b = at + (i + 1) % 4 * STRIDE, c = at + (i + 2) % 4 * STRIDE;
			if ((corners[b] - corners[a]) * (corners[c + 1] - corners[b + 1]) - (corners[b + 1] - corners[a + 1]) * (corners[c] - corners[b]) > -1.0E-6) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Where the light that the sun gives is from, or that of the moon when the sun is down, and how much it lights
	 * the side of a rim that faces it over the side that does not: little near the horizon and in the rain.
	 *
	 * @param angle how far round the sun has gone from noon, as the level tells it
	 * @param to where it is put: the way to the light, east, up and south, and then how much
	 */
	static void light(float angle, float rain, float[] to) {
		float x = -Mth.sin(angle), y = Mth.cos(angle), z = TILT, strength = 1;
		if (y < 0) {
			x = -x;
			y = -y;
			z = -z;
			strength = NIGHT;
		}
		strength *= Mth.clamp(y * 4, 0, 1) * (1 - rain * WET);
		float length = Mth.sqrt(x * x + y * y + z * z);
		to[0] = x / length;
		to[1] = y / length;
		to[2] = z / length;
		to[3] = strength;
	}

	/**
	 * How light a side that faces some way is, of how light flat snow is: as light as it where it faces the sun
	 * as much or more, and darker where less.
	 */
	static float shade(float nx, float ny, float nz, float[] light) {
		float faces = nx * light[0] + ny * light[1] + nz * light[2] - light[1];
		return Mth.clamp(1 + GAIN * light[3] * faces, DARKEST, 1);
	}
}
