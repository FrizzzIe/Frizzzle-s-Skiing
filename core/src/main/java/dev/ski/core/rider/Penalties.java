package dev.ski.core.rider;

import dev.ski.core.terrain.Surface;

/**
 * Unified landing, edge-catch, wall-collision, surface-cushion, and damage rules shared by client physics and
 * server verification.
 */
public final class Penalties {
	public static final float CLEAN_TILT = 20F;
	public static final float BACKSEAT_ANGLE = 25F;
	public static final float UPRIGHT_LIMIT = 55F;
	public static final float HEAD_FIRST_TILT = 105F;
	public static final float HELD_ON_SHAKEN = 0.50F;
	public static final float BACKSEAT_LEAST_SHAKEN = 0.60F;

	public static final double SAFE_INTO = 0.78;
	public static final double SKETCHY_INTO = 0.82;
	public static final double BACKSEAT_INTO = 1.00;
	public static final double CRASH_INTO = 1.18;

	public static final double SKETCHY_COST = 0.20;
	public static final double BACKSEAT_COST = 0.30;

	public static final double WALL_GRAZE = 0.35;
	public static final double WALL_CRASH = 0.65;

	public static final double SLOPE_ALONG_WEIGHT = 0.75;
	public static final double SLOPE_ACROSS_WEIGHT = 0.35;
	public static final double SLOPE_STILL_WEIGHT = 0.55;
	private static final double MAX_REF_GRAD = Math.tan(Math.toRadians(40.0));

	public static final int SNOW_NONE = 0, SNOW_POWDER = 1, SNOW_WIND = 2, SNOW_CRUST = 3;

	public enum Grade {
		CLEAN, SKETCHY, BACKSEAT, CRASH
	}

	public enum CrashCause {
		NONE, ATTITUDE, IMPACT, EDGE_CATCH, WALL
	}

	public enum WallTier {
		NONE, GRAZE, STAGGER, CRASH
	}

	public record SurfaceProfile(
			double damageScale,
			double impactForgive,
			float tiltBonus,
			double tumbleFriction,
			double edgeCatchScale,
			boolean fluid,
			boolean lava) {
	}

	public record LandingEval(
			Grade grade,
			CrashCause cause,
			float shaken,
			double speedCost,
			boolean headFirst,
			boolean plungeWater) {
	}

	public record WallEval(
			WallTier tier,
			double effectiveImpact,
			double speedKeep,
			float shaken,
			float damage) {
	}

	private Penalties() {
	}

	/**
	 * Resolves surface damage multiplier, impact forgiveness, attitude bonus, tumble friction, and edge-catch
	 * sensitivity from vanilla {@link Surface} and Microvoxel deep-snow state.
	 */
	public static SurfaceProfile surfaceProfile(Surface surface, double deepPowder, int snowKind, boolean crustBroken) {
		double clampedDepth = clamp(deepPowder, 0.0, 1.0);
		return switch (surface) {
			case POWDER -> powderLerp(Math.max(0.75, clampedDepth), 0.55);
			case SNOW -> switch (snowKind) {
				case SNOW_POWDER -> powderLerp(clampedDepth, lerp(1.0, 0.55, clampedDepth));
				case SNOW_WIND -> new SurfaceProfile(1.12, 0.92, -2F, 0.018, 1.10, false, false);
				case SNOW_CRUST -> {
					double cushion = crustBroken ? clampedDepth : clampedDepth * 0.75;
					SurfaceProfile base = powderLerp(cushion, 1.25);
					yield new SurfaceProfile(base.damageScale, base.impactForgive, base.tiltBonus, base.tumbleFriction, 1.25, false, false);
				}
				default -> new SurfaceProfile(1.00, 1.00, 0F, 0.022, 1.00, false, false);
			};
			case ICE -> new SurfaceProfile(1.35, 0.80, -6F, 0.006, 1.35, false, false);
			case GRASS -> new SurfaceProfile(1.30, 0.85, -4F, 0.035, 1.25, false, false);
			case NONE -> new SurfaceProfile(1.60, 0.70, -8F, 0.040, 1.45, false, false);
			case WATER -> new SurfaceProfile(0.0, 1.25, 0F, 0.030, 0.40, true, false);
			case LAVA -> new SurfaceProfile(0.0, 1.25, 0F, 0.030, 0.40, true, true);
		};
	}

	private static SurfaceProfile powderLerp(double depth, double edgeCatchScale) {
		return new SurfaceProfile(
				lerp(1.00, 0.40, depth),
				lerp(1.00, 1.45, depth),
				(float) lerp(0.0, 10.0, depth),
				lerp(0.022, 0.045, depth),
				edgeCatchScale,
				false,
				false);
	}

