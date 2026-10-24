package dev.ski.rider;

import java.util.List;

import dev.ski.terrain.Terrain;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * How a skier moves, in place of walking.
 *
 * <p>The skier is a point sliding on the smoothed ground of {@link Terrain}: gravity pulls it down the
 * slope, the edges of the skis keep it from slipping sideways, and where the ground falls away faster than
 * the skier can fall, it flies. The player entity is made to follow as best it can over the blocks, which
 * it climbs and drops down a step at a time; the eye is shown where the point is.
 *
 * <p>Speeds are in blocks per tick, and so accelerations are in blocks per tick per tick.
 */
public final class Physics {
	/** Gravity on a skier in the air. Vanilla's is 0.08, with a drag on falling that this does not have. */
	public static final double GRAVITY = 0.065;
	/** Gravity as it pulls a skier down a slope: less, or the hills of this world would be too quick. */
	public static final double SLIDE = 0.05;

	/**
	 * Drag on snow, as the share of speed lost per tick at a speed of one, standing and in a tuck. That share
	 * grows as the square of the speed, which is more than air does: so it is a wall to the speed that a long
	 * slope gets to, and next to nothing to what is left of it on the run-out, where skis are to go on and on.
	 * Friction, and how other ground compares, is in {@link Terrain.Surface}.
	 */
	// With cubic drag, one eighth of the standing drag gives twice its terminal downhill speed.
	public static final double DRAG = 0.007, DRAG_TUCK = DRAG / 8;
	/** In the air there is the drag and nothing else. */
	private static final double AIR_DRAG = 0.004;
	/**
	 * A skier flying fast is held up by the air: the share of the speed downward that is taken off each tick,
	 * at a speed forward of one, and the most that it gets to. Not at once: for the first {@link #FREE} ticks of
	 * coming down there is nothing to it, which is the fall that is felt in the stomach, and it grows to all it
	 * is over the {@link #CATCHING} after that. So a drop of some eight blocks is a fall all the way, and one off
	 * a mountain goes on getting faster, to some one and a half blocks a tick, before it is a glide.
	 */
	private static final double LIFT = 0.035, LIFT_MOST = 0.04;
	static final int FREE = 16, CATCHING = 20;
	/**
	 * Down a slope too gentle to keep the speed up, this much of the slowing is let off, on a slope of
	 * {@link #GENTLE} or more. Not what snow does, but it keeps what a mountain gave for the run below it.
	 */
	private static final double EASE = 0.6, GENTLE = 0.004;
	/**
	 * What the air took on the way down a hill is not there to go up the next one with, and a skier who came
	 * down sixty blocks would be standing still ten blocks up the other side. So the height that was come down
	 * is kept count of, and going up again the slope holds back by no more than would bring the skier to rest
	 * at {@link #KEPT} of it, though never by less than {@link #RELIEF} of what it should. Not what a hill
	 * does, but nobody gets higher than they were for it. At {@link #SPENT} or slower nothing is owed.
	 */
	private static final double KEPT = 0.8, RELIEF = 0.5, SPENT = 0.25;
	/**
	 * The drag is there for the game's sake: a hill goes on making a skier faster for longer than this lets it,
	 * and that would be faster than is any good to play. So what a hill cannot give as speed it gives to be
	 * kept. Of what the slope gave in a tick and the snow took in the same one, this share is put by, as
	 * energy: half the square of a speed, as that speed is along the slope and not as it shows on the map.
	 *
	 * <p>What the snow and the hills take of the skier's speed after that is paid for out of it for as long as
	 * it lasts, and they go on as fast as they were: friction and drag, what a clean turn costs, and a hill to
	 * go up. So a long way down
	 * is good for a long way on from the foot of it, as it would be for one who had come down as fast as all
	 * that. It is never speed that was not there before, and nothing is put by that a hill did not give, so
	 * nobody gets higher than they were for it either.
	 *
	 * <p>What a skier does to go slower it does not pay for, or they could not: a turn that slides, and
	 * braking, and for as long as they brake it pays for nothing else either, and nothing is put by. Nor does
	 * it pay for ground that skis do not slide on, nor for what water takes, which is what there is to bring a
	 * skier down into it. Those take as much of what is kept as they do of what the
	 * skier has. Neither is there ever more of it than {@link #STORE_MOST}, nor more than would have a skier
	 * going {@link #OVER} times as fast as they are, which is for what stops them all at once: a landing, or
	 * something run into.
	 */
	public static final double SAVED = 0.6, STORE_MOST = 4, OVER = 2;

