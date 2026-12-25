package dev.ski.core.route;

import java.util.ArrayList;

import dev.ski.core.math.Maths;
import dev.ski.core.rider.Forces;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

/**
 * A way down from where a skier is: the one that loses the most height for the least trouble, of all there
 * are in the country around them.
 *
 * <p>Trouble is reckoned in blocks of height, so that it can be set against the height lost. Every block of
 * the way costs a little, which is what ends it where the ground levels out. Rough ground costs more, and so
 * does ground too steep to hold an edge on, a drop, or a tree close by; and what has to be poled along, or
 * climbed, or walked because skis do not slide on it, costs the most. Which of those it is depends on the
 * speed that the skier has there, so that is reckoned along the way as well, as the skis themselves would
 * make it.
 *
 * <p>Near the skier the country is looked at block by block, by the client that has it before it. A way that
 * is to go further than that is planned by the server, in country cut into cells of several blocks: what of
 * it is there is looked at, and the rest guessed at from what the world is made out of. The way through what
 * is near is then found to where the plan leaves it, and the plan is the rest of the way.
 */
public final class Route {
	/** How far around the skier the country is looked at block by block, in blocks. */
	public static final int REACH = 160;
	/** The furthest that a way is planned, and how many cells across the country that it is planned in is cut into at the most. */
	public static final int REACH_MOST = 4096;
	/** How much a way may drop for each block along before that is held against it, where nothing else is said. */
	public static final float GENTLE = 1 / 3F;
	/**
	 * How the way bends at a point is told by where it comes from this many blocks back and goes to as many on:
	 * it is made of straight pieces, and has no bend to it that is looked for nearer than that, only corners,
	 * which nobody goes round as sharply as they are. It is a bend where that is tighter than this radius, in
	 * blocks: which a corner is that turns the way by fifty degrees or so, and the steps that a way goes
	 * across the blocks in are not. It goes on for as long as the way is tighter than the last of these, or
	 * one that is only just a bend would be several, a point at a time.
	 */
	static final double BEND_SPAN = 10, BEND_TIGHT = 12, BEND_LOOSE = 18;

	/** Open ground, a tree, water, what has not been seen, and trees that were not told apart: ground among them is open, at a price. */
	public static final byte OPEN = 0, TREE = 1, WET = 2, UNSEEN = 3, WOODED = 4;
	private static final Surface[] SURFACES = Surface.values();

	/** The original balance, gentle smooth turns, or sustained high-speed skiing. */
	public enum Mode {
		BALANCED, SAFE, FAST;

		public String key() { return name().toLowerCase(java.util.Locale.ROOT); }

		public static Mode parse(String value) {
			for (Mode mode : values()) if (mode.key().equalsIgnoreCase(value.trim())) return mode;
			return BALANCED;
		}

		public static Mode fromId(int id) { return id >= 0 && id < values().length ? values()[id] : BALANCED; }
	}

	/** The requested destination and route preference; legacy callers retain the original balance. */
	public record Wish(float gentle, boolean there, double x, double z, Mode mode) {
		public Wish {
			gentle = Float.isFinite(gentle) ? Maths.clamp(gentle, 0.05F, 16) : GENTLE;
			there &= Double.isFinite(x) && Double.isFinite(z);
			mode = mode == null ? Mode.BALANCED : mode;
		}

		public Wish(float gentle, boolean there, double x, double z) { this(gentle, there, x, z, Mode.BALANCED); }

		public Wish withMode(Mode mode) { return new Wish(gentle, there, x, z, mode); }

		/** Down, by the way that is best. */
		public static Wish down(float gentle) {
			return new Wish(gentle, false, 0, 0);
		}

		/** To a place. */
		public static Wish to(float gentle, double x, double z) {
			return new Wish(gentle, true, x, z);
		}
	}

	/** How many points there are along the way, a block apart; the first is where the skier was. */
	public final int size;
	public final double[] x, z;
	/** How high the ground is under each point. */
	public final float[] ground;
	/** How steep the way is at each point, as a drop for each block along. */
	public final float[] slope;
	/** The speed that skis would have at each point, or nothing where they would have to be poled along or carried. */
	public final float[] speed;
	/** How much height the way loses, and how long it is. */
	public final double drop, length;
	/** How many of its points, from the first, are over ground that was looked at block by block; the rest are as they were planned. */
	public final int seen;
	/** Whether there was a plan for it to go by, and it could not: the skier is far from that, or there is no getting to it. */
	public final boolean lost;
	/** Which {@link Surface} is under each point. */
	public final byte[] surface;
	@Nullable
	private final Ground country;
	/** What {@link #bends} found, once it has been asked. */
	@Nullable
	private Bend[] bends;

