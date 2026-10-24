package dev.ski.rider;

import dev.ski.core.rider.Forces;

import net.minecraft.util.Mth;

/**
 * What a skier's body does of its own weight, over what they stand on: it is pressed down in a turn, the top
 * of it comes after the legs and goes on when they have stopped, it folds up when it is turned over, and it
 * takes a landing a part at a time, legs first and arms last.
 *
 * <p>None of this moves the skier. It is all for the eye, and worked out from nothing but what is seen of a
 * skier from one tick to the next, so that it is the same for one who is watched as for one who is played.
 * Every part is a weight on a spring, pulled each tick towards where it belongs.
 *
 * <p>All but how a skier is wound up for a jump, which is by what they mean to do off it: that is known only
 * of one who is played, and one who is watched is not seen to do it.
 */
public final class Body {
	/** A weight on a spring: where it is, where it was a tick ago, and how fast it goes. */
	static final class Spring {
		float at, was, speed;

		/**
		 * Moves it a tick on.
		 *
		 * @param to    where it belongs
		 * @param stiff how much of what it is short of that is added to its speed
		 * @param damp  how much of its speed it loses
		 */
		void tick(float to, float stiff, float damp) {
			was = at;
			speed += (to - at) * stiff - speed * damp;
			at += speed;
		}

		void rest() {
			at = was = speed = 0;
		}

		float at(float partialTick) {
			return Mth.lerp(partialTick, was, at);
		}
	}

	/** What is seen of a skier in a tick, for their body to answer to. */
	public static final class Seen {
		public boolean skiing, airborne;
		/** How far they are leant into the turn, and how far the turn has them lean, in degrees to the right. */
		public float roll, edge;
		/** How far the skis turned, in degrees to the right, how fast they go, and how fast sideways, to the right. */
		public float turn;
		public double speed, slide;
		/** How fast the skier goes up, how fast the ground does under them as they go over it, and how far above it they are: not a number if there is none near. */
		public double climb, rise, clear = Double.NaN;
		/** How far the legs are pressed together, in blocks, by what {@link RiderState} has them do. */
		public float compress;
		/** How fast the body turns over forwards, to the right and round to the right, in degrees a tick. */
		public float pitching, rolling, yawing;
		/** How far from upright the body was a tick ago, to the right and forwards, in degrees. */
		public float tiltRight, tiltAhead;
		/**
		 * How far down they are for a jump, from 0 to 1, and whether it was a jump that took them off the ground;
		 * and which way they mean to turn over off it, forwards and to the right and round to the right, each up
		 * to 1. Nothing of it is known of a skier who is watched.
		 */
		public float gather;
		public boolean sprung;
		public float readyOver, readySide, readyRound;
	}

	/** How far the legs give, in blocks, for each weight of the skier's own that a turn adds to it. */
	static final float LOAD = 0.3F;
	/** How fast the legs are straightened by leaving the ground upward at {@link #SPRUNG}. */
	private static final float POP = 0.05F;
	private static final double SPRUNG = 0.4;
	/** How much of a lean into the turn the body above the hips does not take, and the most that it may be bent from the legs, in degrees. */
	static final float ANGLED = 0.55F, BENT = 28;
	/**
	 * How far the body is left behind by skis that turn under it, for each degree that they turn in a tick; how
	 * much of the way to where a slide goes it turns; how far round it gets ahead of legs that are turned in
	 * the air, for each degree a tick; and the most of any of it, in degrees.
	 */
	private static final float LEFT_BEHIND = 2, FACED = 0.6F, AHEAD = 1.6F, TWISTED = 38;
	/** How far forward the body is thrown for the speed lost in a tick, in degrees, and the most that it is. */
	private static final float THROWN = 400, PITCHED = 14;
	/** How much the body above the hips makes of what the legs gave, when its turn comes. */
	public static final float FOLD = 1.25F;
	/** After this many ticks in the air the legs are drawn up, this far of all the way. */
	private static final int HUNG = 4;
	private static final float DRAWN = 0.25F;
	/** The turning over forwards from which a skier folds up, and how much more of it has them do so altogether: in degrees a tick. Sideways it is half as much. */
	private static final float FLIPS = 3, FLIPPING = 9;
	/** The turning round from which the arms are pulled in, and how much more has them in altogether. */
	private static final float SPINS = 4, SPINNING = 10;
	/** With this many ticks to go to the ground a skier is opened out for it, and from this many they begin to. */
	private static final float NEAR = 2, FAR = 7;
	/** How much of what a body is seen to turn in a tick is taken for how fast it turns: it is not always seen every tick. */
	private static final float HEARD = 0.5F;
	/** How hard a skier who was wound up for a jump is thrown the other way as they make it, as a speed, for being wound up all the way. */
	private static final float FLUNG = 1.6F;