	/**
	 * Skis go the way they point for as long as their edges hold, and edges hold only so hard: {@link #GRIP} is
	 * the most that they take off the speed sideways in a tick, on snow that is level. So there is a tightest
	 * turn to every speed, and the faster the wider. A skier who turns their skis faster than that goes on much
	 * as they were going, with the skis slid on sideways: and that slows them as a clean turn does not, since
	 * it is across the skis that the edges push, which is across the way the skier goes only while the two are
	 * the same way. With the skis right across there is no turning in it at all, and all of it is stopping.
	 *
	 * <p>Slipping faster than {@link Gear#loose} times what the edges hold, they let go, and take off only
	 * {@link #DRIFT} of it until the slip is no more than that. So skis that have been thrown out slide for a
	 * good while, and are had back by pointing them the way the skier goes, or by going slower. Braking sets
	 * them as hard as they go, which with the skis across is how to stop.
	 */
	static final double GRIP = 0.1;
	private static final double DRIFT = 0.55;
	/**
	 * A board is stopped by being put across the way it goes, on the edge that the heels are over, with the
	 * rider's chest to where they are going: it is swung there this many degrees in a tick for as long as they
	 * hold back, and back to where they look when they let go. So a touch puts it a part of the way, and takes
	 * a little off the speed. It is not turned by its edge then as one that is ridden is. The edge scrapes, and
	 * what scrapes holds back against the way that is gone and not against the way the board points: by all
	 * that the edge holds with the board right across, and by the less the less of it there is across. Going
	 * slower than {@link #STILL} there is no way gone to put it across, and it is put across the hill, if that
	 * is steeper than {@link #FLAT}: where it stands, as skis do, for as long as it is held there.
	 */
	static final float SWING = 15;
	private static final double STILL = 0.03, FLAT = 0.02;
	/**
	 * A tick is a long time in a turn, and what the skis are turned by in one is across them all at once, where
	 * on snow it never would be. So of what that takes out of the speed this much is put back, and what is not
	 * is what a clean turn costs.
	 */
	static final double CARVE = 0.9;

	/** Below this speed a sidestep can be taken. What a push adds each tick is {@link Gear#shove}. */
	private static final double PUSH_SPEED = 0.2;
	/** Below this speed a push also holds against the slope, so that hills can be climbed. */
	private static final double CLIMB_SPEED = 0.1;
	/**
	 * A snowplough, which is the first way to slow down that a skier learns and the least of them: the speed
	 * that it takes off in a tick on level snow, and the share of the speed that it takes on top of that. It
	 * holds back only so hard, whatever the hill does. So on a slope that pulls no harder than it holds the
	 * skier comes to a stand, and on a steeper one they go on gathering speed in it, only more slowly than they
	 * would, up to a speed that is the greater the steeper it is. To stop there, the skis are to be put
	 * across the way they go.
	 */
	static final double BRAKE = 0.009, BRAKE_SHARE = 0.008;
	private static final double SIDESTEP = 0.06;
	/** The speed from which the skier tucks when pushing on. */
	private static final double TUCK_SPEED = 0.25;
	/**
	 * Where the poles go on working at speed, which is on ice, they do it up to this speed: any faster and the
	 * ground has gone by before a pole in it can be pushed on, and the skier tucks. Having tucked, they take
	 * the poles up again only when this much slower.
	 */
	static final double POLE_SPEED = 0.75;
	private static final double POLE_SLACK = 0.05;

	/**
	 * Water and lava hold up skis that go at least this fast over them, and no others: the skier planes, as a
	 * stone does that is skimmed, for as long as they have the speed for it, and the water takes that all the
	 * while. Any slower and it is not ground to them, and they are in it. So a lake is crossed by one who came
	 * to it fast enough for all of the way over, and by nobody else. Not what water does for skis as narrow as
	 * these, but it is what a hill over a lake is for.
	 */
	public static final double SKIM = 0.35;
	/**
	 * Water gives where snow does not, and takes the skis in: of the speed that a skier comes down on it with,
	 * this share is lost for each block per tick that goes into it over {@link #SPLASH}, and no more than
	 * {@link #PLUNGE} of it all. One who drops on to it from high up is left with too little to stay on it.
	 */
	private static final double SPLASH = 0.5, SPLASHED = 0.4, PLUNGE = 0.5;

	/**
	 * Degrees per tick that a skier can turn their skis: on the ground, and in the air, where there is no snow
	 * to turn them against and they can be spun right round. On the ground that is not to say that the skier
	 * goes round with them: it is the edges that say so.
	 */
	private static final float TURN = 25, TURN_AIR = 24;
	/** How much of the way to where the player looks the skis turn in a tick, on the ground and in the air. */
	private static final float FOLLOW = 0.35F, FOLLOW_AIR = 0.5F;

