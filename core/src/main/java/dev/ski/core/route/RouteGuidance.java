package dev.ski.core.route;

import java.util.Arrays;

import dev.ski.core.math.Maths;
import org.jetbrains.annotations.Nullable;

/**
 * Continuity hints passed from live guidance into local/remote planning so minor drift or window shifts
 * keep the skier on the same ski corridor instead of jumping to an alternate valley or branch.
 *
 * @param reference  current route whose corridor should be preferred (or rejoined), or null
 * @param fromIndex  earliest point on {@code reference} relevant to the skier
 * @param rejoin     when true, merge smoothly back onto {@code reference} ahead rather than replanning to the far edge
 * @param headingX   unit X component of initial travel direction, or 0 when unconstrained
 * @param headingZ   unit Z component of initial travel direction, or 0 when unconstrained
 * @param stickiness multiplier for off-corridor cost bias (0 disables corridor bias, 1 is standard)
 */
public record RouteGuidance(
		@Nullable Route reference,
		int fromIndex,
		boolean rejoin,
		double headingX,
		double headingZ,
		double stickiness) {

	private static final float SQRT2 = (float) Maths.SQRT_OF_TWO;
	/** Free buffer around the reference centerline (in blocks) where small local adjustments incur zero bias. */
	static final double CORRIDOR_BUFFER = 3.0;
	/** Distance beyond {@link #CORRIDOR_BUFFER} over which the corridor bias ramps to its cap. */
	static final double CORRIDOR_RAMP = 18.0;
	/** Maximum distance off a reference route that a local rejoin will still try to bridge. */
	static final double MAX_REJOIN_OFF = 128.0;

	public RouteGuidance {
		fromIndex = Math.max(0, fromIndex);
		double norm = Math.hypot(headingX, headingZ);
		if (Double.isFinite(norm) && norm > 1.0E-4) {
			headingX /= norm;
			headingZ /= norm;
		} else {
			headingX = 0;
			headingZ = 0;
		}
		stickiness = Double.isFinite(stickiness) ? Math.max(0, stickiness) : 0;
	}

	/** Heading-only hint (e.g. extending a route from its tail without flipping direction). */
	public static RouteGuidance heading(double dirX, double dirZ) {
		return new RouteGuidance(null, 0, false, dirX, dirZ, 0);
	}

	/** Corridor stickiness and initial heading for forward refinement along an active route. */
	public static RouteGuidance sticky(@Nullable Route reference, int fromIndex, double dirX, double dirZ) {
		return new RouteGuidance(reference, fromIndex, false, dirX, dirZ, reference != null ? 1.0 : 0);
	}

	/** Local drift recovery: merge smoothly back onto {@code reference} ahead of {@code fromIndex}. */
	public static RouteGuidance rejoin(Route reference, int fromIndex, double dirX, double dirZ) {
		return new RouteGuidance(reference, fromIndex, true, dirX, dirZ, 1.0);
	}

	public boolean hasHeading() {
		return headingX != 0 || headingZ != 0;
	}

	boolean hasCorridor() {
		return reference != null && stickiness > 0 && reference.size >= 2;
	}

	/**
	 * Two-pass Chamfer distance transform (in blocks) from every cell in {@code country} to the forward portion
	 * of {@code reference}. Runs in O(side^2) and returns null if none of {@code reference} falls inside {@code country}.
	 */
	@Nullable
	static float[] distanceField(Ground country, Route reference, int fromIndex) {
		int side = country.side, scale = country.scale;
		int start = Maths.clamp(fromIndex, 0, reference.size - 1);
		float inf = side * (float) scale * 4F + 1F;
		float[] dist = new float[side * side];
		Arrays.fill(dist, inf);
		boolean any = false;
		int prevX = -1, prevZ = -1;
		for (int i = start; i < reference.size; i++) {
			double rx = reference.x[i], rz = reference.z[i];
			if (!country.inside(rx, rz, 0)) {
				prevX = prevZ = -1;
				continue;
			}
			int cell = country.at(rx, rz);
			int cx = cell % side, cz = cell / side;
			dist[cell] = 0F;
			any = true;
			if (prevX >= 0) {
				int steps = Math.max(Math.abs(cx - prevX), Math.abs(cz - prevZ));
				for (int s = 1; s < steps; s++) {
					int ix = prevX + (cx - prevX) * s / steps;
					int iz = prevZ + (cz - prevZ) * s / steps;
					dist[ix + iz * side] = 0F;
				}
			}
			prevX = cx;
			prevZ = cz;
		}
		if (!any) {
			return null;
		}
		float ortho = scale;
		float diag = SQRT2 * scale;
		// Forward pass: top-left to bottom-right.
		for (int z = 0; z < side; z++) {
			int row = z * side;
			for (int x = 0; x < side; x++) {
				int idx = row + x;
				float best = dist[idx];
				if (x > 0) best = Math.min(best, dist[idx - 1] + ortho);
				if (z > 0) {
					best = Math.min(best, dist[idx - side] + ortho);
					if (x > 0) best = Math.min(best, dist[idx - side - 1] + diag);
					if (x + 1 < side) best = Math.min(best, dist[idx - side + 1] + diag);
				}
				dist[idx] = best;
			}
		}
		// Backward pass: bottom-right to top-left.
		for (int z = side - 1; z >= 0; z--) {
			int row = z * side;
			for (int x = side - 1; x >= 0; x--) {
				int idx = row + x;
				float best = dist[idx];
				if (x + 1 < side) best = Math.min(best, dist[idx + 1] + ortho);
				if (z + 1 < side) {
					best = Math.min(best, dist[idx + side] + ortho);
					if (x + 1 < side) best = Math.min(best, dist[idx + side + 1] + diag);
					if (x > 0) best = Math.min(best, dist[idx + side - 1] + diag);
				}
				dist[idx] = best;
			}
		}
		return dist;
	}

	/** Nonnegative per-block penalty for straying outside the reference corridor. */
	static double corridorPenalty(float dist, double stickiness, double maxPerBlock) {
		if (stickiness <= 0 || dist <= CORRIDOR_BUFFER) {
			return 0;
		}
		double away = dist - CORRIDOR_BUFFER;
		return stickiness * maxPerBlock * Math.min(1.0, away / CORRIDOR_RAMP);
	}

	/** Nonnegative initial turn penalty aligning the first move with current travel direction. */
	static double headingPenalty(double dirX, double dirZ, double moveX, double moveZ, double speed, boolean safe) {
		if (dirX == 0 && dirZ == 0) {
			return 0;
		}
		double dot = Maths.clamp(dirX * moveX + dirZ * moveZ, -1.0, 1.0);
		double angle = Math.acos(dot);
		double weight = (safe ? 2.4 : 1.6) * (0.4 + Math.min(1.6, Math.max(0, speed)));
		return weight * angle * angle;
	}
}
