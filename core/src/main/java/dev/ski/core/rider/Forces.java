package dev.ski.core.rider;

import dev.ski.core.terrain.Surface;

/**
 * What pulls a skier along and what holds them back, in blocks per tick per tick: as the skier is moved by
 * them, in {@code Physics}, and as a way down is reckoned to be skied, which has to come out the same.
 */
public final class Forces {
	/** Gravity on a skier in the air. Vanilla's is 0.08, with a drag on falling that this does not have. */
	public static final double GRAVITY = 0.065;
	/** Gravity as it pulls a skier down a slope: less, or the hills of this world would be too quick. */
	public static final double SLIDE = 0.05;

	/**
	 * Drag on snow, as the share of speed lost per tick at a speed of one, standing and in a tuck. That share
	 * grows as the square of the speed, which is more than air does: so it is a wall to the speed that a long
	 * slope gets to, and next to nothing to what is left of it on the run-out, where skis are to go on and on.
	 * Friction, and how other ground compares, is in {@link Surface}.
	 */
	// With cubic drag, one eighth of the standing drag gives twice its terminal downhill speed.
	public static final double DRAG = 0.007, DRAG_TUCK = DRAG / 8;
	/**
	 * The share of that drag that holds a skier back wherever they are. The rest of it is there for the game's
	 * sake, as the wall to the speed that a long slope gets to, which would otherwise be faster than is any good
	 * to play: it holds back what the hill gives and no more, so it never slows anybody on the flat or up a hill.
	 *
	 * <p>Descending on snow also banks momentum into a reserve, up to {@link #STORE_MOST}: all of what that cap
	 * held back, plus {@link #STORE_SHARE} of the rest of the hill's pull, whether standing or tucked. That
	 * reserve pays for what the snow, clean turns, and climbs take after that, for as long as it lasts, without
	 * ever adding speed that was not there before or lifting a skier higher than the mechanical head they came
	 * down from.
	 *
	 * <p>What a skier does to go slower it does not pay for, or they could not: a turn that slides, and braking,
	 * and for as long as they brake it pays for nothing else either, and nothing is kept. Controlled braking or
	 * sliding on snow eases the reserve down gently instead of wiping it; water, rough ground, crashes, and walls
	 * take it in full proportion to the energy lost, and a skier who has all but stopped off a downhill lets go of
	 * it in a moment.
	 */
	public static final double REAL = 0.35, STORE_SHARE = 0.55, STORE_MOST = 2;

	/**
	 * Energy banked into the reserve from a downhill step: everything the speed-cap drag held back, plus
	 * {@link #STORE_SHARE} of the remaining gravitational energy the slope supplied.
	 */
	public static double storeGain(double hill, double held) {
		if (hill <= 0 && held <= 0) {
			return 0;
		}
		double banked = Math.max(0, held);
		return banked + STORE_SHARE * Math.max(0, hill - banked);
	}

	/**
	 * Share of the reserve kept when a skier slows from {@code came} to {@code now}. On skiable snow this is
	 * {@code sqrt(now / came)} so controlled speed checks preserve most of the reserve across any number of ticks;
	 * on water, non-skiable ground, or impacts it scales with kinetic energy {@code (now / came)²}.
	 */
	public static double storeDecay(double came, double now, boolean gentle) {
		if (came <= 1.0E-9 || now >= came) {
			return 1;
		}
		double ratio = Math.max(0, now / came);
		return gentle ? Math.sqrt(ratio) : ratio * ratio;
	}

	/**
	 * Maximum climb energy the reserve may repay without lifting the skier's mechanical head
	 * ({@code height + kinetic / SLIDE}) above {@code peak}, preventing perpetual motion in valleys or halfpipes.
	 */
	public static double climbAllowance(double peak, double nextHeight, double kineticEnergy) {
		return Math.max(0, SLIDE * (peak - nextHeight) - kineticEnergy);
	}

	private Forces() {
	}
}
