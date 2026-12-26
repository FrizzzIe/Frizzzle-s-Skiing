package dev.ski.rider;

import java.util.List;

import static dev.ski.core.rider.Forces.DRAG;
import static dev.ski.core.rider.Forces.DRAG_TUCK;
import static dev.ski.core.rider.Forces.GRAVITY;
import static dev.ski.core.rider.Forces.REAL;
import static dev.ski.core.rider.Forces.SLIDE;
import static dev.ski.core.rider.Forces.STORE_MOST;

import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.core.rider.Forces;
import dev.ski.core.rider.Penalties;
import dev.ski.core.terrain.Crust;
import dev.ski.core.terrain.Powder;
import dev.ski.core.terrain.Surface;
import dev.ski.terrain.Terrain;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.minecraft.core.BlockPos;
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
 * <p>What a skier does in the air that counts for something is {@link Tricks}, and riding a wall is {@link Wall}.
 *
 * <p>Speeds are in blocks per tick, and so accelerations are in blocks per tick per tick.
 */
public final class Physics {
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
	 * What the air took on the way down a hill is not there to go up the next one with, and a skier who came
	 * down sixty blocks would be standing still ten blocks up the other side. So the height that was come down
	 * is kept count of, and going up again the slope holds back by no more than would bring the skier to rest
	 * at {@link #KEPT} of it, though never by less than {@link #RELIEF} of what it should. Not what a hill
	 * does, but nobody gets higher than they were for it. At {@link #SPENT} or slower nothing is owed.
	 */
	static final double KEPT = 0.8, RELIEF = 0.5, SPENT = 0.25;
	/** At {@link #SPENT} or slower, what is kept pays for nothing, and only this share of it is kept on from a tick: see {@link Forces#REAL}. */
	static final double LET_GO = 0.9;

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

	/** The share of the speed downward that the air takes off a skier who has been coming down for {@code falling} ticks, going {@code forward}: see {@link #LIFT}. */
	static double lift(int falling, double forward) {
		return Mth.clamp((falling - FREE) / (double) CATCHING, 0, 1) * Math.min(LIFT_MOST, LIFT * forward);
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
	private static final int GETUP_TICKS = 12, RECOVER_TICKS = 12;

	private Physics() {
	}

	/**
	 * Updates the run's mechanical head ceiling and banks downhill energy into {@link RiderState#store},
	 * shared between heightfield skiing ({@link #move}) and wall riding ({@link Wall#ride}).
	 */
	static void bankMomentum(RiderState state, double height, double came, double worth,
			Surface surface, boolean back, double fall, double speed, double free, double slowed) {
		double cameHead = height + worth * came * came / (2 * SLIDE);
		if (came <= SPENT || cameHead > state.peak) {
			state.peak = cameHead;
		}
		if (surface.skiable() && !surface.fluid() && !back && fall > 0 && speed > 0) {
			double held = worth * (free * free - slowed * slowed) / 2;
			double hill = worth * fall * speed;
			double before = state.store;
			state.store = Math.min(STORE_MOST, state.store + Forces.storeGain(hill, held));
			state.storeGained = state.store - before;
		}
	}

	/**
	 * Pays back banked energy from {@link RiderState#store} for drag and climbing (capped by the run's
	 * mechanical head) and decays remaining stored energy on slowing or standstill.
	 *
	 * @return the updated speed after momentum repayment
	 */
	static double spendMomentumBank(RiderState state, Surface surface, boolean back, double came, double fall,
			double worth, double currentSpeed, double dragOwed, double climbOwed, double nextHeight, double climbKinetic) {
		double owed = 0;
		if (surface.skiable() && !surface.fluid() && !back && came > SPENT) {
			double cappedClimb = climbOwed;
			if (cappedClimb > 0) {
				double allowed = Forces.climbAllowance(state.peak, nextHeight, climbKinetic);
				cappedClimb = Math.min(cappedClimb, 2 * allowed / worth);
			}
			owed = Math.min(dragOwed + cappedClimb, Math.max(0, came * came - currentSpeed * currentSpeed));
		}
		double nextSpeed = currentSpeed;
		if (owed > 0 && state.store > 0) {
			double paid = Math.min(state.store, worth * owed / 2);
			state.store -= paid;
			state.storePaid = paid;
			nextSpeed = Math.sqrt(currentSpeed * currentSpeed + 2 * paid / worth);
		}
		if (nextSpeed < came) {
			state.store *= Forces.storeDecay(came, nextSpeed, surface.skiable() && !surface.fluid());
		}
		if (came <= SPENT && fall <= 0) {
			state.store *= LET_GO;
		}
		return nextSpeed;
	}

	/** Combined downhill banking and drag/climb repayment for a single heightfield tick. */
	static double stepMomentumBank(RiderState state, double height, double came, double worth,
			Surface surface, boolean back, double fall, double speed, double free, double slowed,
			double dragOwed, double climbOwed, double nextHeight, double climbKinetic) {
		bankMomentum(state, height, came, worth, surface, back, fall, speed, free, slowed);
		return spendMomentumBank(state, surface, back, came, fall, worth, slowed, dragOwed, climbOwed, nextHeight, climbKinetic);
	}

	static Penalties.SurfaceProfile surfaceProfile(Player player, RiderState state, Surface surface, double into) {
		Level level = player.level();
		double x = player.getX(), y = player.getY(), z = player.getZ();
		double fresh = DeepSnow.fresh(level, x, y, z);
		int kind = DeepSnow.kind(level, x, y, z);
		if (kind == DeepSnow.CRUST && !state.broken && into > 0.35) {
			state.broken = state.cracked = true;
		}
		return Penalties.surfaceProfile(surface, fresh, kind, state.broken);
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

	/** A skier who was not skiing in the tick before starts from where the player is and how they stand. */
	private static void start(Player player, RiderState state, Vec3 velocity) {
		state.heading = player.getYRot();
		state.airborne = !player.onGround();
		state.contact = false;
		state.height = player.getY();
		state.ground = Double.NaN;
		state.climb = state.airborne ? velocity.y : 0;
		state.sentClimb = velocity.y;
		state.gradX = state.gradZ = 0;
		state.from = state.low = state.height;
		state.peak = state.height + (velocity.x * velocity.x + velocity.z * velocity.z) / (2 * SLIDE);
		state.surface = Surface.SNOW;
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
		state.storeGained = state.storePaid = 0;
		state.drifting = false;
		state.wall = state.wallLeft = false;
		state.resetCrash();
	}

	public static void move(Player player, RiderState state, Vec3 input, boolean jumping) {
		Level level = player.level();
		Vec3 velocity = player.getDeltaMovement();
		double vx = velocity.x, vz = velocity.z;
		// As fast as they go into the tick, they are held up on water for all of it, or for none.
		Gear gear = state.wear(player);
		boolean crashing = state.isCrashing();
		state.floats = !crashing && vx * vx + vz * vz >= gear.skim * gear.skim;

		if (!state.running) {
			start(player, state, velocity);
			crashing = state.isCrashing();
		}
		state.ran = true;
		if (state.wall && !crashing) {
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
		boolean springy = !crashing && (!state.airborne || state.aloft <= LATE && !state.sprung);
		if (jumping && springy) {
			if (!state.airborne) {
				double cap = state.inRecovery() ? 0.3 : 1.0;
				state.gather = Math.min(cap, state.gather + 1.0 / GATHER);
			}
		} else {
			if (state.gather > 0 && springy && !state.eased) {
				state.climb += Mth.lerp(state.gather, JUMP, JUMP_MOST);
				Tricks.throwOver(state, player.isShiftKeyDown());
				state.contact = false;
				state.airborne = true;
				state.sprung = true;
			}
			state.gather = 0;
		}

		// A hand to the skis, in the air, which draws the skier up as a tuck does.
		Tricks.hold(state, gear, !crashing && state.grabbing, input.z, input.x);
		boolean tucked = !crashing && (player.isShiftKeyDown() || state.grab != null);

		// The skis turn towards where the player looks, as fast as the skier can turn them. They were slipping
		// sideways this fast before that. A board that is held back is put across instead, wherever its rider looks.
		boolean forward = !crashing && input.z > 1.0E-3, back = input.z < -1.0E-3, stopping = !crashing && gear.across && back && !state.airborne;
		double speed = Math.sqrt(vx * vx + vz * vz);
		float was = state.heading * Mth.DEG_TO_RAD;
		double carried = Math.abs(vx * Mth.cos(was) + vz * Mth.sin(was));
		lookOn(player, state);
		float turn = crashing ? 0F : stopping ? swing(state, vx, vz) : turn(player.getYRot() + state.lookRound - state.heading, state.airborne);
		state.heading += turn;
		state.turn = turn;
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		double rightX = -headZ, rightZ = headX;

		// All three sticks rotate about the current body axes. Mouse turning keeps its world-up axis.
		if (state.crashPhase == RiderState.CrashPhase.TUMBLE) {
			state.flip = state.wheel = state.twist = 0;
			state.spin = state.wheeling = state.yawing = 0;
			if (state.airborne) {
				Attitude.rotateBody(state.attitude, 4F, state.crashDir * 7F, state.crashDir * 3F);
			} else {
				Quaternionf lying = Attitude.upright(state.heading).rotateZ(state.crashDir * 78F * Mth.DEG_TO_RAD).rotateX(14F * Mth.DEG_TO_RAD);
				state.attitude.slerp(lying, 0.35F).normalize();
			}
			state.levelYaw = Mth.wrapDegrees(state.levelYaw) * 0.6F;
			state.askew = 0;
		} else if (state.crashPhase == RiderState.CrashPhase.GETUP) {
			state.flip = state.wheel = state.twist = 0;
			state.spin = state.wheeling = state.yawing = 0;
			state.attitude.slerp(Attitude.upright(state.heading), 0.28F).normalize();
			state.levelYaw = Mth.wrapDegrees(state.levelYaw) * 0.6F;
			state.askew = 0;
		} else if (state.airborne) {
			Tricks.turnInAir(state, turn, tucked);
		} else {
			state.flip = state.wheel = state.twist = 0;
			state.spin = state.wheeling = state.yawing = 0;
			Attitude.rotateWorld(state.attitude, turn);
			state.attitude.slerp(Attitude.upright(state.heading), 0.4F).normalize();
			state.levelYaw = Mth.wrapDegrees(state.levelYaw) * 0.6F;
			state.askew = 0;
		}

		Surface surface = state.surface;
		boolean poled = state.poling;
		state.poling = false;
		state.braking = false;
		state.skid = state.held = state.slide = 0;
		state.storeGained = state.storePaid = 0;
		state.tucking = !crashing && player.isShiftKeyDown();
		if (state.airborne) {
			vx *= 1 - AIR_DRAG;
			vz *= 1 - AIR_DRAG;
			state.drifting = false;
		} else if (crashing) {
			state.drifting = false;
			if (state.contact) {
				double steep = 1 + state.gradX * state.gradX + state.gradZ * state.gradZ;
				vx += -SLIDE * state.gradX / steep;
				vz += -SLIDE * state.gradZ / steep;
			}
			Penalties.SurfaceProfile profile = surfaceProfile(player, state, surface, 0.0);
			double spd = Math.sqrt(vx * vx + vz * vz);
			if (state.crashPhase == RiderState.CrashPhase.TUMBLE) {
				if (spd > 0) {
					double fric = profile.tumbleFriction() + (back ? 0.035 : 0.0);
					double nextSpd = Math.max(0.0, spd - fric - 0.03 * spd * spd);
					if (state.crashTicks >= state.crashMaxTicks) {
						nextSpd *= 0.72;
					}
					vx *= nextSpd / spd;
					vz *= nextSpd / spd;
				}
				state.braking = back && spd > 0.05;
			} else {
				vx *= 0.72;
				vz *= 0.72;
			}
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
			double slipping = Math.abs(across), grip = GRIP * surface.grip * weight * (state.inRecovery() ? 0.75 : 1.0);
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
				// Friction, and the share of the drag that holds anybody back: see Forces.REAL.
				double drag = (state.tucking ? gear.tuck : DRAG) * gear.drag(surface);
				double free = Math.max(0, speed - surface.friction);
				// Powder pushed out of the way by skis that are down in it, which is not kept: see Powder.
				free -= Crust.plough(state.sunk, free, state.broken);
				free -= REAL * drag * free * free * free;
				// The rest of the drag holds back what the hill gives and no more, and descending on snow banks momentum.
				double fall = (pullX * vx + pullZ * vz) / speed;
				double slowed = Math.max(0, free - Math.min(Math.max(0, fall), (1 - REAL) * drag * free * free * free));
				double tilt = (state.gradX * vx + state.gradZ * vz) / speed, worth = 1 + tilt * tilt;
				double dragOwed = carved + Math.max(0, speed * speed - free * free);
				double climbOwed = Math.max(0, came * came - pulled * pulled);
				double nextHeight = state.height + Math.max(0, tilt * speed);
				slowed = stepMomentumBank(state, state.height, came, worth, surface, back, fall, speed, free, slowed,
						dragOwed, climbOwed, nextHeight, worth * pulled * pulled / 2);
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
		if (!crashing && state.walls && (blocked || state.airborne && state.wallLeft) && wall(player, state, gear, vx, vz, height)) {
			player.walkAnimation.update(0, 0.4F);
			return;
		}
		if (blocked) {
			// Ran into something: what is left of the speed is what the entity managed to move.
			double movedX = player.getX() - fromX, movedZ = player.getZ() - fromZ;
			double diffX = vx - movedX, diffZ = vz - movedZ;
			double lost = Math.sqrt(diffX * diffX + diffZ * diffZ);
			state.impact = (float) Math.max(state.impact, lost * 0.6);
			double had = vx * vx + vz * vz, left = movedX * movedX + movedZ * movedZ;
			if (left < had) {
				state.store *= left / had;
			}
			vx = movedX;
			vz = movedZ;
			if (!crashing && lost > 0.05) {
				double nx = diffX / lost, nz = diffZ / lost;
				BlockPos wallPos = BlockPos.containing(player.getX() + nx * 0.55, player.getY() + 0.9, player.getZ() + nz * 0.55);
				Surface wallSurface = Terrain.surface(level.getBlockState(wallPos));
				Penalties.WallEval wallEval = Penalties.evaluateWall(lost, Penalties.wallHardness(wallSurface));
				float sideSign = (float) Math.signum(nx * rightX + nz * rightZ);
				float dir = sideSign != 0 ? -sideSign : 1F;
				if (wallEval.tier() == Penalties.WallTier.STAGGER) {
					vx *= wallEval.speedKeep();
					vz *= wallEval.speedKeep();
					state.store *= 0.3;
					state.shaken = dir * wallEval.shaken();
					state.pendingWall = new RiderState.PendingImpact(RiderState.PendingImpact.KIND_WALL, (float) lost, 0F,
							(byte) Penalties.Grade.SKETCHY.ordinal(), (byte) 0, (float) nx, (float) nz);
				} else if (wallEval.tier() == Penalties.WallTier.CRASH) {
					double bounce = Math.min(0.25, lost * 0.15);
					vx = vx * 0.35 - nx * bounce;
					vz = vz * 0.35 - nz * bounce;
					state.crashed = true;
					state.crashCause = Penalties.CrashCause.WALL;
					state.impact = Math.max(state.impact, 0.95F);
					state.pendingWall = new RiderState.PendingImpact(RiderState.PendingImpact.KIND_WALL, (float) lost, 0F,
							(byte) Penalties.Grade.CRASH.ordinal(), (byte) 0, (float) nx, (float) nz);
					Penalties.SurfaceProfile groundProfile = surfaceProfile(player, state, state.surface, 0.0);
					state.startCrash(Penalties.CrashCause.WALL, (float) Mth.clamp(wallEval.effectiveImpact() / 1.2, 0.5, 1.0), dir, groundProfile);
					crashing = true;
				}
			}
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
			double into = Math.max(0.0, (follow - state.climb) / steep);
			if (into > 0) {
				vx -= into * gradX / steep;
				vz -= into * gradZ / steep;
				if (state.airborne && player.onGround()) {
					state.surface = Terrain.surface(player);
				}
			}
			if (state.airborne && crashing) {
				if (into > 0.35) {
					surfaceProfile(player, state, state.surface, into);
					state.impact = (float) Math.max(state.impact, into);
					double kept = 1.0 - Math.min(0.45, into * 0.35);
					vx *= kept;
					vz *= kept;
					if (state.crashPhase == RiderState.CrashPhase.TUMBLE) {
						state.crashTicks = Math.min(state.crashTicks, 10);
					}
					if (!state.surface.fluid()) {
						state.pendingLanding = new RiderState.PendingImpact(RiderState.PendingImpact.KIND_LANDING, (float) into, 80F,
								(byte) Penalties.Grade.CRASH.ordinal(), (byte) 0, 0F, 0F);
					}
				}
			} else if (state.airborne) {
				if (into > 0) {
					state.impact = (float) Math.max(state.impact, into);
				}
				Penalties.SurfaceProfile profile = surfaceProfile(player, state, state.surface, into);
				Quaternionf refToUp = Tricks.referenceFrame(gradX, gradZ, vx, vz);
				Quaternionf relAttitude = new Quaternionf(refToUp).mul(state.attitude);
				Vector3f relVel = refToUp.transform(new Vector3f((float) vx, (float) state.climb, (float) vz));
				Penalties.LandingEval eval = Tricks.land(state, relAttitude, relVel.x, relVel.z, into, profile);
				if (eval.plungeWater()) {
					state.floats = false;
					vx *= 0.35;
					vz *= 0.35;
					state.store *= 0.1225;
				} else if (profile.fluid() && into > SPLASH) {
					double kept = 1 - Mth.clamp((into - SPLASH) * SPLASHED, 0, PLUNGE);
					vx *= kept;
					vz *= kept;
					state.store *= kept * kept;
				} else if (eval.grade() != Penalties.Grade.CRASH && eval.speedCost() > 0) {
					double kept = Math.max(0.25, 1.0 - eval.speedCost());
					vx *= kept;
					vz *= kept;
					state.store *= kept;
				}
				float relTilt = Attitude.tilt(relAttitude);
				if (!profile.fluid() && (into > 0.35 || eval.grade() == Penalties.Grade.CRASH)) {
					byte flags = (byte) ((eval.headFirst() ? RiderState.PendingImpact.FLAG_HEAD_FIRST : 0)
							| (eval.cause() == Penalties.CrashCause.EDGE_CATCH ? RiderState.PendingImpact.FLAG_EDGE_CATCH : 0));
					state.pendingLanding = new RiderState.PendingImpact(RiderState.PendingImpact.KIND_LANDING, (float) into, relTilt,
							(byte) eval.grade().ordinal(), flags, 0F, 0F);
				}
				if (eval.grade() == Penalties.Grade.CRASH) {
					state.impact = Math.max(state.impact, 0.85F);
					vx *= 0.55;
					vz *= 0.55;
					state.peak = ground;
					float leanX = Attitude.lean(relAttitude, new Vector3f()).x;
					float dir = leanX != 0 ? Math.signum(leanX) : 1F;
					float severity = (float) Mth.clamp(Math.max(into / Math.max(0.5, Penalties.CRASH_INTO * profile.impactForgive()), relTilt / 90.0), 0.45, 1.0);
					state.startCrash(eval.cause(), severity, dir, profile);
					crashing = true;
				} else {
					state.landFacing(player);
					if (gear.across && tailFirst(state, vx, vz)) {
						state.lookRound = state.lookWhole = lookRound(player.getYRot() - state.heading, state.chest);
						state.lookTicks = 0;
						state.turnAbout(player);
					}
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

		// Advance multi-tick crash state machine.
		if (state.crashPhase == RiderState.CrashPhase.TUMBLE) {
			if (!state.airborne) {
				state.crashTicks += back ? 2 : 1;
				double spd = Math.sqrt(vx * vx + vz * vz);
				if (state.crashTicks >= 14 && (spd < 0.12 || state.crashTicks >= state.crashMaxTicks + 8)) {
					state.crashPhase = RiderState.CrashPhase.GETUP;
					state.crashTicks = 0;
				}
			}
		} else if (state.crashPhase == RiderState.CrashPhase.GETUP) {
			if (++state.crashTicks >= GETUP_TICKS) {
				state.crashPhase = RiderState.CrashPhase.RECOVER;
				state.crashTicks = 0;
			}
		} else if (state.crashPhase == RiderState.CrashPhase.RECOVER) {
			if (++state.crashTicks >= RECOVER_TICKS) {
				state.crashPhase = RiderState.CrashPhase.NONE;
				state.crashTicks = 0;
			}
		}

		// Up a slope that gets steeper than the heightfield should be trusted with, and on to the wall that it is.
		if (!crashing && state.walls && state.contact && !state.airborne && fit.valid() && state.climb > 0 && gradX * gradX + gradZ * gradZ > Wall.STEEP * Wall.STEEP) {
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
		state.sentClimb = state.airborne ? state.climb : 0;
		player.setDeltaMovement(vx, state.sentClimb, vz);
		// Skis do not walk.
		player.walkAnimation.update(0, 0.4F);
	}
}
