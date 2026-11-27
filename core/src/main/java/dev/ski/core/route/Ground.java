package dev.ski.core.route;

import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import static dev.ski.core.route.Route.OPEN;
import static dev.ski.core.route.Route.REACH;
import static dev.ski.core.route.Route.REACH_MOST;
import static dev.ski.core.route.Route.TREE;
import static dev.ski.core.route.Route.UNSEEN;
import static dev.ski.core.route.Route.WOODED;

import dev.ski.core.math.Maths;
import dev.ski.core.terrain.Surface;
import dev.ski.core.terrain.TerrainSource;

/** The country that a way is looked for in: cut into cells of a block, or of several, each of which is looked at in the middle. */
public final class Ground {
	/** The most cells that there are to a side of a country that a way is planned in. */
	private static final int CELLS = 513;
	/** A way from one place to another is planned in the country between them and this far to every side of them at the least, in blocks. */
	private static final int AROUND = 96;

	/** How many cells there are to a side, the block that the first is from, and how many blocks there are to the side of a cell. */
	public final int side, fromX, fromZ, scale;
	public int sampled, reused;
	/** How high the top of the ground is, where that has been seen. */
	public final float[] height;
	/** What is to be said of each cell as a place to ski, and which {@link Surface} it has. */
	public final byte[] kind, surface;
	/** Whether a cell is next to a tree, 1, or next but one, 2. */
	byte[] near;
	/** How far, for each block of a cell, the ground around it is off a plane through it, and how steep that plane is. */
	float[] rough, steep;
	/** How much that plane rises for each block to the east, and to the south. */
	float[] gradX, gradZ;
	/** How many of its chunks have been looked at, by whatever looks at them. */
	public int surveyed;

	/** The country for so far around a place: nothing is known of it until it has been looked at. */
	public Ground(int centreX, int centreZ, int reach, int scale) {
		this.scale = scale;
		this.side = 2 * (reach / scale) + 1;
		this.fromX = centreX - reach / scale * scale - scale / 2;
		this.fromZ = centreZ - reach / scale * scale - scale / 2;
		this.height = new float[side * side];
		this.kind = new byte[side * side];
		this.surface = new byte[side * side];
		Arrays.fill(kind, UNSEEN);
		Arrays.fill(surface, (byte) Surface.NONE.ordinal());
	}

	/**
	 * The country that a way is planned in, for so far around a place: in cells of as many blocks as it
	 * takes for there not to be too many of them, and of more than one, the plan being no more than that.
	 */
	public static Ground far(double x, double z, int reach) {
		return area(x, z, reach, REACH_MOST);
	}

	/** Like {@link #far(double, double, int)}, with an explicit maximum reach for wide recommendation scans. */
	public static Ground area(double x, double z, int reach, int most) {
		int far = Maths.clamp(reach, REACH, Math.max(REACH, most)), scale = 2;
		while (2 * (far / scale) + 1 > CELLS) {
			scale *= 2;
		}
		return new Ground(Maths.floor(x), Maths.floor(z), far, scale);
	}

	/** The country that a way is planned in from one place to another: the two of them, and as much to every side as a way between them may want. */
	public static Ground between(double x, double z, double toX, double toZ) {
		double apart = Math.hypot(toX - x, toZ - z);
		return far((x + toX) / 2, (z + toZ) / 2, (int) Math.min(REACH_MOST, apart / 2 + Math.max(AROUND, apart / 4)));
	}

	public int at(double x, double z) {
		return Maths.clamp(Math.floorDiv(Maths.floor(x) - fromX, scale), 0, side - 1) + Maths.clamp(Math.floorDiv(Maths.floor(z) - fromZ, scale), 0, side - 1) * side;
	}

	/** Whether a place is in it, and this many cells from the edge of it at the least. */
	boolean inside(double x, double z, int edge) {
		int cellX = Math.floorDiv(Maths.floor(x) - fromX, scale), cellZ = Math.floorDiv(Maths.floor(z) - fromZ, scale);
		return cellX >= edge && cellZ >= edge && cellX < side - edge && cellZ < side - edge;
	}

	/** How high the ground is at a place: as its cell is, or between the middles of the cells around it where they are of several blocks. */
	public float level(double x, double z) {
		if (scale == 1) {
			return height[at(x, z)];
		}
		double cellX = Maths.clamp((x - fromX) / scale - 0.5, 0, side - 1.001), cellZ = Maths.clamp((z - fromZ) / scale - 0.5, 0, side - 1.001);
		int cell = (int) cellX + (int) cellZ * side;
		if (kind[cell] == UNSEEN || kind[cell + 1] == UNSEEN || kind[cell + side] == UNSEEN || kind[cell + side + 1] == UNSEEN) {
			return height[at(x, z)];
		}
		return (float) Maths.lerp2(cellX - (int) cellX, cellZ - (int) cellZ, height[cell], height[cell + 1], height[cell + side], height[cell + side + 1]);
	}

