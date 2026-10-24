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
	 * going {@code Physics.OVER} times as fast as they are, which is for what stops them all at once: a landing, or
	 * something run into.
	 */
	public static final double SAVED = 0.6, STORE_MOST = 4;

	private Forces() {
	}
}