	/**
	 * Computes the weighted reference terrain gradient for air-to-ground attitude judgment:
	 * along-travel slope gets {@value #SLOPE_ALONG_WEIGHT}, cross-slope gets {@value #SLOPE_ACROSS_WEIGHT}.
	 */
	public static void weightedGradient(double gradX, double gradZ, double vx, double vz, double[] outGrad) {
		double vh = Math.hypot(vx, vz);
		double effX;
		double effZ;
		if (vh > 0.05) {
			double dx = vx / vh;
			double dz = vz / vh;
			double rx = -dz;
			double rz = dx;
			double gAlong = gradX * dx + gradZ * dz;
			double gAcross = gradX * rx + gradZ * rz;
			effX = SLOPE_ALONG_WEIGHT * gAlong * dx + SLOPE_ACROSS_WEIGHT * gAcross * rx;
			effZ = SLOPE_ALONG_WEIGHT * gAlong * dz + SLOPE_ACROSS_WEIGHT * gAcross * rz;
		} else {
			effX = SLOPE_STILL_WEIGHT * gradX;
			effZ = SLOPE_STILL_WEIGHT * gradZ;
		}
		double mag = Math.hypot(effX, effZ);
		if (mag > MAX_REF_GRAD && mag > 1.0E-9) {
			double scale = MAX_REF_GRAD / mag;
			effX *= scale;
			effZ *= scale;
		}
		outGrad[0] = effX;
		outGrad[1] = effZ;
	}

	/**
	 * Evaluates a landing from body tilt, backseat angle, ski yaw misalignment, horizontal speed, normal impact
	 * speed, grab state, and surface profile.
	 */
	public static LandingEval evaluateLanding(
			float tiltDeg,
			float backseatDeg,
			float yawMisalignDeg,
			double horizSpeed,
			double into,
			boolean holdingGrab,
			SurfaceProfile profile) {
		boolean headFirst = tiltDeg > HEAD_FIRST_TILT;
		if (profile.fluid()) {
			boolean plunge = into > 0.75 || tiltDeg > 45F;
			if (tiltDeg > UPRIGHT_LIMIT) {
				return new LandingEval(Grade.CRASH, CrashCause.ATTITUDE, 1.0F, 0.65, headFirst, true);
			}
			Grade grade;
			if (backseatDeg > BACKSEAT_ANGLE) {
				grade = Grade.BACKSEAT;
			} else if (holdingGrab || tiltDeg > CLEAN_TILT || plunge) {
				grade = Grade.SKETCHY;
			} else {
				grade = Grade.CLEAN;
			}
			float shaken = 0F;
			if (grade != Grade.CLEAN) {
				shaken = (float) Math.max(clamp((tiltDeg - CLEAN_TILT) / (UPRIGHT_LIMIT - CLEAN_TILT), 0.0, 1.0), holdingGrab ? HELD_ON_SHAKEN : 0.0);
				if (plunge) {
					shaken = Math.max(shaken, 0.5F);
				}
				if (grade == Grade.BACKSEAT) {
					shaken = Math.max(shaken, BACKSEAT_LEAST_SHAKEN);
				}
			}
			double cost = grade == Grade.CLEAN ? 0.0 : (grade == Grade.BACKSEAT ? BACKSEAT_COST : SKETCHY_COST) * shaken;
			return new LandingEval(grade, CrashCause.NONE, shaken, cost, headFirst, plunge);
		}

		float crashTilt = Math.max(35F, UPRIGHT_LIMIT + profile.tiltBonus);
		float cleanTilt = Math.max(12F, CLEAN_TILT + profile.tiltBonus * 0.5F);
		double crashInto = CRASH_INTO * profile.impactForgive;
		double sketchyInto = SKETCHY_INTO * profile.impactForgive;
		double backseatInto = BACKSEAT_INTO * profile.impactForgive;

		double speedFactor = clamp((horizSpeed - 0.35) / 0.55, 0.0, 1.0);
		double yawLoad = speedFactor * profile.edgeCatchScale * clamp((yawMisalignDeg - 40.0) / 45.0, 0.0, 1.5);
		double tiltLoad = clamp((tiltDeg - 18.0) / Math.max(1.0, crashTilt - 18.0), 0.0, 2.0);
		double impactLoad = clamp((into - 0.35 * profile.impactForgive) / Math.max(0.1, crashInto - 0.35 * profile.impactForgive), 0.0, 2.0);

		CrashCause cause = CrashCause.NONE;
		if (tiltDeg > crashTilt) {
			cause = CrashCause.ATTITUDE;
		} else if (into > crashInto) {
			cause = CrashCause.IMPACT;
		} else if (yawLoad >= 1.0) {
			cause = CrashCause.EDGE_CATCH;
		} else if ((into > 0.45 * profile.impactForgive || tiltLoad > 0.55)
				&& (tiltLoad + 0.65 * impactLoad + 0.60 * yawLoad >= 1.35)) {
			double wImpact = 0.65 * impactLoad;
			double wYaw = 0.60 * yawLoad;
			if (wImpact >= tiltLoad && wImpact >= wYaw) {
				cause = CrashCause.IMPACT;
			} else if (wYaw >= tiltLoad && wYaw >= wImpact) {
				cause = CrashCause.EDGE_CATCH;
			} else {
				cause = CrashCause.ATTITUDE;
			}
		}

		if (cause != CrashCause.NONE) {
			return new LandingEval(Grade.CRASH, cause, 1.0F, 0.45, headFirst, false);
		}

		Grade grade;
		if (backseatDeg > BACKSEAT_ANGLE || into >= backseatInto) {
			grade = Grade.BACKSEAT;
		} else if (holdingGrab || tiltDeg > cleanTilt || into >= sketchyInto || yawLoad >= 0.45) {
			grade = Grade.SKETCHY;
		} else {
			grade = Grade.CLEAN;
		}

		double hardExtra = into > 0.4 * profile.impactForgive
				? clamp((into - 0.4 * profile.impactForgive) * 0.2, 0.0, 0.15)
				: 0.0;

		if (grade == Grade.CLEAN) {
			return new LandingEval(Grade.CLEAN, CrashCause.NONE, 0F, hardExtra, headFirst, false);
		}

		double tiltRatio = clamp((tiltDeg - cleanTilt) / Math.max(1.0, crashTilt - cleanTilt), 0.0, 1.0);
		double impactRatio = clamp((into - sketchyInto) / Math.max(0.05, crashInto - sketchyInto), 0.0, 1.0);
		double shakenD = Math.max(Math.max(tiltRatio, holdingGrab ? HELD_ON_SHAKEN : 0.0), Math.max(impactRatio, yawLoad * 0.85));
		if (grade == Grade.BACKSEAT) {
			shakenD = Math.max(shakenD, BACKSEAT_LEAST_SHAKEN);
		}
		float shaken = (float) clamp(shakenD, 0.0, 1.0);
		double poseCost = (grade == Grade.BACKSEAT ? BACKSEAT_COST : SKETCHY_COST) * shaken;
		double speedCost = clamp(poseCost + hardExtra, 0.0, 0.45);
		return new LandingEval(grade, CrashCause.NONE, shaken, speedCost, headFirst, false);
	}