	/**
	 * A board has two ends, and whichever of them is nearer to where it goes when it comes down is its nose from
	 * there on: one that comes down pointing further than a right angle from that, by more than an angle of
	 * this sine, is turned about, and is ridden with the chest to the other side. That much more, for a board
	 * that was only across its way not to be. On the ground none is turned about, however it goes.
	 */
	static final double TAIL_FIRST = 0.26;
	/**
	 * Its rider was looking at what is now the tail, and looks round to where they go as a head is turned,
	 * slowly at first and at the last: in a tick for each so many degrees that there are of it, and in no fewer
	 * ticks than {@link #LOOK_LEAST} nor more than {@link #LOOK_MOST}.
	 */
	private static final float LOOK = 18;
	private static final int LOOK_LEAST = 4, LOOK_MOST = 12;

	/** Whether a board that goes as given points the wrong way for it: see {@link #TAIL_FIRST}. */
	static boolean tailFirst(RiderState state, double vx, double vz) {
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double going = Math.sqrt(vx * vx + vz * vz);
		return going >= STILL && -vx * Mth.sin(yaw) + vz * Mth.cos(yaw) < -TAIL_FIRST * going;
	}

	/**
	 * How far a rider has to turn their eyes to look along a board that is turned about under them, in degrees
	 * to the right. They turn them by way of their chest, as a head is turned: but for one who was looking
	 * round behind their back already, by more than a right angle, for whom it is the shorter way on.
	 *
	 * @param looked how far to the right of where the board pointed they looked
	 * @param chest  which side of that their chest was to, as {@link RiderState#chest} has it
	 */
	static float lookRound(float looked, int chest) {
		looked = Mth.wrapDegrees(looked);
		return looked * chest < -90 ? Mth.wrapDegrees(180 - looked) : 180 * chest - looked;
	}

	/** How much of a look round of so many degrees is done when it has been so many ticks on the way. */
	static float looked(float whole, int ticks) {
		float done = Mth.clamp(ticks / (float) Mth.clamp(Mth.ceil(Math.abs(whole) / LOOK), LOOK_LEAST, LOOK_MOST), 0, 1);
		return whole * done * done * (3 - 2 * done);
	}

	/** How far a skier turns their skis in a tick that point {@code off} degrees from where they look: towards it if positive. */
	static float turn(float off, boolean airborne) {
		float limit = airborne ? TURN_AIR : TURN;
		return Mth.clamp(Mth.wrapDegrees(off) * (airborne ? FOLLOW_AIR : FOLLOW), -limit, limit);
	}

	/**
	 * How far a board that is held back is swung in a tick, to be across the way it goes or the hill it stands
	 * on: see {@link #SWING}. How far across is by how hard it is held back, which the sticks of a radio say,
	 * and it is to the side that has the rider's chest to where they go, whichever way about they ride it.
	 */
	static float swing(RiderState state, double vx, double vz) {
		double wayX = vx, wayZ = vz;
		if (vx * vx + vz * vz < STILL * STILL) {
			wayX = -state.gradX;
			wayZ = -state.gradZ;
			if (!state.contact || wayX * wayX + wayZ * wayZ < FLAT * FLAT) {
				return 0;
			}
		}
		float way = (float) Math.atan2(-wayX, wayZ) * Mth.RAD_TO_DEG;
		return Mth.clamp(Mth.wrapDegrees(way - 90 * state.chest * Mth.clamp(state.plough, 0, 1) - state.heading), -SWING, SWING);
	}

	/**
	 * The speed that the edge of a board takes off in a tick, which is put so far across the way it goes to
	 * stop: see {@link #SWING}.
	 *
	 * @param along  the speed the way the board points
	 * @param across the speed across it
	 * @param grip   the most that its edge holds in a tick, on what it is on
	 */
	static double scrape(double along, double across, double grip) {
		double going = Math.sqrt(along * along + across * across);
		return going > 0 ? Math.min(going, grip * Math.abs(across) / going) : 0;
	}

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

