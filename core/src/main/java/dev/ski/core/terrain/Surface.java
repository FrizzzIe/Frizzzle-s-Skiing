package dev.ski.core.terrain;

/** What skis are on, as far as how they slide goes. */
public enum Surface {
	SNOW(0.0006, 1, 1, 0.2, 0),
	/** Deep and loose: the skis run in it more than on it, which costs a little. */
	POWDER(0.0008, 1.1, 1, 0.19, 0),
	/**
	 * Next to no friction and nothing to plough through, but little for an edge or a pole to bite on either.
	 * What a pole does get out of it is not lost again before the next push, though.
	 */
	ICE(0.0003, 0.7, 0.35, 0.15, 0.015),
	/** Slides, on enough of a slope. */
	GRASS(0.003, 1.4, 1, 0.17, 0),
	/** Anything else, which skis grind to a halt on. */
	NONE(0.03, 1, 1, 0.2, 0),
	/**
	 * Water, which holds up only skis that go fast enough over it, and takes their speed all the while: see
	 * {@code Physics.SKIM}. There is something in it for an edge to push on, though less than in snow, and
	 * nothing for a pole. No map has it for a surface, nor any way down: it is only ever what a skier is seen
	 * to be on.
	 */
	WATER(0.01, 0.4, 0.6, 0, 0),
	/** Lava, which does as water does, and is thicker: it takes more, and gives an edge less. */
	LAVA(0.015, 0.4, 0.45, 0, 0);

	/** Speed lost to friction each tick. */
	public final double friction;
	/** How much of the drag there is on snow. */
	public final double drag;
	/** How well the edges hold, for turning, braking and climbing, next to snow. */
	public final double grip;
	/** The speed that pushing with the poles can get to. */
	public final double push;
	/**
	 * The speed that the poles add in each tick that they are in the ground, whatever the speed is already.
	 * Only where it slides well enough for one push to be there still for the next to add to.
	 */
	public final double stroke;

	/**
	 * How many of them there are that a block can be, which are all but the two that are not ground. A map
	 * has no others in it, and what is kept of one, and what a server sends of it, is written by this count.
	 */
	public static final int LAND = NONE.ordinal() + 1;

	Surface(double friction, double drag, double grip, double push, double stroke) {
		this.friction = friction;
		this.drag = drag;
		this.grip = grip;
		this.push = push;
		this.stroke = stroke;
	}

	public boolean skiable() {
		return this != NONE;
	}

	/** Whether it is water or lava, which a skier is on for only as long as they keep their speed up. */
	public boolean fluid() {
		return this == WATER || this == LAVA;
	}
}