	private final Spring load = new Spring(), upper = new Spring(), twist = new Spring(), fore = new Spring();
	private final Spring fold = new Spring(), arms = new Spring();
	private final Spring stow = new Spring(), pull = new Spring(), bank = new Spring(), swing = new Spring(), flail = new Spring();
	private final Spring windOver = new Spring(), windSide = new Spring(), windRound = new Spring();
	private float lean, leanO, reach, reachO, pitching, pitchingO, rolling, yawing, surge, wound;
	private double speed;
	private boolean flew, fresh = true;
	private int aloft;

	/** Lets go of everything, as when there is no skier any more. */
	public void rest() {
		for (Spring spring : new Spring[] {load, upper, twist, fore, fold, arms, stow, pull, bank, swing, flail, windOver, windSide, windRound}) {
			spring.rest();
		}
		lean = leanO = reach = reachO = pitching = pitchingO = rolling = yawing = surge = wound = 0;
		speed = 0;
		flew = false;
		fresh = true;
		aloft = 0;
	}

	/**
	 * Has the body be seen from the other end of what it stands on, without moving any of it: what was forward
	 * and to the right of that is back and to the left of it now.
	 */
	public void reverse() {
		for (Spring spring : new Spring[] {upper, fore, bank, windOver, windSide}) {
			spring.at = -spring.at;
			spring.was = -spring.was;
			spring.speed = -spring.speed;
		}
		lean = -lean;
		leanO = -leanO;
		pitching = -pitching;
		pitchingO = -pitchingO;
		rolling = -rolling;
	}

	/** Moves the body a tick on. */
	public void tick(Seen seen) {
		boolean air = seen.skiing && seen.airborne, snow = seen.skiing && !seen.airborne;
		leanO = lean;
		reachO = reach;
		pitchingO = pitching;
		if (air && !flew && seen.climb > 0.1) {
			// Off the ground upward: the legs are pushed out straight behind it.
			load.speed -= POP * (float) Math.min(1, seen.climb / SPRUNG);
		}
		if (snow && flew) {
			// Down again, and whatever way the body was going over it goes on, while the legs are stood up under it.
			upper.speed += Mth.clamp(0.3F * seen.tiltRight + 0.8F * rolling, -8, 8);
			fore.speed += Mth.clamp(0.3F * seen.tiltAhead + 0.8F * pitching, -8, 8);
			twist.speed += Mth.clamp(yawing, -8, 8);
			float untidy = Math.min(1.5F, Math.max(Math.abs(seen.tiltRight), Math.abs(seen.tiltAhead)) / 45 + (Math.abs(pitching) + Math.abs(rolling) + Math.abs(yawing)) / 15);
			flail.speed += (seen.tiltRight + rolling + yawing < 0 ? -0.5F : 0.5F) * untidy;
		}
		flew = air;

		float yawed = yawing;
		pitching += ((air ? seen.pitching : 0) - pitching) * HEARD;
		rolling += ((air ? seen.rolling : 0) - rolling) * HEARD;
		yawing += ((air ? seen.yawing : 0) - yawing) * HEARD;
		// One who was not there a tick ago did not come to their speed in it.
		surge += ((seen.skiing && !fresh ? (float) (seen.speed - speed) : 0) - surge) * 0.3F;
		speed = seen.speed;
		fresh = false;
		aloft = air ? aloft + 1 : 0;

		// How long until the ground, falling as a skier falls: with none near, long enough.
		float open = 0;
		if (air && !Double.isNaN(seen.clear)) {
			double high = Math.max(0, seen.clear), up = seen.climb - seen.rise;
			double left = (up + Math.sqrt(up * up + 2 * Forces.GRAVITY * high)) / Forces.GRAVITY;
			open = (float) Mth.clamp(1 - (left - NEAR) / (FAR - NEAR), 0, 1);
		}
		reach += (open - reach) * 0.4F;

		// A turn presses a skier into the snow as hard as they lean into it: 1 / cos(lean) of their own weight.
		load.tick(snow ? LOAD * (1 / Mth.cos(Mth.clamp(seen.edge, -50, 50) * Mth.DEG_TO_RAD) - 1) : 0, 0.25F, 0.5F);
		// The legs go over into a turn and the body above them less far, and later.
		upper.tick(seen.skiing ? seen.roll * (1 - ANGLED) : 0, 0.2F, 0.55F);
		lean = Mth.clamp(upper.at - seen.roll, -BENT, BENT);
		float round = 0;
		if (air) {
			round = AHEAD * yawing;
		} else if (snow) {
			round = -LEFT_BEHIND * seen.turn + FACED * (float) Math.atan2(seen.slide, Math.max(seen.speed, 0.05)) * Mth.RAD_TO_DEG;
		}
		twist.tick(Mth.clamp(round, -TWISTED, TWISTED), 0.2F, 0.5F);
		fore.tick(snow ? Mth.clamp(-THROWN * surge, -PITCHED, PITCHED) : 0, 0.18F, 0.45F);

		// What the legs take of a landing the body takes after them, and the arms after that.
		fold.tick(seen.compress, 0.1F, 0.32F);
		arms.tick(fold.at, 0.08F, 0.28F);

		float folded = 0, pulled = 0;
		if (air) {
			float over = Mth.clamp((Math.abs(pitching) - FLIPS) / FLIPPING, 0, 1) + 0.5F * Mth.clamp((Math.abs(rolling) - FLIPS) / FLIPPING, 0, 1);
			folded = Math.max(Mth.clamp((aloft - HUNG) / 6F, 0, 1) * DRAWN, Math.min(1, over)) * (1 - open);
			pulled = Mth.clamp((Math.abs(yawing) - SPINS) / SPINNING, 0, 1) * (1 - open);
		}
		stow.tick(folded, 0.22F, 0.6F);
		pull.tick(pulled, 0.22F, 0.6F);
		bank.tick(Mth.clamp(rolling * 1.2F, -20, 20), 0.2F, 0.5F);
		// Arms are thrown the way that a turning round is begun, and the other way to stop one.
		swing.tick(Mth.clamp((yawing - yawed) / 4, -1, 1), 0.25F, 0.6F);
		flail.tick(0, 0.35F, 0.2F);

		// Down for a jump, a skier is wound up against what they mean to turn over into off it, the further down
		// the further; and as they make the jump they are thrown into it, and are then as the air has them.
		float flung = air && seen.sprung && seen.gather <= 0 ? FLUNG * wound : 0;
		wound = seen.skiing ? Mth.clamp(seen.gather, 0, 1) : 0;
		wind(windOver, seen.readyOver, flung);
		wind(windSide, seen.readySide, flung);
		wind(windRound, seen.readyRound, flung);
	}

