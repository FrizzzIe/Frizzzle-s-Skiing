package dev.ski.core.math;

/**
 * What of the game's own arithmetic is wanted where the game is not: done just as it does it, to the last bit,
 * so that what is reckoned here comes out as it did when it was reckoned there.
 */
public final class Maths {
	/** As a float, which it has to stay: what it is multiplied by is a float too. */
	public static final float SQRT_OF_TWO = (float) Math.sqrt(2.0F);

	private Maths() {
	}

	public static int floor(float value) {
		int whole = (int) value;
		return value < whole ? whole - 1 : whole;
	}

	public static int floor(double value) {
		int whole = (int) value;
		return value < whole ? whole - 1 : whole;
	}

	public static int clamp(int value, int min, int max) {
		return Math.min(Math.max(value, min), max);
	}

	public static float clamp(float value, float min, float max) {
		return value < min ? min : Math.min(value, max);
	}

	public static double clamp(double value, double min, double max) {
		return value < min ? min : Math.min(value, max);
	}

	public static float lerp(float part, float from, float to) {
		return from + part * (to - from);
	}

	public static double lerp(double part, double from, double to) {
		return from + part * (to - from);
	}

	/** Between four corners: along the first two and the last two, and then between those. */
	public static double lerp2(double partX, double partZ, double x0z0, double x1z0, double x0z1, double x1z1) {
		return lerp(partZ, lerp(partX, x0z0, x1z0), lerp(partX, x0z1, x1z1));
	}

	public static double lengthSquared(double x, double z) {
		return x * x + z * z;
	}
}
