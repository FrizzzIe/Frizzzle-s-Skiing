package dev.ski.core.terrain;

/**
 * How far skis sink into snow that has not been packed, and what it costs to go through it: see the octant mod's
 * {@code docs/realistic-snow.md}. Lengths are in blocks and speeds in blocks per tick, of which one is some twenty
 * metres a second.
 *
 * <p>Fresh snow is mostly air, and holds up a skier only once it has been pressed to several times as dense as it
 * fell: so standing, the skis go down through {@link #COMPACT} of it, though never further than {@link #MOST}.
 * Going faster they are held up higher, by the snow that they press on ahead of them and the air that it has no
 * time to let out, as a board planes on water: by half at {@link #PLANE}, and more and more as the square of the
 * speed after that.
 *
 * <p>What the skis go through they push out of the way, and that holds them back by as much as there is of it to
 * push: by the depth they are in and the square of their speed. As the depth falls away with speed, the share of
 * the speed that it takes is most at {@link #PLANE}, and less and less once the skier is going fast enough to plane;
 * what it takes grows to no more than a limit. So deep snow is hard work to get going in, and nothing much once
 * going.
 */
public final class Powder {
	/**
	 * The share of fresh snow that skis go down through, standing: 80% of the 0.65 that is air pressed out as it goes
	 * from some 120 to 350 kg/m³, which sank further than it felt it should.
	 */
	public static final double COMPACT = 0.52;
	/** The deepest that skis go in, standing, in blocks: 80% of the 0.6 up to the knees that it was. */
	public static final double MOST = 0.48;
	/** The speed at which the skis go in half as far as they do standing. */
	public static final double PLANE = 0.45;
	/**
	 * The speed lost each tick to snow pushed out of the way, at one block of depth and a speed of one: 70% of the
	 * 0.13 that it was, which held back harder than it felt it should.
	 */
	public static final double PLOUGH = 0.091;
	/**
	 * How much of the depth of fresh snow the trench left behind skis goes down, slow: more than they sink into it,
	 * as what they go through is pushed out to the sides as well as pressed down.
	 */
	public static final double DIG = 0.9;
	/** The speed at which the trench is half as deep as it is slow: faster than they plane, as it is cut all the same. */
	public static final double CARVE = 1.2;
	/** The most that skis go further in, and come further up, in a tick: they plunge faster than they rise. */
	public static final double PLUNGE = 0.12, RISE = 0.04;

	private Powder() {
	}

	/**
	 * How far skis go in, standing, into fresh snow that deep.
	 *
	 * @param floats how much less the gear sinks than skis do, as their width over its: one for skis, more for a
	 *               board, which is wider
	 */
	public static double rest(double fresh, double floats) {
		if (!(fresh > 0) || !(floats > 0)) {
			return 0;
		}
		return Math.min(fresh * COMPACT, MOST) / floats;
	}

	/** How far skis go in at a speed, into fresh snow that deep: see {@link #rest}. */
	public static double sink(double fresh, double speed, double floats) {
		double planing = speed / PLANE;
		return rest(fresh, floats) / (1 + planing * planing);
	}

	/**
	 * How deep the trench is that skis leave in fresh snow that deep, going at a speed: never deeper than the snow,
	 * and shallower for gear that floats, though by less than it sinks, as wider gear pushes more aside.
	 */
	public static double trench(double fresh, double speed, double floats) {
		if (!(fresh > 0) || !(floats > 0)) {
			return 0;
		}
		double carving = Math.max(0, speed) / CARVE;
		return Math.min(fresh, DIG * fresh / Math.sqrt(floats) / (1 + carving * carving));
	}

	/** The speed lost in a tick to the snow pushed out of the way, at a speed, by skis that far in. */
	public static double plough(double sink, double speed) {
		if (!(sink > 0) || !(speed > 0)) {
			return 0;
		}
		// Never more than the speed there is, whatever a tick does.
		return Math.min(speed, PLOUGH * sink * speed * speed);
	}

	/** How far skis that were that far in are in the tick after, going to be at {@code target}. */
	public static double settle(double sunk, double target) {
		return target > sunk ? Math.min(target, sunk + PLUNGE) : Math.max(target, sunk - RISE);
	}
}
