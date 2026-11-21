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
	 * to play: it holds back what the hill gives and no more, so it never slows anybody on the flat or up a hill,
	 * and all that it holds back is kept, as energy: half the square of a speed, as that speed is along the slope
	 * and not as it shows on the map. So a hill is come down no faster than the whole of the drag lets it be, and
	 * the run-out is gone on along as if there were only this share of it.
	 *
	 * <p>What is kept pays for what the snow and the hills take of the skier's speed after that, for as long as
	 * it lasts, and they go on as fast as they were: friction and this share of the drag, what a clean turn
	 * costs, and a hill to go up. It is never speed that was not there before, and nothing is kept that a hill
	 * did not give, so nobody gets higher than they were for it either.
	 *
	 * <p>What a skier does to go slower it does not pay for, or they could not: a turn that slides, and
	 * braking, and for as long as they brake it pays for nothing else either, and nothing is kept. Nor does it
	 * pay for ground that skis do not slide on, nor for what water takes, which is what there is to bring a
	 * skier down into it. Those take as much of what is kept as they do of what the skier has, and so does a
	 * hard landing, a fall, or something run into. A skier who has all but stopped lets go of it in a moment, and
	 * there is never more of it than {@link #STORE_MOST}.
	 */
	public static final double REAL = 0.35, STORE_MOST = 6;

	private Forces() {
	}
}
