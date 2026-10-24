package dev.ski.rider;

import org.joml.Quaternionfc;
import org.joml.Vector3f;

import net.minecraft.util.Mth;

/**
 * What a skier does in the air that counts for something: turning over, which the sticks of a radio and the
 * weight thrown off the ground have them do, a hand on the skis, and what is made of it all when they come
 * down. How they fly is {@link Physics}.
 */
public final class Tricks {
	/**
	 * Turning over in the air: the degrees per tick that thrown weight adds each tick, and the most that it
	 * gets to. Let go, the skier keeps this share of the turning each tick, and so stays as they are.
	 */
	private static final float SPIN = 2, SPIN_MOST = 18, SPIN_KEPT = 0.6F;
	/** A skier who is tucked up turns over this much faster than one who is not: there is less of them to turn. */
	private static final float SPIN_TUCK = 1.4F;
	/** Preserve the radio's previous maximum yaw rate while integrating it about the body rather than the world. */
	private static final float YAW_MOST = 17;
	/** Maximum body-axis rate in degrees per second, including the existing tuck multiplier. */
	public static final float AIR_RATE = SPIN_MOST * SPIN_TUCK * 20;
	/** Up to this far from upright the skis take a landing, and what is left of the speed when they do not. */
	private static final float UPRIGHT = 55;
	static final double TUMBLE = 0.3;
	/** Having leant this far over in a flight that turned the skis right round, and come upright again, is a trick with a name to it. */
	private static final float CORKED = 45;
	/** Skis that came down this far short of another half turn round are taken to have made it. */
	private static final float SHORT = 45;
	/**
	 * Skis that come down no further than this from upright, in degrees, with no hand on them, come down clean.
	 * Further over than that, or with hold of them still, the landing is sketchy; and with the head back
	 * against where they go by more than {@link #BACKSEAT}, the skier sat back on the tails for it. It costs as
	 * much as these shares of the speed, at the most: see {@link RiderState#shaken}. A hand still on the skis
	 * shakes the skier at least {@link #HELD_ON} as much as can be.
	 */
	private static final float CLEAN = 20, BACKSEAT = 25, HELD_ON = 0.5F, BACKSEAT_LEAST = 0.6F;
	static final double SKETCHY_COST = 0.2, BACKSEAT_COST = 0.3;
	/** A grab held for this many ticks counts for something. */
	static final int GRABBED = 6;

	/**
	 * The turning over that a skier has a tick on, who had {@code now} of it and asks for {@code asked}. More of
	 * it comes {@link #SPIN} at a time, and what there is too much of goes as it does when none is asked for.
	 * A skier set to turn {@code faster} than they would gets there as much faster, and so in the same time.
	 */
	static float spin(float now, float asked, float faster) {
		if (now * asked >= 0 && Math.abs(now) > Math.abs(asked)) {
			return asked + (now - asked) * SPIN_KEPT;
		}
		return Mth.approach(now, asked, SPIN * faster);
	}

	/**
	 * A skier who jumps meaning to turn over some way leaves the ground turning that way already, having had
	 * the ground to push against: by this much of what they ask for, if they were all the way down for the
	 * jump, and by as much less as they were less far down. The rest of it comes in the air, as it does. What
	 * they mean is {@link RiderState#readyWeight} and the rest, and one who has not said goes up as they stand.
	 */
	private static final float THROWN = 0.6F;

	/** Gives a skier who jumps the turning that they take off the ground with: see {@link #THROWN}. To be done before they are down no longer. */
	static void throwOver(RiderState state, boolean tucked) {
		float share = THROWN * (float) Mth.clamp(state.gather, 0, 1) * (tucked ? SPIN_TUCK : 1) * state.airRateScale;
		state.spin = thrown(state.spin, Mth.clamp(state.readyWeight, -1, 1) * SPIN_MOST * share);
		state.wheeling = thrown(state.wheeling, Mth.clamp(state.readySide, -1, 1) * SPIN_MOST * share);
		state.yawing = thrown(state.yawing, Mth.clamp(state.readyYaw, -1, 1) * YAW_MOST * share);
	}

	/** One who turns faster than that already, as they may who jump when the ground has just dropped away, is not slowed by it. */
	private static float thrown(float now, float given) {
		return Math.abs(given) > Math.abs(now) ? given : now;
	}

	/** How far round skis are taken to have been turned in the air that were turned {@code round}, in degrees: so many half turns. */
	static int spun(float round) {
		return 180 * (int) ((Math.abs(round) + SHORT) / 180) * (round < 0 ? -1 : 1);
	}

	/** Full turns about a body axis, allowing the same small shortfall that a landing can take. */
	static int flipped(float round) {
		return (int) ((Math.abs(round) + UPRIGHT) / 360) * (round < 0 ? -1 : 1);
	}

