package dev.ski.core.route;

import static dev.ski.core.route.Route.WOODED;

import dev.ski.core.route.Route.Mode;
import dev.ski.core.terrain.Surface;

/**
 * Shared terrain traversal costs and physical step bounds used across {@link RouteFinder},
 * {@link RouteProfiles}, and {@link RouteRecommender} so mode tuning cannot drift between planners.
 */
final class StepCostModel {
	/** Base per-block length cost for each routing mode. */
	static final double LENGTH_BALANCED = 0.03;
	static final double LENGTH_SAFE = 0.025;
	static final double LENGTH_FAST = 0.012;

	/** Roughness and slope parameters. */
	static final double ROUGH_BALANCED = 0.6;
	static final double ROUGH_SAFE = 1.2;
	static final double ROUGH_FAST = 0.18;
	static final double EVEN = 0.25;
	static final double STEEP = 0.5;
	static final double STEEPEST = 1.0;
	static final double SLOPED = 0.06;
	static final double DOWN = 0.6;

	/** Tree proximity penalties. */
	static final double[] NEAR_BALANCED = {0, 0.4, 0.12};
	static final double AMONG_BALANCED = 0.1;
	static final double NEAR1_PROFILE = 0.8;
	static final double NEAR2_PROFILE = 0.2;
	static final double AMONG_PROFILE = 0.12;

	/** Drop, step, walking, poling, and climbing penalties. */
	static final double FALL = 1.0;
	static final double FALL_MOST = 3.0;
	static final double FALL_AWAY = 2.0;
	static final double POLED_BALANCED = 0.35;
	static final double WALKED_BALANCED = 0.5;
	static final double POLED_PROFILE = 0.2;
	static final double WALKED_PROFILE = 0.8;
	static final double CLIMBED = 2.5;
	static final double STEP = 0.6;
	static final double STEP_MOST = 1.01;
	static final int STOOD = 2;

	private StepCostModel() {
	}

	/** Tree proximity penalty for a single cell under SAFE/FAST profiles (before FAST's 0.3× multiplier). */
	static double profileTrees(byte near, byte kind) {
		return near == 1 ? NEAR1_PROFILE : near == 2 ? NEAR2_PROFILE : kind == WOODED ? AMONG_PROFILE : 0;
	}

	/**
	 * Per-block static terrain penalty for {@code Mode.BALANCED}. Preserves the exact expression order
	 * required by deterministic route fingerprints.
	 */
	static double balancedCellCost(Ground country, int cell, byte kind, double gentle, boolean stood) {
		return LENGTH_BALANCED
				+ (stood ? 0 : ROUGH_BALANCED * Math.max(0, country.rough[cell] - EVEN)
						+ STEEP * Math.max(0, country.steep[cell] - STEEPEST)
						+ SLOPED * Math.max(0, country.steep[cell] - gentle))
				+ NEAR_BALANCED[country.near[cell]]
				+ (kind == WOODED ? AMONG_BALANCED : 0);
	}

	/** Per-block static terrain penalty (length + roughness + trees) for SAFE or FAST mode. */
	static double profileCellBase(Ground country, int cell, byte kind, boolean safe, boolean stood) {
		double rough = stood ? 0 : Math.max(0, country.rough[cell] - EVEN);
		double trees = profileTrees(country.near[cell], kind);
		return safe ? (LENGTH_SAFE + ROUGH_SAFE * rough + trees) : (LENGTH_FAST + ROUGH_FAST * rough + 0.3 * trees);
	}

	/** Walking or poling penalty for a step in SAFE/FAST profiles when speed drops to push speed or non-skiable ground. */
	static double profileLowSpeedPenalty(Surface surface, double speed, double along, double rise) {
		if (!surface.skiable()) {
			return along * WALKED_PROFILE + CLIMBED * Math.max(0, rise);
		}
		if (speed <= surface.push + 0.01) {
			return along * POLED_PROFILE + CLIMBED * Math.max(0, rise);
		}
		return 0;
	}

	/** Whether stepping vertically from {@code fromH} to {@code toH} is physically traversable at {@code scale}. */
	static boolean verticalStepValid(double rise, int scale) {
		return rise <= STEP_MOST * scale && rise >= (scale > 1 ? -FALL_AWAY * scale : -FALL_MOST - 0.01);
	}
}
