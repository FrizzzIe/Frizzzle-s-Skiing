package dev.ski;

import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;

import net.minecraft.util.Mth;

/**
 * A body-to-world rotation. At Minecraft yaw zero the body stands along +y and faces +z; +x is its left.
 * Pitch forward is +x, roll right is +z, and yaw right is -y. Mouse yaw still turns about world -y.
 */
public final class SkiAttitude {

	private SkiAttitude() {
	}

	public static Quaternionf upright(float heading) {
		return new Quaternionf().rotationY(-heading * Mth.DEG_TO_RAD);
	}

	/** Integrates degrees about the current body axes together, without giving one stick priority over another. */
	public static void rotateBody(Quaternionf attitude, float pitch, float roll, float yaw) {
		float angle = (float) Math.sqrt(pitch * pitch + roll * roll + yaw * yaw);
		if (angle > 0) {
			attitude.mul(new Quaternionf().rotationAxis(angle * Mth.DEG_TO_RAD, pitch / angle, -yaw / angle, roll / angle)).normalize();
		}
	}

	public static void rotateWorld(Quaternionf attitude, float yaw) {
		attitude.premul(upright(yaw)).normalize();
	}

	/** Angle between the body's up and world up, regardless of how it reached this attitude. */
	public static float tilt(Quaternionfc attitude) {
		float up = attitude.transform(new Vector3f(0, 1, 0)).y;
		return (float) Math.acos(Mth.clamp(up, -1, 1)) * Mth.RAD_TO_DEG;
	}

	/** Heading of the horizontal projection of the body's forward, kept near the previous unwrapped heading. */
	public static float heading(Quaternionfc attitude, float previous) {
		Vector3f forward = attitude.transform(new Vector3f(0, 0, 1));
		if (forward.x * forward.x + forward.z * forward.z < 1.0E-6F) {
			return previous;
		}
		float heading = (float) Math.atan2(-forward.x, forward.z) * Mth.RAD_TO_DEG;
		return previous + Mth.wrapDegrees(heading - previous);
	}

	/** World rotation to apply to vanilla's view, preserving the eyes' yaw and pitch relative to the body. */
	public static Quaternionf viewRotation(Quaternionfc attitude, float heading) {
		return new Quaternionf(attitude).rotateY(heading * Mth.DEG_TO_RAD);
	}

	/** Correction after vanilla's model yaw (180 - heading), before its model scale. */
	public static Quaternionf modelRotation(Quaternionfc attitude, float heading) {
		return new Quaternionf().rotationY((heading - 180) * Mth.DEG_TO_RAD).mul(attitude).rotateY((float) Math.PI);
	}

	/**
	 * The rotation from one attitude to another about the body's own axes, in degrees: x is pitch forward, y is
	 * roll right, and z is yaw right, as {@link #rotateBody} takes them. Along the shortest arc.
	 */
	public static Vector3f turned(Quaternionfc from, Quaternionfc to, Vector3f dest) {
		Quaternionf by = new Quaternionf(from).conjugate().mul(to);
		float sin = (float) Math.sqrt(by.x * by.x + by.y * by.y + by.z * by.z);
		if (sin < 1.0E-6F) {
			return dest.zero();
		}
		float angle = 2 * (float) Math.atan2(sin, Math.abs(by.w)) * Mth.RAD_TO_DEG * (by.w < 0 ? -1 : 1) / sin;
		return dest.set(by.x * angle, by.z * angle, -by.y * angle);
	}

	/** How far the body's head is over from world up, in degrees: x to its own right, and y forwards. */
	public static Vector3f lean(Quaternionfc attitude, Vector3f dest) {
		attitude.transformInverse(dest.set(0, 1, 0));
		return dest.set((float) Math.asin(Mth.clamp(dest.x, -1, 1)) * Mth.RAD_TO_DEG, (float) Math.asin(Mth.clamp(-dest.z, -1, 1)) * Mth.RAD_TO_DEG, 0);
	}

	/** Angular separation; q and -q represent the same rotation. Accounts for small normalization errors. */
	public static float difference(Quaternionfc first, Quaternionfc second) {
		double dot = (double) first.x() * second.x() + (double) first.y() * second.y()
				+ (double) first.z() * second.z() + (double) first.w() * second.w();
		double firstLength = (double) first.x() * first.x() + (double) first.y() * first.y()
				+ (double) first.z() * first.z() + (double) first.w() * first.w();
		double secondLength = (double) second.x() * second.x() + (double) second.y() * second.y()
				+ (double) second.z() * second.z() + (double) second.w() * second.w();
		return (float) (2 * Math.acos(Mth.clamp(Math.abs(dot) / Math.sqrt(firstLength * secondLength), 0, 1))) * Mth.RAD_TO_DEG;
	}

	/** Network values are normalized in double precision, including finite values too large to square as floats. */
	public static Quaternionf normalized(float x, float y, float z, float w) {
		double length = (double) x * x + (double) y * y + (double) z * z + (double) w * w;
		if (!Double.isFinite(length) || length < 1.0E-12) {
			return new Quaternionf();
		}
		double inverse = 1 / Math.sqrt(length);
		return new Quaternionf((float) (x * inverse), (float) (y * inverse), (float) (z * inverse), (float) (w * inverse));
	}
}
