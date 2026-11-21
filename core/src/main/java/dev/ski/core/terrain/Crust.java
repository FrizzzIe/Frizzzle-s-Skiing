package dev.ski.core.terrain;

/**
 * Breakable crust: a frozen skin over powder, as the octant mod's deep snow has in places, see its
 * {@code docs/snow-cover.md}. Lengths are in blocks and speeds in blocks per tick, as in {@link Powder}.
 *
 * <p>Whole, the crust holds skis up but for a skin of {@link #SKIN}, and they leave no trench in it. Loaded too hard
 * it gives way under them, and they are down in the powder under it as if it were not there, but held back the
 * harder for the crust that they break through ahead of them, by {@link #DRAG} times as much. What breaks it is a
 * hard turn, sliding or braking, coming down on it, and going so slowly that all the skier's weight is on the same
 * bit of it; so it is hard to turn in and easy to fall through, and wider gear, that spreads the weight, breaks it
 * less. Once through, the skis come back up on top only going fast enough to plane near the top of the powder, and
 * not turning hard.
 *
 * <p>Skis coming on to crust from powder, deeper in than the skin, are under it, and break it as they go.
 */
public final class Crust {
	/** How far skis go into whole crust, in blocks. */
	public static final double SKIN = 0.03;
	/** How much harder the powder under a broken crust holds skis back than powder would, for the crust in the way. */
	public static final double DRAG = 1.5;
	/** How hard, in blocks a tick across, the edges may push the skier sideways before the crust gives. */
	public static final double TURN = 0.05;
	/** How hard skis may come down on it before it gives, as the speed of the ground coming up at them. */
	public static final double LANDING = 0.3;
	/** How slowly the skis may go, in blocks a tick, before all the weight is on too little of it. */
	public static final double SLOW = 0.12;
	/** How shallow the skis must plane in the powder under a broken crust, in blocks, to come back on top of it. */
	public static final double SURFACE = 0.18;
	/** How deep skis may be coming on to crust and still come on top of it, in blocks. */
	public static final double UNDER = 0.1;
	/**
	 * How many ticks the crust is kept to after the skis are off it: so that a patch of powder too small to see does
	 * not drop them in, nor one of crust put them back on top.
	 */
	public static final int LINGER = 4;

	private Crust() {
	}

	/**
	 * Whether the crust breaks under skis that are on top of it.
	 *
	 * @param held   how hard the edges push the skier sideways, in blocks a tick
	 * @param loaded whether the skis are braking or sliding sideways
	 * @param impact how hard they come down, as the speed of the ground coming up at them
	 * @param floats how much less the gear sinks than skis do, as in {@link Powder#rest}
	 */
	public static boolean breaks(double held, boolean loaded, double impact, double speed, double floats) {
		double spread = Math.max(1, floats);
		return loaded || Math.abs(held) > TURN * spread || impact > LANDING * spread || speed < SLOW / spread;
	}

	/** Whether skis down in the powder under a broken crust come back up on top of it. */
	public static boolean surfaces(double fresh, double held, boolean loaded, double speed, double floats) {
		return !loaded && Math.abs(held) < TURN * Math.max(1, floats) / 2 && Powder.sink(fresh, speed, floats) < SURFACE;
	}

	/** How far skis go in, at a speed, into crust over powder that deep: as into the powder if it is broken. */
	public static double sink(double fresh, double speed, double floats, boolean broken) {
		double powder = Powder.sink(fresh, speed, floats);
		return broken ? powder : Math.min(SKIN, powder);
	}

	/** How deep the trench is that skis leave in crust over powder that deep: none but where it is broken. */
	public static double trench(double fresh, double speed, double floats, boolean broken) {
		return broken ? Powder.trench(fresh, speed, floats) : 0;
	}

	/** The speed lost in a tick to powder pushed out of the way, at a speed, by skis that far in: more under a crust. */
	public static double plough(double sink, double speed, boolean broken) {
		double plough = Powder.plough(sink, speed);
		return broken ? Math.min(Math.max(speed, 0), plough * DRAG) : plough;
	}
}