	private void wind(Spring spring, float ready, float flung) {
		ready = Mth.clamp(ready, -1, 1);
		spring.speed += flung * ready;
		spring.tick(-wound * ready, 0.25F, 0.5F);
	}

	// For drawing, at a point between the last tick and this.

	/** How far the legs give under the weight of a turn, in blocks: less than nothing where they are pushed out straight. */
	public float load(float partialTick) {
		return load.at(partialTick);
	}

	/** How far the body above the hips is bent sideways from the legs, in degrees to the right. */
	public float lean(float partialTick) {
		return Mth.lerp(partialTick, leanO, lean);
	}

	/** How far the body above the hips is turned from the skis, in degrees to the right. */
	public float twist(float partialTick) {
		return Mth.clamp(twist.at(partialTick), -TWISTED - 10, TWISTED + 10);
	}

	/** How far forward the body above the hips is thrown, in degrees. */
	public float fore(float partialTick) {
		return Mth.clamp(fore.at(partialTick), -20, 20);
	}

	/** How far the body above the hips has given in its turn to what the legs took, in blocks as their giving is. */
	public float fold(float partialTick) {
		return fold.at(partialTick);
	}

	/** How far the arms are behind the body in that, in blocks: dropped if more than nothing, and flung up if less. */
	public float drop(float partialTick) {
		return fold.at(partialTick) - arms.at(partialTick);
	}

	/** How far a skier in the air is folded up, from 0 to 1. */
	public float stow(float partialTick) {
		return Mth.clamp(stow.at(partialTick), 0, 1);
	}

	/** How far a skier in the air is opened out to meet the ground, from 0 to 1. */
	public float reach(float partialTick) {
		return Mth.lerp(partialTick, reachO, reach);
	}

	/** How far the arms are pulled in to turn round faster, from 0 to 1. */
	public float pull(float partialTick) {
		return Mth.clamp(pull.at(partialTick), 0, 1);
	}

	/** How far the shoulders are ahead of the legs in going over sideways, in degrees to the right. */
	public float bank(float partialTick) {
		return bank.at(partialTick);
	}

	/** How hard the arms are thrown round, to the right up to 1 and to the left down to -1. */
	public float swing(float partialTick) {
		return Mth.clamp(swing.at(partialTick), -1, 1);
	}

	/** How far the arms are thrown about by a landing that was not a tidy one, the right arm back if more than nothing; and how much of that there is left in them. */
	public float flail(float partialTick) {
		return Mth.clamp(flail.at(partialTick), -1.2F, 1.2F);
	}

	public float flailing(float partialTick) {
		float swung = flail.at(partialTick), going = Mth.lerp(partialTick, flail.speed, flail.speed * 0.8F) / 0.59F;
		return Math.min(1.2F, Mth.sqrt(swung * swung + going * going));
	}

	/**
	 * How far a skier is thrown into what they turn over into off a jump: forwards, to the right, and round to
	 * the right, each up to 1. Before the jump it is the other way that they are, wound up for it.
	 */
	public float thrownOver(float partialTick) {
		return Mth.clamp(windOver.at(partialTick), -1, 1);
	}

	public float thrownSide(float partialTick) {
		return Mth.clamp(windSide.at(partialTick), -1, 1);
	}

	public float thrownRound(float partialTick) {
		return Mth.clamp(windRound.at(partialTick), -1, 1);
	}

	/** How fast the body turns over forwards, in degrees a tick, as far as the head has to do with it. */
	public float pitching(float partialTick) {
		return Mth.lerp(partialTick, pitchingO, pitching);
	}
}