	/**
	 * Unified fall damage formula combining normal impact speed, landing grade, head-first severity, and surface
	 * cushioning/hardness.
	 */
	public static float landingDamage(double into, Grade grade, boolean headFirst, SurfaceProfile profile) {
		if (profile.fluid() || profile.damageScale <= 0.0) {
			return 0F;
		}
		double safeInto = SAFE_INTO * profile.impactForgive;
		double hEq = (into * into) / (2.0 * Forces.GRAVITY);
		double hSafe = (safeInto * safeInto) / (2.0 * Forces.GRAVITY);
		double base = Math.max(0.0, (hEq - hSafe) * 0.9);
		double poseMult = switch (grade) {
			case CLEAN -> 1.0;
			case SKETCHY -> 1.2;
			case BACKSEAT -> 1.35;
			case CRASH -> headFirst ? 2.1 : 1.6;
		};
		double damage = base * poseMult * profile.damageScale;
		if (grade == Grade.CRASH && headFirst) {
			double floor = (2.0 + clamp(into, 0.0, 0.8) * 2.5) * profile.damageScale;
			damage = Math.max(damage, floor);
		}
		return damage < 0.25 ? 0F : (float) damage;
	}

	/** Hardness multiplier for an obstacle hit horizontally. */
	public static double wallHardness(Surface surface) {
		return switch (surface) {
			case POWDER -> 0.55;
			case SNOW -> 0.75;
			case GRASS -> 0.95;
			case ICE -> 1.00;
			case NONE -> 1.15;
			case WATER, LAVA -> 0.40;
		};
	}

	/** Evaluates horizontal obstacle collisions from normal speed lost and obstacle hardness. */
	public static WallEval evaluateWall(double lostSpeed, double wallHardness) {
		if (lostSpeed <= 1.0E-4) {
			return new WallEval(WallTier.NONE, 0.0, 1.0, 0F, 0F);
		}
		double eff = lostSpeed * wallHardness;
		if (eff < WALL_GRAZE) {
			return new WallEval(WallTier.GRAZE, eff, 1.0, 0F, 0F);
		}
		if (eff < WALL_CRASH) {
			float damage = (float) ((eff - WALL_GRAZE) * 6.0);
			float shaken = (float) clamp((eff - WALL_GRAZE) / (WALL_CRASH - WALL_GRAZE) * 0.8 + 0.2, 0.2, 1.0);
			return new WallEval(WallTier.STAGGER, eff, 0.65, shaken, damage < 0.25F ? 0F : damage);
		}
		float damage = (float) (3.5 + (eff - WALL_CRASH) * 18.0 + Math.max(0.0, eff - 1.0) * 10.0);
		return new WallEval(WallTier.CRASH, eff, 0.30, 1.0F, damage);
	}

	private static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}
}