	/** Guesses at what of it has not been seen. */
	public boolean[] cached(TerrainSource source, BooleanSupplier cancelled) {
		boolean[] cached = new boolean[kind.length];
		long deadline = System.nanoTime() + 5_000_000_000L;
		// Visit complete 32-block tiles so Voxy copies each vertical section only once per job.
		int endX = (fromX + (side - 1) * scale + scale / 2) >> 5;
		int endZ = (fromZ + (side - 1) * scale + scale / 2) >> 5;
		for (int tz = (fromZ + scale / 2) >> 5; tz <= endZ; tz++) {
			for (int tx = (fromX + scale / 2) >> 5; tx <= endX; tx++) {
				int firstX = Math.max(0, Math.floorDiv((tx << 5) - fromX - scale / 2 + scale - 1, scale));
				int firstZ = Math.max(0, Math.floorDiv((tz << 5) - fromZ - scale / 2 + scale - 1, scale));
				for (int cz = firstZ; cz < side && fromZ + cz * scale + scale / 2 < (tz + 1) * 32; cz++) {
					for (int cx = firstX; cx < side && fromX + cx * scale + scale / 2 < (tx + 1) * 32; cx++) {
						if (cancelled.getAsBoolean() || System.nanoTime() > deadline) return cached;
						int cell = cx + cz * side;
						if (kind[cell] != UNSEEN) continue;
						TerrainSource.Sample sample = source.at(fromX + cx * scale + scale / 2, fromZ + cz * scale + scale / 2, scale);
						if (sample == null || sample.scale() > scale) continue;
						height[cell] = sample.height();
						kind[cell] = (byte) sample.kind().ordinal();
						if (scale > 1 && kind[cell] == TREE) kind[cell] = WOODED;
						surface[cell] = (byte) sample.surface().ordinal();
						cached[cell] = true;
					}
				}
			}
		}
		return cached;
	}

	/** Guesses at what of it has not been seen. */
	public void guess(Guess guess) {
		IntStream.range(0, side).parallel().forEach(cellZ -> {
			for (int cellX = 0; cellX < side; cellX++) {
				if (kind[cellX + cellZ * side] == UNSEEN) {
					guess.at(this, cellX + cellZ * side, fromX + cellX * scale + scale / 2, fromZ + cellZ * scale + scale / 2);
				}
			}
		});
	}

	/** Works out what the ground is like around each cell, from how high it is at each. */
	void look() {
		near = new byte[side * side];
		rough = new float[side * side];
		steep = new float[side * side];
		gradX = new float[side * side];
		gradZ = new float[side * side];
		for (int cell = 0; cell < side * side; cell++) {
			if (kind[cell] != TREE) {
				continue;
			}
			int cellX = cell % side, cellZ = cell / side;
			for (int x = Math.max(0, cellX - 2); x <= Math.min(side - 1, cellX + 2); x++) {
				for (int z = Math.max(0, cellZ - 2); z <= Math.min(side - 1, cellZ + 2); z++) {
					byte far = (byte) Math.max(Math.abs(x - cellX), Math.abs(z - cellZ));
					if (far > 0 && (near[x + z * side] == 0 || near[x + z * side] > far)) {
						near[x + z * side] = far;
					}
				}
			}
		}
		for (int cellZ = 0; cellZ < side; cellZ++) {
			for (int cellX = 0; cellX < side; cellX++) {
				int cell = cellX + cellZ * side;
				if (!open(kind[cell])) {
					continue;
				}
				// A plane by least squares through the five by five cells around this one.
				float middle = height[cell];
				double sum = 0, sumX = 0, sumZ = 0, squares = 0;
				for (int z = -2; z <= 2; z++) {
					for (int x = -2; x <= 2; x++) {
						int beside = cellX + x + (cellZ + z) * side;
						double off = cellX + x < 0 || cellZ + z < 0 || cellX + x >= side || cellZ + z >= side || kind[beside] == UNSEEN ? 0 : height[beside] - middle;
						sum += off;
						sumX += off * x;
						sumZ += off * z;
						squares += off * off;
					}
				}
				double risesX = sumX / 50, risesZ = sumZ / 50;
				gradX[cell] = (float) risesX / scale;
				gradZ[cell] = (float) risesZ / scale;
				steep[cell] = (float) Math.hypot(risesX, risesZ) / scale;
				rough[cell] = (float) Math.sqrt(Math.max(0, squares - sum * sum / 25 - risesX * sumX - risesZ * sumZ) / 25) / scale;
			}
		}
	}

	/** Whether the ground straight across from one cell to another is no worse than this, all of a piece with them, and drops no more than so much for each block that way. */
	boolean straight(int from, int to, float roughest, float steepest, byte nearest, float down) {
		int fromX = from % side, fromZ = from / side, toX = to % side, toZ = to / side;
		int steps = 2 * Math.max(Math.abs(toX - fromX), Math.abs(toZ - fromZ));
		float far = (float) Math.hypot(toX - fromX, toZ - fromZ), wayX = (toX - fromX) / far, wayZ = (toZ - fromZ) / far;
		for (int step = 1; step < steps; step++) {
			float part = (float) step / steps;
			int cell = Maths.floor(Maths.lerp(part, fromX, toX) + 0.5F) + Maths.floor(Maths.lerp(part, fromZ, toZ) + 0.5F) * side;
			if (!open(kind[cell]) || rough[cell] > roughest || steep[cell] > steepest || (near[cell] == 0 ? 0 : 3 - near[cell]) > nearest || -(gradX[cell] * wayX + gradZ[cell] * wayZ) > down
					|| Math.abs(height[cell] - Maths.lerp(part, height[from], height[to])) > RouteFinder.CUT_OFF * scale) {
				return false;
			}
		}
		return true;
	}

	/** Whether a cell is ground to go over: open, or among trees that were not told apart. */
	static boolean open(byte kind) {
		return kind == OPEN || kind == WOODED;
	}
}