	/**
	 * A bend in the way that is tight enough to be told of before it is come to.
	 *
	 * @param from   the point that it begins at
	 * @param to     the point that it ends at
	 * @param radius how tight it is at its tightest, in blocks
	 * @param limit  the speed above which the edges do not hold through it, on what it is over
	 */
	public record Bend(int from, int to, float radius, float limit) {
	}

	Route(@Nullable Ground country, double[] x, double[] z, float[] ground, byte[] surface, int seen, boolean lost, double speed) {
		this.country = country;
		this.size = x.length;
		this.x = x;
		this.z = z;
		this.ground = ground;
		this.surface = surface;
		this.seen = seen;
		this.lost = lost;
		this.slope = new float[size];
		this.speed = new float[size];
		// The speed, as the search reckoned it, but along the way as it came out.
		double energy = speed * speed / 2, length = 0;
		for (int i = 1; i < size; i++) {
			Surface under = SURFACES[surface[i]];
			double along = Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]), rise = ground[i] - ground[i - 1];
			energy = glide(energy, under, along, rise);
			length += along;
			if (!under.skiable() || energy < under.push * under.push / 2) {
				energy = under.skiable() ? under.push * under.push / 2 : 0;
			} else {
				this.speed[i] = (float) Math.sqrt(2 * energy);
			}
		}
		for (int i = 0; i < size; i++) {
			int from = Math.max(0, i - 6), to = Math.min(size - 1, i + 6);
			slope[i] = to > from ? (ground[from] - ground[to]) / (to - from) : 0;
		}
		this.drop = ground[0] - ground[size - 1];
		this.length = length;
	}

	/**
	 * A way as it was planned elsewhere, of which only some points were sent: the rest are put back between them.
	 *
	 * @return the way, or null if there were no points to it
	 */
	@Nullable
	public static Route of(double[] x, double[] z, float[] ground, byte[] surface) {
		if (x.length < 2) {
			return null;
		}
		int size = 1;
		for (int i = 1; i < x.length; i++) {
			size += Math.max(1, (int) Math.round(Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1])));
		}
		double[] pointX = new double[size], pointZ = new double[size];
		float[] grounds = new float[size];
		byte[] surfaces = new byte[size];
		int points = 0;
		for (int i = 1; i < x.length; i++) {
			int steps = Math.max(1, (int) Math.round(Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1])));
			for (int step = 0; step < steps; step++) {
				double part = (double) step / steps;
				pointX[points] = Maths.lerp(part, x[i - 1], x[i]);
				pointZ[points] = Maths.lerp(part, z[i - 1], z[i]);
				grounds[points] = (float) Maths.lerp(part, ground[i - 1], ground[i]);
				surfaces[points++] = surface[i - 1];
			}
		}
		pointX[points] = x[x.length - 1];
		pointZ[points] = z[x.length - 1];
		grounds[points] = ground[x.length - 1];
		surfaces[points] = surface[x.length - 1];
		return new Route(null, pointX, pointZ, grounds, surfaces, 0, false, 0);
	}

	/** How high the ground that was looked at block by block for the way is at a place, or NaN where that was not seen. */
	public float ground(double x, double z) {
		if (country == null) {
			return Float.NaN;
		}
		int i = Maths.floor(x) - country.fromX, j = Maths.floor(z) - country.fromZ;
		return i < 0 || j < 0 || i >= country.side || j >= country.side || country.kind[i + j * country.side] == UNSEEN ? Float.NaN : country.height[i + j * country.side];
	}

	/** Which of its points, of those from one to another, is the nearest to a place. */
	public int nearest(double x, double z, int from, int to) {
		int nearest = from;
		double least = Double.MAX_VALUE;
		for (int i = from; i <= to; i++) {
			double away = Maths.lengthSquared(this.x[i] - x, this.z[i] - z);
			if (away < least) {
				least = away;
				nearest = i;
			}
		}
		return nearest;
	}

	/**
	 * Tracks progress along the route near {@code current}, allowing a small step back and a generous forward
	 * window. If the local match is further than {@code wideTrigger} blocks (e.g. cutting a large switchback or
	 * landing a long jump), scans the rest of the forward route so tracking cannot get stuck behind a bend.
	 */
	public int track(double x, double z, int current, int back, int ahead, double wideTrigger) {
		int clamped = Maths.clamp(current, 0, size - 1);
		int from = Math.max(0, clamped - Math.max(0, back));
		int to = Math.min(size - 1, clamped + Math.max(0, ahead));
		int best = nearest(x, z, from, to);
		if (wideTrigger > 0 && to < size - 1
				&& Maths.lengthSquared(this.x[best] - x, this.z[best] - z) > wideTrigger * wideTrigger) {
			int wider = nearest(x, z, from, size - 1);
			if (Maths.lengthSquared(this.x[wider] - x, this.z[wider] - z) < Maths.lengthSquared(this.x[best] - x, this.z[best] - z)) {
				best = wider;
			}
		}
		return best;
	}

	/** Unit horizontal direction of the route at {@code index}, or {@code {0, 0}} if degenerate. */
	public double[] tangent(int index) {
		int clamped = Maths.clamp(index, 0, size - 1);
		int from = Math.max(0, clamped - 3), to = Math.min(size - 1, clamped + 3);
		double dx = x[to] - x[from], dz = z[to] - z[from], len = Math.hypot(dx, dz);
		return len > 1.0E-4 ? new double[] {dx / len, dz / len} : new double[] {0, 0};
	}

	/**
	 * Prepends a locked observed prefix {@code existing[from .. toExclusive - 1]} before {@code continuation},
	 * preserving the locked segment's geometry, elevation, and speed estimates across the seam.
	 */
	public static Route prepend(Route existing, int from, int toExclusive, Route continuation, double initialSpeed) {
		int start = Maths.clamp(from, 0, existing.size - 1);
		int end = Maths.clamp(toExclusive, start, existing.size);
		if (end <= start) {
			return continuation;
		}
		int contStart = 0;
		if (continuation.size > 1
				&& Maths.lengthSquared(existing.x[end - 1] - continuation.x[0], existing.z[end - 1] - continuation.z[0]) < 0.25) {
			contStart = 1;
		}
		int prefixLen = end - start;
		int contLen = continuation.size - contStart;
		int total = prefixLen + contLen;
		double[] wx = new double[total], wz = new double[total];
		float[] wg = new float[total];
		byte[] ws = new byte[total];
		System.arraycopy(existing.x, start, wx, 0, prefixLen);
		System.arraycopy(existing.z, start, wz, 0, prefixLen);
		System.arraycopy(existing.ground, start, wg, 0, prefixLen);
		System.arraycopy(existing.surface, start, ws, 0, prefixLen);
		System.arraycopy(continuation.x, contStart, wx, prefixLen, contLen);
		System.arraycopy(continuation.z, contStart, wz, prefixLen, contLen);
		System.arraycopy(continuation.ground, contStart, wg, prefixLen, contLen);
		System.arraycopy(continuation.surface, contStart, ws, prefixLen, contLen);
		int seen = end <= existing.seen ? prefixLen + Math.max(0, continuation.seen - contStart) : Math.min(total, Math.max(0, existing.seen - start));
		Route combined = new Route(continuation.country, wx, wz, wg, ws, Math.min(total, seen), continuation.lost, initialSpeed);
		System.arraycopy(existing.speed, start, combined.speed, 0, prefixLen);
		System.arraycopy(continuation.speed, contStart, combined.speed, prefixLen, contLen);
		System.arraycopy(existing.slope, start, combined.slope, 0, prefixLen);
		System.arraycopy(continuation.slope, contStart, combined.slope, prefixLen, contLen);
		int seamFrom = Math.max(0, prefixLen - 6), seamTo = Math.min(total - 1, prefixLen + 6);
		for (int i = seamFrom; i <= seamTo; i++) {
			int a = Math.max(0, i - 6), b = Math.min(total - 1, i + 6);
			combined.slope[i] = b > a ? (wg[a] - wg[b]) / (b - a) : 0;
		}
		return combined;
	}

	/**
	 * Appends a coarse or refined continuation {@code tail} onto the end of {@code base} without altering
	 * {@code base}'s existing path or observed prefix.
	 */
	public static Route append(Route base, Route tail) {
		if (tail == null || tail.size < 2) {
			return base;
		}
		int tailStart = Maths.lengthSquared(base.x[base.size - 1] - tail.x[0], base.z[base.size - 1] - tail.z[0]) < 1.0 ? 1 : 0;
		int tailLen = tail.size - tailStart;
		if (tailLen <= 0) {
			return base;
		}
		int total = base.size + tailLen;
		double[] wx = new double[total], wz = new double[total];
		float[] wg = new float[total];
		byte[] ws = new byte[total];
		System.arraycopy(base.x, 0, wx, 0, base.size);
		System.arraycopy(base.z, 0, wz, 0, base.size);
		System.arraycopy(base.ground, 0, wg, 0, base.size);
		System.arraycopy(base.surface, 0, ws, 0, base.size);
		System.arraycopy(tail.x, tailStart, wx, base.size, tailLen);
		System.arraycopy(tail.z, tailStart, wz, base.size, tailLen);
		System.arraycopy(tail.surface, tailStart, ws, base.size, tailLen);
		float higher = base.ground[base.size - 1] - tail.ground[0];
		for (int i = 0; i < tailLen; i++) {
			wg[base.size + i] = tail.ground[tailStart + i] + higher * Math.max(0F, 1F - (i + 1F) / 64F);
		}
		Route combined = new Route(base.country, wx, wz, wg, ws, base.seen, base.lost, base.speed.length > 0 ? base.speed[0] : 0);
		System.arraycopy(base.speed, 0, combined.speed, 0, base.size);
		System.arraycopy(base.slope, 0, combined.slope, 0, base.size);
		int seamFrom = Math.max(0, base.size - 6), seamTo = Math.min(total - 1, base.size + 6);
		for (int i = seamFrom; i <= seamTo; i++) {
			int a = Math.max(0, i - 6), b = Math.min(total - 1, i + 6);
			combined.slope[i] = b > a ? (wg[a] - wg[b]) / (b - a) : 0;
		}
		return combined;
	}

	/** The bends that there are in the way, in the order that they are come to. */
	public Bend[] bends() {
		if (bends != null) {
			return bends;
		}
		double[] far = new double[size];
		for (int i = 1; i < size; i++) {
			far[i] = far[i - 1] + Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
		}
		ArrayList<Bend> found = new ArrayList<>();
		int behind = 0, ahead = 0, from = -1, tightest = 0;
		double most = 0, grip = 0;
		// Once more than there are points, for a bend that the way ends in.
		for (int i = 0; i <= size; i++) {
			double bend = 0;
			if (i < size) {
				while (behind + 1 < i && far[i] - far[behind + 1] >= BEND_SPAN) {
					behind++;
				}
				ahead = Math.max(ahead, i);
				while (ahead < size - 1 && far[ahead] - far[i] < BEND_SPAN) {
					ahead++;
				}
				double back = far[i] - far[behind], on = far[ahead] - far[i];
				// Near its ends there is too little of the way to tell by, and what little there is nearer them is not taken to be any tighter for that.
				if (back >= BEND_SPAN / 2 && on >= BEND_SPAN / 2) {
					double inX = x[i] - x[behind], inZ = z[i] - z[behind], outX = x[ahead] - x[i], outZ = z[ahead] - z[i];
					// More than nothing to the right, and less to the left.
					bend = Math.atan2(inX * outZ - inZ * outX, inX * outX + inZ * outZ) / Math.max(BEND_SPAN, (back + on) / 2);
				}
			}
			boolean goes = from >= 0 && bend > 0 == most > 0 && Math.abs(bend) * BEND_LOOSE >= 1, tight = goes || Math.abs(bend) * BEND_TIGHT >= 1;
			if (from >= 0 && !goes) {
				// As RouteMotion has it: there is the less of the skier's weight on the edges the steeper it is.
				float radius = (float) (1 / Math.abs(most)), steep = slope[tightest];
				found.add(new Bend(from, i - 1, radius, (float) Math.sqrt(RouteMotion.GRIP * grip * radius / Math.sqrt(1 + steep * steep))));
				from = -1;
			}
			if (tight) {
				double holds = SURFACES[surface[i]].grip;
				if (from < 0) {
					from = i;
					most = 0;
					grip = holds;
				}
				grip = Math.min(grip, holds);
				if (Math.abs(bend) > Math.abs(most)) {
					most = bend;
					tightest = i;
				}
			}
		}
		return bends = found.toArray(new Bend[0]);
	}

	/**
	 * What is left of the energy of a skier, which is half the square of their speed, after sliding on: with no
	 * more of the drag than holds anybody back, and the rest of it holding back only what the hill gives.
	 */
	static double glide(double energy, Surface surface, double along, double rise) {
		double speed = Math.sqrt(2 * Math.max(0, energy)), length = Math.sqrt(along * along + rise * rise);
		double hill = -Forces.SLIDE * rise, drag = Forces.DRAG * surface.drag * speed * speed * speed * length;
		return energy + hill - surface.friction * length - Forces.REAL * drag - Math.min(Math.max(0, hill), (1 - Forces.REAL) * drag);
	}
}