	/** Advances body rates and attitude for one airborne tick. Mouse motion stays about world up. */
	static void turnInAir(RiderState state, float mouseTurn, boolean tucked) {
		// Resolve world yaw onto the current body axes for trick counters, before applying that rotation.
		Vector3f worldUp = state.attitude.transformInverse(new Vector3f(0, 1, 0));
		state.flip -= mouseTurn * worldUp.x;
		state.wheel -= mouseTurn * worldUp.z;
		state.twist += mouseTurn * worldUp.y;
		Attitude.rotateWorld(state.attitude, mouseTurn);
		float faster = (tucked ? SPIN_TUCK : 1) * state.airRateScale;
		float limit = AIR_RATE / 20 * state.airRateScale;
		float scale = state.airRateScale;
		state.spin = Mth.clamp(spin(state.spin, Mth.clamp(state.weight, -1, 1) * SPIN_MOST * faster, scale), -limit, limit);
		state.wheeling = Mth.clamp(spin(state.wheeling, Mth.clamp(state.side, -1, 1) * SPIN_MOST * faster, scale), -limit, limit);
		state.yawing = Mth.clamp(spin(state.yawing, Mth.clamp(state.yaw, -1, 1) * YAW_MOST * faster, scale), -limit, limit);
		Attitude.rotateBody(state.attitude, state.spin, state.wheeling, state.yawing);
		state.flip += state.spin;
		state.wheel += state.wheeling;
		state.twist += state.yawing;
		state.levelYaw += state.yawing;
		float leant = Attitude.tilt(state.attitude);
		if (leant > Math.abs(state.askew)) {
			Vector3f up = state.attitude.transform(new Vector3f(0, 1, 0));
			float heading = state.heading * Mth.DEG_TO_RAD;
			float ahead = -up.x * Mth.sin(heading) + up.z * Mth.cos(heading);
			float across = -up.x * Mth.cos(heading) - up.z * Mth.sin(heading);
			boolean forwards = leant > 90 ? state.askew > 0 : ahead > Math.abs(across);
			state.askew = forwards ? leant : -leant;
		}
	}

	/** Records the landed trick from body-axis travel, and the landing from the actual body's up direction. */
	static void land(RiderState state) {
		land(state, 0, 0);
	}

	/** As {@link #land(RiderState)}, of a skier who comes down going so fast each way, which says whether they sat back for it. */
	static void land(RiderState state, double vx, double vz) {
		land(state, state.attitude, vx, vz);
	}

	/** As {@link #land(RiderState, double, double)}, with the skier stood as given to what they come down on, as if it were level. */
	static void land(RiderState state, Quaternionfc attitude, double vx, double vz) {
		float tilt = Attitude.tilt(attitude);
		state.crashed = tilt > UPRIGHT;
		boolean holding = state.grab != null;
		letGo(state);
		if (!state.crashed) {
			state.landed = flipped(state.flip);
			state.rolled = flipped(state.wheel);
			state.spun = spun(state.twist);
			state.corked = Math.abs(state.askew) < CORKED ? 0 : state.askew > 0 ? 1 : -1;
			state.rode = state.gear.across ? state.chest : 0;
			state.grabbed = state.best;
			state.landing = landing(attitude, vx, vz, holding);
			if (state.landing != RiderState.Landing.CLEAN) {
				float shaken = Math.max(Mth.clamp((tilt - CLEAN) / (UPRIGHT - CLEAN), 0, 1), holding ? HELD_ON : 0);
				if (state.landing == RiderState.Landing.BACKSEAT) {
					shaken = Math.max(shaken, BACKSEAT_LEAST);
				}
				// Thrown the way they are over already: to the right if the head is to the right.
				state.shaken = Attitude.lean(attitude, new Vector3f()).x < 0 ? -shaken : shaken;
			}
		}
		state.flown = state.aloft;
		state.best = null;
		state.bestTicks = 0;
		state.flip = state.wheel = state.twist = 0;
		state.spin = state.wheeling = state.yawing = 0;
	}

	/** How skis that are down on themselves came down: see {@link #CLEAN}. */
	static RiderState.Landing landing(Quaternionfc attitude, double vx, double vz, boolean holding) {
		Vector3f up = attitude.transform(new Vector3f(0, 1, 0));
		double speed = Math.sqrt(vx * vx + vz * vz);
		if (speed > 1.0E-3 && (up.x * vx + up.z * vz) / speed < -Mth.sin(BACKSEAT * Mth.DEG_TO_RAD)) {
			return RiderState.Landing.BACKSEAT;
		}
		return holding || Attitude.tilt(attitude) > CLEAN ? RiderState.Landing.SKETCHY : RiderState.Landing.CLEAN;
	}

	/**
	 * A skier in the air who {@code holds} the key for it has hold of their skis, by the grab that the keys that
	 * walk say as it is begun: see {@link Grab#of(Gear, double, double)}. Let go, it counts if it was held
	 * for {@link #GRABBED} ticks, and the one of a flight that was held the longest is the one that is told of.
	 */
	static void hold(RiderState state, Gear gear, boolean holds, double forward, double left) {
		if (!state.airborne) {
			state.grab = null;
			state.grabTicks = 0;
			state.best = null;
			state.bestTicks = 0;
			return;
		}
		if (!holds || state.grab != null && state.grab.gear != gear) {
			letGo(state);
		}
		if (holds) {
			if (state.grab == null) {
				state.grab = Grab.of(gear, forward, left);
			}
			state.grabTicks++;
		}
	}

	private static void letGo(RiderState state) {
		if (state.grab != null && state.grabTicks >= GRABBED && state.grabTicks > state.bestTicks) {
			state.best = state.grab;
			state.bestTicks = state.grabTicks;
		}
		state.grab = null;
		state.grabTicks = 0;
	}

	private Tricks() {
	}
}