	/** The share of the speed downward that the air takes off a skier who has been coming down for {@code falling} ticks, going {@code forward}: see {@link #LIFT}. */
	static double lift(int falling, double forward) {
		return Mth.clamp((falling - FREE) / (double) CATCHING, 0, 1) * Math.min(LIFT_MOST, LIFT * forward);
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

	/**
	 * A skier who ran into something, or is in the air having flown off a wall: on to a wall there, if there is one.
	 * In the air it is come down on, and on the ground it is gone on up, if it turns up from the ground smoothly
	 * enough. Going as fast as they did before running into it.
	 *
	 * @param height how high the skier is now, which in the air is not where the entity is
	 */
	private static boolean wall(Player player, RiderState state, Gear gear, double vx, double vz, double height) {
		double going = Math.sqrt(vx * vx + vz * vz);
		if (state.airborne) {
			Vector3f up = state.attitude.transform(new Vector3f(0, 1, 0));
			Vector3d skis = new Vector3d(player.getX() - up.x * 0.9, height + 0.9 - up.y * 0.9, player.getZ() - up.z * 0.9);
			Vector3d facing = state.wallLeft ? new Vector3d(state.leftNormal) : going < 1.0E-3 ? null : new Vector3d(-vx / going, 0.5, -vz / going).normalize();
			return facing != null && Wall.land(player, state, skis, new Vector3d(vx, state.climb, vz), facing, gear);
		}
		if (!state.contact || going < 0.15) {
			return false;
		}
		Vector3d slope = new Vector3d(-state.gradX, 1, -state.gradZ).normalize();
		Vector3d skis = new Vector3d(player.getX() + vx / going * 0.3, state.height + 0.3, player.getZ() + vz / going * 0.3);
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		return Wall.enter(player, state, skis, slope, new Vector3d(-vx / going, 0.5, -vz / going).normalize(), new Vector3d(vx, state.climb, vz),
				new Vector3d(headX, state.gradX * headX + state.gradZ * headZ, headZ));
	}

	/** How far the legs reach: that far off the ground the skis still hold. */
	static final double LEGS = 0.25;
	/** Up to this far above the smoothed ground the entity is kept on the blocks, which stick out of it. */
	private static final double HUG = 0.9;
	/** How far down the entity is put back on the ground when it runs off a step. */
	private static final double SNAP = 1.3;
	/** The entity is moved no further than this at a time, so as not to miss the steps. */
	private static final double STRIDE = 0.45;
	/** An upward speed given from outside is a blow if it is more than this. */
	private static final double KICK = 0.2;
	/**
	 * A jump is made off legs that were bent for it: down for as long as the key is held, which takes
	 * {@link #GATHER} ticks to get all the way, and up when it is let go, at a speed between these two by how
	 * far down that was. It is added to what the ground gives, and so is worth the most at the lip of a kicker.
	 */
	static final double JUMP = 0.35, JUMP_MOST = 0.5;
	static final int GATHER = 8;
	/** For this many ticks after the ground has dropped away a jump can still be made off it. */
	private static final int LATE = 4;

	private Physics() {
	}

	/** One whose board was turned about under them looks round to where it goes, and it waits for them there. */
	static void lookOn(Player player, RiderState state) {
		if (state.lookRound != 0) {
			float left = state.lookWhole - looked(state.lookWhole, ++state.lookTicks), look = state.lookRound - left;
			state.lookRound = left;
			player.setYRot(player.getYRot() + look);
			player.yHeadRot += look;
			state.looked(player, look);
		}
	}

	/**
	 * Moves a player for a tick, if they are skiing and theirs is the client that moves them.
	 *
	 * @param input   what the player asks for: x to the left, z forward
	 * @param jumping whether the jump key is held: a jump is made on letting go of it
	 * @return whether the player was moved, and so is not to walk
	 */
	public static boolean travel(Player player, Vec3 input, boolean jumping) {
		if (!moves(player)) {
			return false;
		}
		move(player, RiderState.of(player), input, jumping);
		return true;
	}

	/** Whether a player is moved by this and not by walking: they are skiing, and theirs is the client that moves them. */
	public static boolean moves(Player player) {
		return RiderState.of(player).skiing && player.isLocalPlayer() && RiderState.able(player);
	}

	public static void move(Player player, RiderState state, Vec3 input, boolean jumping) {
		Level level = player.level();
		Vec3 velocity = player.getDeltaMovement();
		double vx = velocity.x, vz = velocity.z;
		// As fast as they go into the tick, they are held up on water for all of it, or for none.
		Gear gear = state.wear(player);
		state.floats = vx * vx + vz * vz >= gear.skim * gear.skim;

		if (!state.running) {
			state.heading = player.getYRot();
			state.airborne = !player.onGround();
			state.contact = false;
			state.height = player.getY();
			state.ground = Double.NaN;
			state.climb = state.airborne ? velocity.y : 0;
			state.sentClimb = velocity.y;
			state.gradX = state.gradZ = 0;
			state.from = state.low = state.height;
			state.surface = Terrain.Surface.SNOW;
			state.flip = state.spin = 0;
			state.wheel = state.wheeling = 0;
			state.twist = state.yawing = 0;
			state.levelYaw = 0;
			state.attitude.set(Attitude.upright(state.heading));
			state.chest = 1;
			state.lookRound = 0;
			state.askew = 0;
			state.gather = 0;
			state.aloft = 0;
			state.falling = 0;
			state.grab = state.best = null;
			state.grabTicks = state.bestTicks = 0;
			state.sprung = state.airborne;
			state.store = 0;
			state.drifting = false;
			state.wall = state.wallLeft = false;
		}
		state.ran = true;
		if (state.wall) {
			Wall.ride(player, state, input, jumping, gear);
			player.walkAnimation.update(0, 0.4F);
			return;
		}
		if (player.onGround()) {
			state.surface = Terrain.surface(player);
		}

		// Whatever the game did to the vertical speed since the last tick came from outside: a blow, a bounce.
		double kick = velocity.y - state.sentClimb;
		if (state.airborne) {
			state.climb += kick;
			state.aloft++;
		} else {
			if (kick > KICK) {
				state.climb += kick;
				state.contact = false;
				state.airborne = true;
			}
			state.aloft = 0;
			state.sprung = false;
		}

		// The jump. Having only just left the ground is not too late for it, but there is one to a flight.
		boolean springy = !state.airborne || state.aloft <= LATE && !state.sprung;
		if (jumping && springy) {
			if (!state.airborne) {
				state.gather = Math.min(1, state.gather + 1.0 / GATHER);
			}
		} else {
			if (state.gather > 0 && springy && !state.eased) {
				state.climb += Mth.lerp(state.gather, JUMP, JUMP_MOST);
				throwOver(state, player.isShiftKeyDown());
				state.contact = false;
				state.airborne = true;
				state.sprung = true;
			}
			state.gather = 0;
		}

		// A hand to the skis, in the air, which draws the skier up as a tuck does.
		hold(state, gear, state.grabbing, input.z, input.x);
		boolean tucked = player.isShiftKeyDown() || state.grab != null;

		// The skis turn towards where the player looks, as fast as the skier can turn them. They were slipping
		// sideways this fast before that. A board that is held back is put across instead, wherever its rider looks.
		boolean forward = input.z > 1.0E-3, back = input.z < -1.0E-3, stopping = gear.across && back && !state.airborne;
		double speed = Math.sqrt(vx * vx + vz * vz);
		float was = state.heading * Mth.DEG_TO_RAD;
		double carried = Math.abs(vx * Mth.cos(was) + vz * Mth.sin(was));
		lookOn(player, state);
		float turn = stopping ? swing(state, vx, vz) : turn(player.getYRot() + state.lookRound - state.heading, state.airborne);
		state.heading += turn;
		state.turn = turn;
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		double rightX = -headZ, rightZ = headX;

		// All three sticks rotate about the current body axes. Mouse turning keeps its world-up axis.
		if (state.airborne) {
			turnInAir(state, turn, tucked);
		} else {
			state.flip = state.wheel = state.twist = 0;
			state.spin = state.wheeling = state.yawing = 0;
			Attitude.rotateWorld(state.attitude, turn);
			state.attitude.slerp(Attitude.upright(state.heading), 0.4F).normalize();
			state.levelYaw = Mth.wrapDegrees(state.levelYaw) * 0.6F;
			state.askew = 0;
		}

		Terrain.Surface surface = state.surface;
		boolean poled = state.poling;
		state.poling = false;
		state.braking = false;
		state.skid = state.held = state.slide = 0;
		state.tucking = player.isShiftKeyDown();
		if (state.airborne) {
			vx *= 1 - AIR_DRAG;
			vz *= 1 - AIR_DRAG;
			state.drifting = false;
		} else {
			double along = vx * headX + vz * headZ, across = vx * rightX + vz * rightZ;
			double turned = across, came = speed;
			double pull = 0, pullX = 0, pullZ = 0;
			if (state.contact) {
				double slide = SLIDE, rising = state.gradX * vx + state.gradZ * vz;
				if (speed <= SPENT || state.height >= state.from) {
					state.from = state.low = state.height;
				} else {
					state.low = Math.min(state.low, state.height);
					double left = state.low + KEPT * (state.from - state.low) - state.height;
					if (rising > 0 && left > 0) {
						slide = Mth.clamp((speed * speed + rising * rising) / (2 * left), RELIEF * SLIDE, SLIDE);
					}
				}
				// Down the slope, by as much of gravity as lies along it.
				double steep = 1 + state.gradX * state.gradX + state.gradZ * state.gradZ;
				pullX = -slide * state.gradX / steep;
				pullZ = -slide * state.gradZ / steep;
				pull = pullX * headX + pullZ * headZ;
				along += pull;
				across += pullX * rightX + pullZ * rightZ;
			}
			// As fast as the hill alone has left them.
			double pulled = Math.sqrt(along * along + across * across);

			// The edges: skis go the way they point, for as much as the snow holds them to it, and it holds the
			// less the steeper it is, as there is the less of the skier's weight on it.
			double weight = 1 / Math.sqrt(1 + state.gradX * state.gradX + state.gradZ * state.gradZ);
			double slipping = Math.abs(across), grip = GRIP * surface.grip * weight;
			state.skid = slipping;
			state.drifting |= slipping > gear.loose * grip;
			double holds = state.drifting && !back ? DRIFT * grip : grip;
			state.drifting &= slipping > holds;
			double took = Math.min(slipping, holds), carved = 0;
			if (stopping) {
				// Put across to stop, the edge scrapes: see SWING.
				double going = Math.sqrt(along * along + across * across), off = scrape(along, across, grip);
				took = going > 0 ? off * slipping / going : 0;
				along -= going > 0 ? off * along / going : 0;
				state.braking = going > 0.05;
			}
			// What the hill put across the skis the skier stands to as they stand on a hill, and leans against the rest.
			state.held = across - turned - Math.copySign(took, across);
			across -= Math.copySign(took, across);
			state.slide = across;
			if (!back) {
				// What the turn of this tick put across the skis, and the edges took off again, went to turn the skier.
				double fresh = Math.min(took, Math.abs(turned)) * Math.max(0, Math.abs(turned) - carried);
				along = Math.copySign(Math.sqrt(along * along + CARVE * fresh), along);
				carved = took < slipping ? 0 : (1 - CARVE) * fresh;
			}

			if (forward) {
				// A stroke of the poles takes the arms that a tuck folds away, and hands with a pole in them.
				int poles = state.tucking || !gear.poles ? 0 : (RiderState.pole(player, InteractionHand.MAIN_HAND) ? 1 : 0) + (RiderState.pole(player, InteractionHand.OFF_HAND) ? 1 : 0);
				boolean strokes = surface.stroke > 0 && poles > 0 && along < (poled ? POLE_SPEED : POLE_SPEED - POLE_SLACK);
				// With poles, or with a foot out of its binding: as fast as that gets anybody, and no faster.
				double most = surface.push * gear.push;
				if (most > 0 && along < most) {
					along = Math.min(most, along + gear.shove + (gear.climbs && along < CLIMB_SPEED ? Math.max(0, -pull) * Math.min(1, surface.grip) : 0));
					state.poling = gear.poles && !state.tucking;
				}
				if (strokes) {
					// Pushed on for as long as the poles are in the ground, which is the less of a tick the faster it goes by.
					along += surface.stroke * state.planted * poles / 2;
					state.poling = true;
				} else {
					// On water a skier stands back to keep the tips of their skis up, and tucks only if they say so.
					if (!state.radioControlled && !surface.fluid()) state.tucking |= along > TUCK_SPEED;
				}
			} else if (back && !gear.across) {
				// A snowplough: it holds back as hard as there is for it to bite on, and has the hill to hold back with that.
				double fast = Math.abs(along), bite = Math.min(1, surface.grip) * weight;
				state.braking = fast > 0.05;
				along -= Math.copySign(Math.min(fast, (BRAKE + BRAKE_SHARE * fast) * bite * Mth.clamp(state.plough, 0, 1)), along);
			}
			if (gear.sidesteps && Math.abs(input.x) > 1.0E-3 && Math.abs(along) < PUSH_SPEED && Math.abs(across) < SIDESTEP) {
				across = -Math.signum(input.x) * SIDESTEP;
			}

			vx = headX * along + rightX * across;
			vz = headZ * along + rightZ * across;
			speed = Math.sqrt(vx * vx + vz * vz);
			if (speed > 0) {
				double slowed = Math.max(0, speed - surface.friction);
				slowed -= (state.tucking ? gear.tuck : DRAG) * gear.drag(surface) * slowed * slowed * slowed;
				double fall = (pullX * vx + pullZ * vz) / speed, lost = speed - slowed;
				if (fall > 0 && lost > fall) {
					slowed = speed - fall - (lost - fall) * (1 - EASE * Math.min(1, fall / GENTLE));
				}
				// What is kept of that; and what is had back of what was kept, for what the hill and the snow have
				// taken in this tick, though never so much as to leave the skier faster than they came into it.
				double tilt = (state.gradX * vx + state.gradZ * vz) / speed, worth = 1 + tilt * tilt;
				if (fall > 0 && !back) {
					state.store = Math.min(STORE_MOST, state.store + SAVED * worth * speed * Math.min(fall, speed - slowed));
				}
				double owed = surface.skiable() && !surface.fluid() && !back ? Math.min(Math.max(0, came * came - pulled * pulled) + carved + speed * speed - slowed * slowed, came * came - slowed * slowed) : 0;
				if (owed > 0 && state.store > 0) {
					double paid = Math.min(state.store, worth * owed / 2);
					state.store -= paid;
					slowed = Math.sqrt(slowed * slowed + 2 * paid / worth);
				}
				// Whatever else has slowed them takes as much of what is kept as it has of what they had.
				if (slowed < came) {
					state.store *= slowed * slowed / (came * came);
				}
				vx *= slowed / speed;
				vz *= slowed / speed;
			}
		}

		// Off the ground the skier falls, whether flying or only light on their legs.
		double height = state.height;
		if (!state.contact) {
			state.climb -= GRAVITY;
			if (state.airborne && state.climb < 0) {
				state.climb *= 1 - lift(state.falling++, Math.sqrt(vx * vx + vz * vz));
			}
			height += state.climb;
		}
		if (!state.airborne || state.climb >= 0) {
			state.falling = 0;
		}

		// Move the entity: over the blocks while the skier is near the ground, and with the skier when not.
		boolean hug = !state.airborne || !Double.isNaN(state.ground) && state.height - state.ground < HUG;
		double fromX = player.getX(), fromZ = player.getZ();
		int strides = Math.max(1, Mth.ceil(Math.sqrt(vx * vx + vz * vz) / STRIDE));
		boolean blocked = false;
		for (int i = 0; i < strides; i++) {
			double target = Mth.lerp((i + 1.0) / strides, state.height, height);
			if (hug) {
				player.move(MoverType.SELF, new Vec3(vx / strides, -0.1, vz / strides));
				// Not by whether the entity says it is on the ground: having walked off a step it still does.
				Vec3 fall = Entity.collideBoundingBox(player, new Vec3(0, -SNAP, 0), player.getBoundingBox(), level, List.of());
				if (fall.y <= -SNAP + 1.0E-4) {
					// Nothing underneath to be put down on, so the entity stays with the skier.
					player.move(MoverType.SELF, new Vec3(0, target - player.getY(), 0));
				} else if (fall.y < -1.0E-4) {
					player.move(MoverType.SELF, new Vec3(0, fall.y - 0.02, 0));
				}
			} else {
				double toX = player.getX() + vx / strides, toZ = player.getZ() + vz / strides;
				player.move(MoverType.SELF, new Vec3(vx / strides, target - player.getY(), vz / strides));
				if (player.horizontalCollision && state.climb <= 0) {
					// Caught the lip of something on the way down. Legs can take that, as they take a step on the
					// ground: so the entity is moved as if it stood on some, and steps up if it is not too high.
					player.setOnGround(true);
					player.move(MoverType.SELF, new Vec3(toX - player.getX(), 0, toZ - player.getZ()));
					if (!player.horizontalCollision) {
						height = Math.max(height, player.getY());
						hug = true;
					}
				}
				if (player.verticalCollision && !player.verticalCollisionBelow && state.climb > 0) {
					// A ceiling.
					state.climb = 0;
					height = player.getY();
				}
			}
			blocked |= player.horizontalCollision;
		}
		// Come down on a wall, or run into one that can be ridden up.
		if (state.walls && (blocked || state.airborne && state.wallLeft) && wall(player, state, gear, vx, vz, height)) {
			player.walkAnimation.update(0, 0.4F);
			return;
		}
		if (blocked) {
			// Ran into something: what is left of the speed is what the entity managed to move.
			double movedX = player.getX() - fromX, movedZ = player.getZ() - fromZ;
			double lost = Math.sqrt((vx - movedX) * (vx - movedX) + (vz - movedZ) * (vz - movedZ));
			state.impact = (float) Math.max(state.impact, lost * 0.6);
			vx = movedX;
			vz = movedZ;
		}

		// The ground where the skier has got to.
		double x = player.getX(), y = player.getY(), z = player.getZ();
		double oldX = state.gradX, oldZ = state.gradZ;
		Terrain.Fit fit = Terrain.fit(level, x, y, z, state.floats);
		double ground;
		if (fit.valid()) {
			// A skier on the ground takes a moment to feel a change of slope; one coming down meets it as it is.
			double share = state.contact ? 0.5 : 1;
			state.gradX += (fit.gradX() - state.gradX) * share;
			state.gradZ += (fit.gradZ() - state.gradZ) * share;
			ground = fit.height();
		} else if (player.onGround()) {
			// Nothing to fit a plane to, as on top of a pillar: the block stood on has to do.
			state.gradX *= 0.5;
			state.gradZ *= 0.5;
			ground = y;
		} else {
			state.gradX *= 0.5;
			state.gradZ *= 0.5;
			ground = Double.NaN;
		}
		double gradX = state.gradX, gradZ = state.gradZ;
		double follow = gradX * vx + gradZ * vz;

		if (state.contact) {
			double fallen = state.height + state.climb - GRAVITY;
			if (Double.isNaN(ground) || fallen > ground + 0.01) {
				// The ground drops away faster than the skier falls.
				state.contact = false;
				state.climb -= GRAVITY;
				height = fallen;
				state.airborne = Double.isNaN(ground) || height - ground >= LEGS;
			} else {
				// Following the ground. Speed along the path is kept where the slope changes, so the part of
				// it that shows on the map grows as the ground flattens out and shrinks as it steepens.
				speed = Math.sqrt(vx * vx + vz * vz);
				if (speed > 1.0E-4) {
					double before = (oldX * vx + oldZ * vz) / speed, after = follow / speed;
					double scale = Mth.clamp(Math.sqrt((1 + before * before) / (1 + after * after)), 0.8, 1.25);
					vx *= scale;
					vz *= scale;
					follow *= scale;
				}
				height = ground;
				state.climb = follow;
			}
		} else if (!Double.isNaN(ground) && height <= ground) {
			// Coming down on it. The ground takes the speed that goes into it, and leaves the rest.
			double steep = Math.sqrt(1 + gradX * gradX + gradZ * gradZ);
			double into = (follow - state.climb) / steep;
			if (into > 0) {
				vx -= into * gradX / steep;
				vz -= into * gradZ / steep;
				if (state.airborne) {
					state.impact = (float) Math.max(state.impact, into);
					// What they have come down on, which the entity is on already if it is on anything.
					if (player.onGround()) {
						state.surface = Terrain.surface(player);
					}
					if (state.surface.fluid()) {
						// Water takes more of it than legs do, and the more the harder it is hit: see SPLASH.
						double kept = 1 - Mth.clamp((into - SPLASH) * SPLASHED, 0, PLUNGE);
						vx *= kept;
						vz *= kept;
					} else if (into > 0.4) {
						// A hard landing costs speed: some, as legs take most of it.
						double kept = 1 - Math.min(0.12, (into - 0.4) * 0.2);
						vx *= kept;
						vz *= kept;
					}
				}
			}
			if (state.airborne) {
				land(state, vx, vz);
				if (state.landing != null && state.landing != RiderState.Landing.CLEAN) {
					// Not clean: the skier rocks on the skis to keep them, and what that takes is speed.
					double kept = 1 - (state.landing == RiderState.Landing.BACKSEAT ? BACKSEAT_COST : SKETCHY_COST) * Math.abs(state.shaken);
					vx *= kept;
					vz *= kept;
				}
				state.landFacing(player);
				if (gear.across && tailFirst(state, vx, vz)) {
					state.lookRound = state.lookWhole = lookRound(player.getYRot() - state.heading, state.chest);
					state.lookTicks = 0;
					state.turnAbout(player);
				}
				if (state.crashed) {
					// Down on anything but the skis: a fall, and the skier picks themselves up out of it.
					state.impact = Math.max(state.impact, 0.8F);
					vx *= TUMBLE;
					vz *= TUMBLE;
				}
			}
			state.contact = true;
			state.airborne = false;
			state.wallLeft = false;
			height = ground;
			state.climb = gradX * vx + gradZ * vz;
		} else if (!state.airborne && (Double.isNaN(ground) || height - ground >= LEGS)) {
			state.airborne = true;
		}

		// Up a slope that gets steeper than the heightfield should be trusted with, and on to the wall that it is.
		if (state.walls && state.contact && !state.airborne && fit.valid() && state.climb > 0 && gradX * gradX + gradZ * gradZ > Wall.STEEP * Wall.STEEP) {
			Vector3d slope = new Vector3d(-gradX, 1, -gradZ).normalize();
			Vector3d ahead = new Vector3d(headX, gradX * headX + gradZ * headZ, headZ);
			if (Wall.enter(player, state, new Vector3d(x, ground, z), slope, slope, new Vector3d(vx, state.climb, vz), ahead)) {
				player.walkAnimation.update(0, 0.4F);
				return;
			}
		}

		state.height = height;
		state.ground = ground;
		state.speed = Math.sqrt(vx * vx + vz * vz);
		if (!state.airborne) {
			double rise = gradX * vx + gradZ * vz;
			state.store = Math.min(state.store, (OVER * OVER - 1) / 2 * (state.speed * state.speed + rise * rise));
		}
		state.sentClimb = state.airborne ? state.climb : 0;
		player.setDeltaMovement(vx, state.sentClimb, vz);
		// Skis do not walk.
		player.walkAnimation.update(0, 0.4F);
	}
}
