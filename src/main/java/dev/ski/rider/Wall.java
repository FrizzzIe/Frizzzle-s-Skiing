package dev.ski.rider;

import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.core.rider.Forces;
import dev.ski.core.rider.Penalties;
import dev.ski.core.terrain.Surface;
import dev.ski.terrain.Terrain;
import dev.ski.terrain.WallSurface;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Riding ground that is too steep for {@link Terrain}: the far side of a transition, up to straight up and
 * over, as a halfpipe is ridden. A test of it, as yet.
 *
 * <p>Here the skier is a point on the surface of {@link WallSurface}, going whichever way along it, with the
 * skis pointing a way that lies in it. Gravity pulls along the surface and into or out of it. The surface pushes
 * back for as long as the skier is pressed into it, and that is the weight on the edges; where it falls away
 * faster than gravity and the curve of it keep them there, they leave it, and fly. Going round a curve costs
 * nothing, and a corner is a curve that is too tight, which costs as much as it is tighter than {@link #BEND}.
 *
 * <p>The entity is moved after the point, upright as it always is, wherever there is room for it.
 */
public final class Wall {
	/** Ground steeper than this, as a slope of the heightfield, is given over to the wall; and back from it when it is no steeper than {@link #FLAT}, as the up of its normal. */
	static final double STEEP = Math.tan(50 * Mth.DEG_TO_RAD), FLAT = Math.cos(40 * Mth.DEG_TO_RAD);
	/** What is found as the wall is to be at least this steep, as the up of its normal, or the heightfield does as well. */
	private static final double WALL = Math.cos(45 * Mth.DEG_TO_RAD);
	/** Ground that turns by more than this from what the skier was on, in one go, is something run into: a wall, and no transition. */
	static final double KINK = 30 * Mth.DEG_TO_RAD;
	/** A curve no tighter than this radius, in blocks, is gone round for nothing. */
	private static final double BEND = 1;
	/** Further than this from anything of the surface, there is nothing under the skis. */
	static final double SUPPORT = 0.75;
	/** The point is moved no further than this at a time. */
	private static final double SUBSTEP = 0.4;
	/** The most weight there is on the edges, as many times the skier's own. */
	private static final double PRESS_MOST = 3;
	/** How far over the feet the skier turns over about, which is where the entity is held. */
	private static final double MIDDLE = 0.9;
	/** Up, and down, from where the entity should be to where it may be put when there is no room for it there. */
	private static final double[] ROOM = {0, 0.25, 0.5, -0.25, 0.75, -0.5, 1, -0.75, 1.25, -1, 1.5};

	private Wall() {
	}

	/**
	 * Puts a skier on the wall, if there is one where they are, steep enough and not too sharp a turn from what they
	 * were on. They are moved on to it with what the turn leaves them of their speed.
	 *
	 * @param at       about where the skis are
	 * @param from     the normal of what they were on
	 * @param facing   which way the wall is thought to face
	 * @param velocity how fast they go, along what they were on
	 * @param forward  which way the skis point, along it
	 */
	static boolean enter(Player player, RiderState state, Vector3dc at, Vector3dc from, Vector3dc facing, Vector3dc velocity, Vector3dc forward) {
		WallSurface.Patch patch = WallSurface.fit(player.level(), at, facing);
		if (!patch.valid() || patch.normal().y() > WALL || patch.near() > SUPPORT) {
			return false;
		}
		Vector3dc normal = patch.normal();
		double off = patch.distance(at);
		if (angle(from, normal) > KINK || Math.abs(off) > SUPPORT) {
			return false;
		}
		Vector3d v = new Vector3d(velocity);
		follow(v, normal, v.length());
		state.wall = true;
		state.wallLeft = false;
		state.contact = true;
		state.airborne = false;
		state.press = Forces.GRAVITY * Math.max(0, normal.y());
		state.wallAt.set(at).fma(-off, normal);
		state.wallNormal.set(normal);
		along(state.wallForward.set(forward), normal, v);
		state.wallOn = 0;
		state.height = state.ground = state.wallAt.y;
		state.gradX = state.gradZ = 0;
		player.resetFallDistance();
		sent(player, state, v);
		return true;
	}

	/**
	 * Puts a skier in the air on the wall that they come down on, if they come down on one: having flown off it, or
	 * having run into it on the way. Says whether that is what they did, which it is too if they come down on it on
	 * anything but the skis, and fall: then they are still in the air, with what is left of their speed.
	 *
	 * @param at       where the skis are
	 * @param velocity how fast they go, which is left as fast as the wall leaves them
	 * @param facing   which way the wall is thought to face
	 */
	static boolean land(Player player, RiderState state, Vector3dc at, Vector3d velocity, Vector3dc facing, Gear gear) {
		WallSurface.Patch patch = WallSurface.fit(player.level(), at, facing);
		if (!patch.valid() || patch.normal().y() > WALL || patch.near() > SUPPORT) {
			return false;
		}
		Vector3dc normal = patch.normal();
		double into = -velocity.dot(normal), off = patch.distance(at);
		if (into <= 0 || off > Physics.LEGS || off < -SUPPORT) {
			return false;
		}
		// The landing is judged as it would be on the flat, with the wall turned to be that.
		Vector3f up = new Vector3f(0, 1, 0);
		Quaternionf level = new Quaternionf().rotationTo(new Vector3f((float) normal.x(), (float) normal.y(), (float) normal.z()), up);
		Vector3f going = level.transform(new Vector3f((float) velocity.x, (float) velocity.y, (float) velocity.z));
		Surface wallSurface = surface(player.level(), at, normal);
		double fresh = DeepSnow.fresh(player.level(), at.x(), at.y(), at.z());
		int kind = DeepSnow.kind(player.level(), at.x(), at.y(), at.z());
		Penalties.SurfaceProfile profile = Penalties.surfaceProfile(wallSurface, fresh, kind, false);
		Quaternionf relAttitude = new Quaternionf(level).mul(state.attitude);
		Penalties.LandingEval eval = Tricks.land(state, relAttitude, going.x, going.z, into, profile);
		state.impact = (float) Math.max(state.impact, into);
		float relTilt = Attitude.tilt(relAttitude);
		if (!profile.fluid() && (into > 0.35 || eval.grade() == Penalties.Grade.CRASH)) {
			byte flags = (byte) ((eval.headFirst() ? RiderState.PendingImpact.FLAG_HEAD_FIRST : 0)
					| (eval.cause() == Penalties.CrashCause.EDGE_CATCH ? RiderState.PendingImpact.FLAG_EDGE_CATCH : 0));
			state.pendingLanding = new RiderState.PendingImpact(RiderState.PendingImpact.KIND_LANDING, (float) into, relTilt,
					(byte) eval.grade().ordinal(), flags, 0F, 0F);
		}
		if (state.crashed) {
			// Down on anything but the skis, on a wall: off it, and down.
			state.impact = Math.max(state.impact, 0.85F);
			velocity.fma(into, normal).mul(0.5);
			state.peak = at.y();
			state.wallLeft = false;
			float leanX = Attitude.lean(relAttitude, new Vector3f()).x;
			float dir = leanX != 0 ? Math.signum(leanX) : 1F;
			float severity = (float) Mth.clamp(Math.max(into / Math.max(0.5, Penalties.CRASH_INTO * profile.impactForgive()), relTilt / 90.0), 0.45, 1.0);
			state.startCrash(eval.cause(), severity, dir, profile);
			sent(player, state, velocity);
			return true;
		}
		velocity.fma(into, normal);
		if (eval.speedCost() > 0) {
			double kept = Math.max(0.25, 1.0 - eval.speedCost());
			velocity.mul(kept);
			state.store *= kept;
		}
		Vector3f ahead = state.attitude.transform(new Vector3f(0, 0, 1));
		state.wall = true;
		state.wallLeft = false;
		state.contact = true;
		state.airborne = false;
		state.press = into;
		state.wallAt.set(at).fma(-off, normal);
		state.wallNormal.set(normal);
		along(state.wallForward.set(ahead.x, ahead.y, ahead.z), normal, velocity);
		if (gear.across && state.wallForward.dot(velocity) < -Physics.TAIL_FIRST * velocity.length()) {
			state.lookRound = state.lookWhole = Physics.lookRound(player.getYRot() - state.heading, state.chest);
			state.lookTicks = 0;
			state.turnAbout(player);
			state.wallForward.negate();
		}
		state.wallOn = 0;
		state.height = state.ground = place(player, state);
		player.resetFallDistance();
		sent(player, state, velocity);
		return true;
	}

	/** Moves a skier on a wall for a tick. */
	static void ride(Player player, RiderState state, Vec3 input, boolean jumping, Gear gear) {
		Level level = player.level();
		Vector3d at = state.wallAt, normal = state.wallNormal, forward = state.wallForward;
		Vec3 moving = player.getDeltaMovement();
		Vector3d v = new Vector3d(moving.x, moving.y, moving.z);
		state.aloft = 0;
		state.sprung = false;
		state.falling = 0;
		Tricks.hold(state, gear, false, 0, 0);
		state.flip = state.wheel = state.twist = 0;
		state.spin = state.wheeling = state.yawing = 0;
		state.levelYaw = Mth.wrapDegrees(state.levelYaw) * 0.6F;
		state.askew = 0;
		state.poling = false;
		state.braking = false;
		state.drifting = false;
		state.skid = state.held = state.slide = 0;
		state.storeGained = state.storePaid = 0;
		state.tucking = player.isShiftKeyDown();

		// The skis turn on the wall as they would on the snow, about the way that it faces.
		Physics.lookOn(player, state);
		float turn = Physics.turn(player.getYRot() + state.lookRound - state.heading, false);
		state.heading += turn;
		state.turn = turn;
		forward.rotateAxis(-turn * Mth.DEG_TO_RAD, normal.x, normal.y, normal.z);
		along(forward, normal, v);

		// Off the wall, and out from it.
		if (jumping) {
			state.gather = Math.min(1, state.gather + 1.0 / Physics.GATHER);
		} else {
			if (state.gather > 0 && !state.eased) {
				v.fma(Mth.lerp(state.gather, Physics.JUMP, Physics.JUMP_MOST), normal);
				Tricks.throwOver(state, player.isShiftKeyDown());
				state.sprung = true;
			}
			state.gather = 0;
		}

		Surface surface = surface(level, at, normal);
		state.surface = surface;
		double came = v.length();

		// The edges hold by the weight that is on them, which is what the wall pushes back with.
		Vector3d right = forward.cross(normal, new Vector3d());
		double weight = Mth.clamp(state.press / Forces.GRAVITY, 0, PRESS_MOST);
		double ahead = v.dot(forward), across = v.dot(right), out = v.dot(normal);
		double grip = Physics.GRIP * surface.grip * weight, took = Math.min(Math.abs(across), grip);
		boolean back = input.z < -1.0E-3;
		state.skid = Math.abs(across);
		state.held = -Math.copySign(took, across);
		double slipped = across;
		across -= Math.copySign(took, across);
		state.slide = across;
		double carved = 0;
		if (!back) {
			// What the edges took across the skis went to turn the skier, all but what a turn costs.
			double fresh = slipped * slipped - across * across;
			ahead = Math.copySign(Math.sqrt(ahead * ahead + Physics.CARVE * fresh), ahead);
			carved = (1 - Physics.CARVE) * fresh;
		} else {
			// A snowplough, or a board put across, holds back as hard as there is weight on it.
			double fast = Math.abs(ahead);
			state.braking = fast > 0.05;
			ahead -= Math.copySign(Math.min(fast, (Physics.BRAKE + Physics.BRAKE_SHARE * fast) * Math.min(1, surface.grip) * weight * Mth.clamp(state.plough, 0, 1)), ahead);
		}
		v.set(forward).mul(ahead).fma(across, right).fma(out, normal);

		// Friction and drag, the rest of which holds back only what the slope gives, as on the snow: see Forces.REAL.
		double speed = v.length(), dragOwed = carved, fall = 0;
		double cameHead = at.y + came * came / (2 * Forces.SLIDE);
		if (came <= Physics.SPENT || cameHead > state.peak) {
			state.peak = cameHead;
		}
		if (speed > 0) {
			double drag = (state.tucking ? gear.tuck : Forces.DRAG) * gear.drag(surface);
			double free = Math.max(0, speed - surface.friction * weight);
			free -= Forces.REAL * drag * free * free * free;
			dragOwed += speed * speed - free * free;
			// Gravity along the wall, as glide pulls with it, and how much of it is the way they go.
			fall = Forces.SLIDE * (normal.y * normal.x * v.x - (1 - normal.y * normal.y) * v.y + normal.y * normal.z * v.z) / speed;
			double slowed = Math.max(0, free - Math.min(Math.max(0, fall), (1 - Forces.REAL) * drag * free * free * free));
			if (surface.skiable() && !surface.fluid() && !back && fall > 0) {
				double held = (free * free - slowed * slowed) / 2;
				double hill = fall * speed;
				double before = state.store;
				state.store = Math.min(Forces.STORE_MOST, state.store + Forces.storeGain(hill, held));
				state.storeGained = state.store - before;
			}
			v.mul(slowed / speed);
		}

		// Along the wall a little at a time, for it to be felt as it turns.
		double was = at.y, press = glide(level, at, normal, v);
		boolean off = press < 0;
		state.press = Math.max(0, press);
		along(forward, normal, v);

		// What was kept pays for that as it does on the snow, and for what was climbed up to the run's mechanical head.
		double climbOwed = 2 * Forces.SLIDE * Math.max(0, at.y - was);
		double now = v.lengthSquared();
		if (climbOwed > 0) {
			double allowed = Forces.climbAllowance(state.peak, at.y, now / 2);
			climbOwed = Math.min(climbOwed, 2 * allowed);
		}
		double owed = dragOwed + climbOwed;
		if (surface.skiable() && !surface.fluid() && !back && came > Physics.SPENT && owed > 0 && state.store > 0 && now > 1.0E-12) {
			double paid = Math.min(state.store, Math.min(owed, Math.max(0, came * came - now)) / 2);
			state.store -= paid;
			state.storePaid = paid;
			v.mul(Math.sqrt((now + 2 * paid) / now));
			now += 2 * paid;
		}
		if (now < came * came) {
			state.store *= Forces.storeDecay(came, Math.sqrt(now), surface.skiable() && !surface.fluid());
		}
		if (came <= Physics.SPENT && fall <= 0) {
			state.store *= Physics.LET_GO;
		}

		if (off) {
			fly(player, state, v);
		} else if (normal.y > FLAT) {
			ground(player, state, v, gear);
		} else {
			stay(player, state, v);
		}
	}

	/**
	 * Moves a point on the surface along it for a tick, at a velocity that gravity pulls along it and into it or out
	 * of it as it goes, and that the surface turns along it for as long as it is pressed into it: see {@link #follow}. Says
	 * how hard it was pressed, as all the speed into the surface that was taken; or less than none if it left it.
	 */
	static double glide(BlockGetter level, Vector3d at, Vector3d normal, Vector3d v) {
		int steps = Math.max(1, Mth.ceil(v.length() / SUBSTEP));
		double step = 1.0 / steps, press = 0;
		Vector3d to = new Vector3d();
		for (int i = 0; i < steps; i++) {
			// Down the wall by as much of the slope's gravity as lies along it, and into it or out of it by the rest.
			v.add(Forces.SLIDE * normal.y * normal.x * step, -Forces.SLIDE * (1 - normal.y * normal.y) * step, Forces.SLIDE * normal.y * normal.z * step);
			v.fma(-Forces.GRAVITY * normal.y * step, normal);
			at.fma(step, v, to);
			WallSurface.Patch patch = WallSurface.fit(level, to, normal);
			double clear = patch.valid() ? patch.distance(to) : Double.POSITIVE_INFINITY;
			if (!patch.valid() || patch.near() > SUPPORT || clear > Physics.LEGS) {
				// Nothing there, or it fell away from under them: they fly.
				at.set(to);
				return -1;
			}
			Vector3dc onto = patch.normal();
			double lifted = 0;
			if (clear < 0) {
				to.fma(-clear, onto);
				lifted = -clear * onto.y();
			}
			double into = -v.dot(onto);
			if (into > 0 && clear < 1.0E-3) {
				// Pressed into it: it turns them along it, and that is the weight that is on them.
				press += into;
				follow(v, onto, v.length() * step);
			}
			// Put back up on it, which is as far again up a curve as along it: that is climbed too.
			double fast = v.lengthSquared();
			if (lifted != 0 && fast > 1.0E-12) {
				v.mul(Math.sqrt(Math.max(0, fast - 2 * Forces.SLIDE * lifted) / fast));
			}
			normal.set(onto);
			at.set(to);
		}
		return press;
	}

	/** Still on the wall. */
	private static void stay(Player player, RiderState state, Vector3d v) {
		Vector3d normal = state.wallNormal, forward = state.wallForward;
		// Stood up out of the wall, the skis along it.
		Vector3f left = new Vector3f((float) normal.x, (float) normal.y, (float) normal.z).cross((float) forward.x, (float) forward.y, (float) forward.z).normalize();
		Matrix3f frame = new Matrix3f(left, new Vector3f((float) normal.x, (float) normal.y, (float) normal.z), new Vector3f((float) forward.x, (float) forward.y, (float) forward.z));
		state.attitude.slerp(new Quaternionf().setFromNormalized(frame), 0.5F).normalize();
		state.gradX = state.gradZ = 0;
		state.ground = place(player, state);
		state.height = state.ground;
		player.setOnGround(true);
		player.resetFallDistance();
		state.wallOn++;
		sent(player, state, v);
	}

	/** Off the wall, into the air. */
	private static void fly(Player player, RiderState state, Vector3d v) {
		state.wall = false;
		state.wallLeft = true;
		state.leftNormal.set(state.wallNormal);
		state.contact = false;
		state.airborne = true;
		state.height = place(player, state);
		state.ground = Double.NaN;
		state.gradX = state.gradZ = 0;
		player.resetFallDistance();
		sent(player, state, v);
		state.speed = Math.sqrt(v.x * v.x + v.z * v.z);
	}

	/** Back on to ground that the heightfield has. */
	private static void ground(Player player, RiderState state, Vector3d v, Gear gear) {
		Vector3d at = state.wallAt, normal = state.wallNormal;
		state.wall = false;
		state.contact = true;
		state.airborne = false;
		state.gradX = -normal.x / normal.y;
		state.gradZ = -normal.z / normal.y;
		state.height = state.ground = at.y;
		state.from = state.low = at.y;
		AABB box = player.getBoundingBox().move(at.x - player.getX(), at.y - player.getY(), at.z - player.getZ());
		for (double up : ROOM) {
			if (up >= 0 && player.level().noCollision(player, box.move(0, up, 0))) {
				player.setPos(at.x, at.y + up, at.z);
				break;
			}
		}
		player.setOnGround(true);
		player.resetFallDistance();
		state.landFacing(player);
		if (gear.across && Physics.tailFirst(state, v.x, v.z)) {
			state.lookRound = state.lookWhole = Physics.lookRound(player.getYRot() - state.heading, state.chest);
			state.lookTicks = 0;
			state.turnAbout(player);
		}
		state.climb = state.gradX * v.x + state.gradZ * v.z;
		state.speed = Math.sqrt(v.x * v.x + v.z * v.z);
		state.sentClimb = 0;
		player.setDeltaMovement(v.x, 0, v.z);
	}

	/** Gives the entity the speed, for the next tick to have it from. */
	private static void sent(Player player, RiderState state, Vector3d v) {
		state.climb = state.sentClimb = v.y;
		state.speed = v.length();
		player.setDeltaMovement(v.x, v.y, v.z);
	}

	/**
	 * Puts the entity where the skier on the wall is: with its middle as far out from the skis as a skier's middle
	 * is from their feet, which is where the body and the view turn over about, if there is room for it there, and
	 * as near to there as there is if not. Says how high its feet should be, which is how high it is drawn.
	 */
	private static double place(Player player, RiderState state) {
		Vector3f up = state.attitude.transform(new Vector3f(0, 1, 0));
		Vector3d at = state.wallAt;
		double x = at.x + up.x * MIDDLE, y = at.y + (up.y - 1) * MIDDLE, z = at.z + up.z * MIDDLE;
		AABB box = player.getBoundingBox().move(x - player.getX(), y - player.getY(), z - player.getZ());
		for (double rise : ROOM) {
			if (player.level().noCollision(player, box.move(0, rise, 0))) {
				player.setPos(x, y + rise, z);
				return y;
			}
		}
		player.move(MoverType.SELF, new Vec3(x - player.getX(), y - player.getY(), z - player.getZ()));
		return y;
	}

	/** What the wall is made of, under the skis. */
	static Surface surface(Level level, Vector3dc at, Vector3dc normal) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (double in = 0.3; in < 1; in += 0.5) {
			Surface surface = Terrain.surface(level.getBlockState(pos.set(at.x() - normal.x() * in, at.y() - normal.y() * in, at.z() - normal.z() * in)));
			if (surface != Surface.NONE) {
				return surface;
			}
		}
		return Surface.NONE;
	}

	/**
	 * Turns a velocity along a surface that it goes into: for nothing if the turn is no tighter than {@link #BEND}
	 * over {@code gone}, and losing as much more of it as the cosine of what is left of the turn if it is.
	 */
	static void follow(Vector3d v, Vector3dc normal, double gone) {
		double speed = v.length(), into = -v.dot(normal);
		if (speed < 1.0E-9 || into <= 0) {
			return;
		}
		double turned = Math.asin(Math.min(1, into / speed)), sharp = turned - gone / BEND;
		v.fma(into, normal);
		double left = v.length();
		if (left > 1.0E-9) {
			v.mul(speed * (sharp > 0 ? Math.cos(Math.min(sharp, Math.PI / 2)) : 1) / left);
		}
	}

	/** Lays the way the skis point along the surface, keeping it as near as it was; and if it is straight out of it, along where they go. */
	static void along(Vector3d forward, Vector3dc normal, Vector3dc velocity) {
		forward.fma(-forward.dot(normal), normal);
		if (forward.lengthSquared() < 1.0E-6) {
			forward.set(velocity).fma(-velocity.dot(normal), normal);
			if (forward.lengthSquared() < 1.0E-6) {
				// Nothing to go by: up the wall.
				forward.set(0, 1, 0).fma(-normal.y(), normal);
			}
		}
		forward.normalize();
	}

	static double angle(Vector3dc from, Vector3dc to) {
		return Math.acos(Mth.clamp(from.dot(to), -1, 1));
	}
}
