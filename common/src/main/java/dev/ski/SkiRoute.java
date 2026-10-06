package dev.ski;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import org.jetbrains.annotations.Nullable;

import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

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
 */
public final class SkiRoute {
	/** How far around the skier a way down is looked for, in blocks. */
	public static final int REACH = 160;
	/** Less of a way than this, by what it loses in height and by how long it is, is none. */
	private static final double LEAST_DROP = 6, LEAST_LENGTH = 24;

	/** What a block of the way costs, whatever it is like. */
	private static final double LENGTH = 0.03;
	/**
	 * What a block of rough ground costs, for each block that the ground around it is off a plane through it;
	 * and how far off that it is even where it is as smooth as blocks can make a slope.
	 */
	private static final double ROUGH = 0.6, EVEN = 0.25;
	/** What a block of ground costs for being steeper than this, as a drop for each block along. */
	private static final double STEEP = 0.5, STEEPEST = 1;
	/** What a block costs next to a tree, and next but one. */
	private static final double[] NEAR = {0, 0.4, 0.12};
	/** A drop of more than a block costs this for each block more, and there is no going off one of more than this. */
	private static final double FALL = 0.6, FALL_MOST = 3;
	/** What a block costs that is poled along, that is walked, and what each block climbed without the speed for it costs besides. */
	private static final double POLED = 0.35, WALKED = 0.5, CLIMBED = 2.5;
	/** The most that can be stepped up on skis without the speed for it, and at all. */
	private static final double STEP = 0.6, STEP_MOST = 1.01;
	/** The corners of the way are cut for as far as this many blocks, where that leaves the ground this much the same. */
	private static final int CUT = 32;
	private static final double CUT_OFF = 1.5;

	static final byte OPEN = 0, TREE = 1, WET = 2, UNSEEN = 3;
	private static final SkiTerrain.Surface[] SURFACES = SkiTerrain.Surface.values();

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
	private final Ground country;

	private SkiRoute(Ground country, double[] x, double[] z, double speed) {
		this.country = country;
		this.size = x.length;
		this.x = x;
		this.z = z;
		this.ground = new float[size];
		this.slope = new float[size];
		this.speed = new float[size];
		for (int i = 0; i < size; i++) {
			ground[i] = country.height[country.at(x[i], z[i])];
		}
		// The speed, as the search reckoned it, but along the way as it came out.
		double energy = speed * speed / 2, length = 0;
		for (int i = 1; i < size; i++) {
			SkiTerrain.Surface surface = SURFACES[country.surface[country.at(x[i], z[i])]];
			double along = Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]), rise = ground[i] - ground[i - 1];
			energy = glide(energy, surface, along, rise);
			length += along;
			if (!surface.skiable() || energy < surface.push * surface.push / 2) {
				energy = surface.skiable() ? surface.push * surface.push / 2 : 0;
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

	/** How high the ground of the country that the way was found in is at a place, or NaN where that was not seen. */
	public float ground(double x, double z) {
		int i = Mth.floor(x) - country.fromX, j = Mth.floor(z) - country.fromZ;
		return i < 0 || j < 0 || i >= country.side || j >= country.side ? Float.NaN : country.height[i + j * country.side];
	}

	/** What is left of the energy of a skier, which is half the square of their speed, after sliding on. */
	private static double glide(double energy, SkiTerrain.Surface surface, double along, double rise) {
		double speed = Math.sqrt(2 * Math.max(0, energy));
		return energy - SkiPhysics.SLIDE * rise - (surface.friction + SkiPhysics.DRAG * surface.drag * speed * speed * speed) * Math.sqrt(along * along + rise * rise);
	}

	/**
	 * Finds the way down from a place, for a skier who is there going at some speed.
	 *
	 * @return the way, or null if there is none worth the name
	 */
	@Nullable
	public static SkiRoute find(Level level, double x, double y, double z, double speed) {
		Ground country = new Ground(Mth.floor(x), Mth.floor(z));
		country.survey(level, Long.MAX_VALUE);
		return find(country, x, y, z, speed);
	}

	/**
	 * The finding of a way down, a little at a time, for a game that is being played meanwhile. The country
	 * has to be looked at from the thread that the world belongs to, and is, for a few thousandths of a second
	 * at a time; what is made of it then needs nothing of the world, and is worked out elsewhere.
	 */
	public static final class Search {
		private final Ground country;
		private final double x, y, z, speed;
		@Nullable
		private CompletableFuture<SkiRoute> found;

		public Search(double x, double y, double z, double speed) {
			this.country = new Ground(Mth.floor(x), Mth.floor(z));
			this.x = x;
			this.y = y;
			this.z = z;
			this.speed = speed;
		}

		/** Goes on with it, looking at the country for no longer than this many nanoseconds, and says whether it is done. */
		public boolean look(Level level, long nanos) {
			if (found == null) {
				if (!country.survey(level, System.nanoTime() + nanos)) {
					return false;
				}
				found = CompletableFuture.supplyAsync(() -> find(country, x, y, z, speed), Util.backgroundExecutor());
			}
			return found.isDone();
		}

		/** The way, once it is done, or null if there is none worth the name. */
		@Nullable
		public SkiRoute route() {
			return found != null && found.isDone() && !found.isCompletedExceptionally() ? found.join() : null;
		}
	}

	@Nullable
	static SkiRoute find(Ground country, double x, double y, double z, double speed) {
		int side = country.side, start = country.at(x, z);
		float[] height = country.height;
		byte[] kind = country.kind;
		// Not from inside a cave, or from the air: the ground looked at is the top of things.
		if (kind[start] == UNSEEN || Math.abs(height[start] - y) > FALL_MOST) {
			return null;
		}
		kind[start] = OPEN;
		country.look();

		float[] cost = new float[side * side], energy = new float[side * side];
		int[] from = new int[side * side];
		Arrays.fill(cost, Float.POSITIVE_INFINITY);
		cost[start] = 0;
		energy[start] = (float) (speed * speed / 2);
		from[start] = -1;
		Heap heap = new Heap();
		heap.add(0, start);
		int end = start;
		double best = 0;
		while (heap.size > 0) {
			long next = heap.poll();
			int cell = (int) next;
			if (Float.intBitsToFloat((int) (next >>> 32)) > cost[cell]) {
				continue;
			}
			double worth = height[start] - height[cell] - cost[cell];
			if (worth > best) {
				best = worth;
				end = cell;
			}
			int cellX = cell % side, cellZ = cell / side;
			for (int way = 0; way < 8; way++) {
				int stepX = way < 3 ? -1 : way < 5 ? 0 : 1, stepZ = way == 0 || way == 3 || way == 5 ? -1 : way == 1 || way == 6 ? 0 : 1;
				int toX = cellX + stepX, toZ = cellZ + stepZ;
				if (toX < 0 || toZ < 0 || toX >= side || toZ >= side) {
					continue;
				}
				int to = toX + toZ * side;
				double rise = height[to] - height[cell];
				if (kind[to] != OPEN || rise > STEP_MOST || rise < -FALL_MOST - 0.01) {
					continue;
				}
				// No squeezing between two things that stand corner to corner.
				if (stepX != 0 && stepZ != 0 && (kind[cell + stepX] != OPEN || kind[cell + stepZ * side] != OPEN)) {
					continue;
				}
				double along = stepX != 0 && stepZ != 0 ? Mth.SQRT_OF_TWO : 1;
				SkiTerrain.Surface surface = SURFACES[country.surface[to]];
				double costs = cost[cell] + along * (LENGTH + ROUGH * Math.max(0, country.rough[to] - EVEN) + STEEP * Math.max(0, country.steep[to] - STEEPEST)
						+ NEAR[country.near[to]]) + FALL * Math.max(0, -rise - 1);
				double left = glide(energy[cell], surface, along, rise);
				if (!surface.skiable()) {
					costs += WALKED * along + CLIMBED * Math.max(0, rise);
					left = 0;
				} else if (left < surface.push * surface.push / 2) {
					costs += (rise > STEP ? WALKED : POLED) * along + CLIMBED * Math.max(0, rise);
					left = rise > STEP ? 0 : surface.push * surface.push / 2;
				}
				// As it is kept, or what is less by less than that can tell would be less for ever.
				if ((float) costs < cost[to]) {
					cost[to] = (float) costs;
					energy[to] = (float) left;
					from[to] = cell;
					heap.add(cost[to], to);
				}
			}
		}
		if (height[start] - height[end] < LEAST_DROP) {
			return null;
		}

		int count = 0;
		for (int cell = end; cell >= 0; cell = from[cell]) {
			count++;
		}
		int[] cells = new int[count];
		for (int cell = end, i = count - 1; cell >= 0; cell = from[cell], i--) {
			cells[i] = cell;
		}
		if (count < LEAST_LENGTH) {
			return null;
		}

		// From cell to cell the way goes in eight directions and no other. Where the ground is as good straight
		// across from one place on it to another further on, that is the way to go.
		int[] corners = new int[count];
		int cornered = 0;
		corners[cornered++] = 0;
		for (int i = 0; i < count - 1;) {
			int to = i + 1;
			float rough = country.rough[cells[i]], steep = country.steep[cells[i]];
			byte near = country.near[cells[i]];
			float[] roughs = new float[CUT + 1], steeps = new float[CUT + 1];
			byte[] nears = new byte[CUT + 1];
			for (int j = i + 1; j <= Math.min(count - 1, i + CUT); j++) {
				rough = roughs[j - i] = Math.max(rough, country.rough[cells[j]]);
				steep = steeps[j - i] = Math.max(steep, country.steep[cells[j]]);
				near = nears[j - i] = (byte) Math.max(near, country.near[cells[j]] == 0 ? 0 : 3 - country.near[cells[j]]);
			}
			for (int j = Math.min(count - 1, i + CUT); j > i + 1; j--) {
				if (country.straight(cells[i], cells[j], roughs[j - i] + 0.1F, Math.max(steeps[j - i], (float) STEEPEST), nears[j - i])) {
					to = j;
					break;
				}
			}
			corners[cornered++] = to;
			i = to;
		}

		// A point to a block along that, and its corners rounded.
		double[] pointX = new double[count * 2], pointZ = new double[count * 2];
		int points = 0;
		for (int corner = 0; corner < cornered - 1; corner++) {
			int a = cells[corners[corner]], b = cells[corners[corner + 1]];
			double fromX = a % side + 0.5, fromZ = a / side + 0.5, toX = b % side + 0.5, toZ = b / side + 0.5;
			int steps = Math.max(1, (int) Math.round(Math.hypot(toX - fromX, toZ - fromZ)));
			for (int step = 0; step < steps; step++) {
				pointX[points] = Mth.lerp((double) step / steps, fromX, toX);
				pointZ[points++] = Mth.lerp((double) step / steps, fromZ, toZ);
			}
		}
		pointX[points] = end % side + 0.5;
		pointZ[points++] = end / side + 0.5;
		pointX = Arrays.copyOf(pointX, points);
		pointZ = Arrays.copyOf(pointZ, points);
		for (int pass = 0; pass < 4; pass++) {
			double beforeX = pointX[0], beforeZ = pointZ[0];
			for (int i = 1; i < points - 1; i++) {
				double roundX = (beforeX + 2 * pointX[i] + pointX[i + 1]) / 4, roundZ = (beforeZ + 2 * pointZ[i] + pointZ[i + 1]) / 4;
				beforeX = pointX[i];
				beforeZ = pointZ[i];
				int cell = Mth.floor(roundX) + Mth.floor(roundZ) * side;
				// Not round a corner that is there for something to be gone around.
				if (kind[cell] == OPEN && country.near[cell] != 1) {
					pointX[i] = roundX;
					pointZ[i] = roundZ;
				}
			}
		}
		for (int i = 0; i < points; i++) {
			pointX[i] += country.fromX;
			pointZ[i] += country.fromZ;
		}
		return new SkiRoute(country, pointX, pointZ, speed);
	}

	/** The country that a way is looked for in, a cell to a block. */
	static final class Ground {
		final int side, fromX, fromZ;
		/** How high the top of the ground is, where that has been seen. */
		final float[] height;
		/** What is to be said of each cell as a place to ski, and which {@link SkiTerrain.Surface} it has. */
		final byte[] kind, surface;
		/** Whether a cell is next to a tree, 1, or next but one, 2. */
		byte[] near;
		/** How far, in blocks, the ground around a cell is off a plane through it, and how steep that plane is. */
		float[] rough, steep;
		/** How many of its chunks have been looked at. */
		private int surveyed;

		/** The country for as far as a way is looked for around a place: nothing is known of it until it has been looked at. */
		Ground(int centreX, int centreZ) {
			this.side = 2 * REACH + 1;
			this.fromX = centreX - REACH;
			this.fromZ = centreZ - REACH;
			this.height = new float[side * side];
			this.kind = new byte[side * side];
			this.surface = new byte[side * side];
			Arrays.fill(kind, UNSEEN);
			Arrays.fill(surface, (byte) SkiTerrain.Surface.NONE.ordinal());
		}

		int at(double x, double z) {
			return Mth.clamp(Mth.floor(x) - fromX, 0, side - 1) + Mth.clamp(Mth.floor(z) - fromZ, 0, side - 1) * side;
		}

		/**
		 * Looks at the country as far as it is there to be seen, a chunk at a time, until all of it has been or
		 * the time is up.
		 *
		 * @return whether all of it has been
		 */
		boolean survey(Level level, long until) {
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			BlockState air = Blocks.AIR.defaultBlockState();
			int bottom = level.getMinBuildHeight(), across = (fromX + side - 1 >> 4) - (fromX >> 4) + 1, down = (fromZ + side - 1 >> 4) - (fromZ >> 4) + 1;
			for (; surveyed < across * down; surveyed++) {
				if (System.nanoTime() > until) {
					return false;
				}
				int chunkX = (fromX >> 4) + surveyed % across, chunkZ = (fromZ >> 4) + surveyed / across;
				ChunkAccess chunk = level.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
				if (chunk == null) {
					continue;
				}
				for (int blockX = Math.max(fromX, chunkX << 4); blockX <= Math.min(fromX + side - 1, (chunkX << 4) + 15); blockX++) {
					for (int blockZ = Math.max(fromZ, chunkZ << 4); blockZ <= Math.min(fromZ + side - 1, (chunkZ << 4) + 15); blockZ++) {
						int cell = blockX - fromX + (blockZ - fromZ) * side;
						// Down through what snow lies on top, and through the trees, to what they stand on.
						BlockState above = air;
						int roof = Integer.MAX_VALUE;
						boolean trunk = false;
						for (int blockY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ) + 2; blockY >= bottom; blockY--) {
							BlockState state = chunk.getBlockState(pos.set(blockX, blockY, blockZ));
							if (state.isAir()) {
								above = state;
								continue;
							}
							if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
								roof = blockY;
								trunk |= state.is(BlockTags.LOGS);
								above = air;
								continue;
							}
							if (!state.getFluidState().isEmpty()) {
								height[cell] = blockY + 1;
								kind[cell] = WET;
								break;
							}
							VoxelShape shape = state.is(Blocks.POWDER_SNOW) ? Shapes.block() : state.getCollisionShape(level, pos);
							if (shape.isEmpty()) {
								above = state;
								continue;
							}
							SkiTerrain.Surface lying = SkiTerrain.surface(above);
							height[cell] = (float) (blockY + shape.max(Direction.Axis.Y));
							surface[cell] = (byte) (lying != SkiTerrain.Surface.NONE ? lying : SkiTerrain.surface(state)).ordinal();
							// A trunk is in the way, and so are branches with no room to stand under them.
							kind[cell] = trunk || roof < blockY + 3 ? TREE : OPEN;
							break;
						}
					}
				}
			}
			return true;
		}

		/** Works out what the ground is like around each cell, from how high it is at each. */
		void look() {
			near = new byte[side * side];
			rough = new float[side * side];
			steep = new float[side * side];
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
					if (kind[cell] != OPEN) {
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
					double gradX = sumX / 50, gradZ = sumZ / 50;
					steep[cell] = (float) Math.hypot(gradX, gradZ);
					rough[cell] = (float) Math.sqrt(Math.max(0, squares - sum * sum / 25 - gradX * sumX - gradZ * sumZ) / 25);
				}
			}
		}

		/** Whether the ground straight across from one cell to another is no worse than this, and all of a piece with them. */
		boolean straight(int from, int to, float roughest, float steepest, byte nearest) {
			int fromX = from % side, fromZ = from / side, toX = to % side, toZ = to / side;
			int steps = 2 * Math.max(Math.abs(toX - fromX), Math.abs(toZ - fromZ));
			for (int step = 1; step < steps; step++) {
				float part = (float) step / steps;
				int cell = Mth.floor(Mth.lerp(part, fromX, toX) + 0.5F) + Mth.floor(Mth.lerp(part, fromZ, toZ) + 0.5F) * side;
				if (kind[cell] != OPEN || rough[cell] > roughest || steep[cell] > steepest || (near[cell] == 0 ? 0 : 3 - near[cell]) > nearest
						|| Math.abs(height[cell] - Mth.lerp(part, height[from], height[to])) > CUT_OFF) {
					return false;
				}
			}
			return true;
		}
	}

	/** Cells by what it costs to get to them, the cheapest first: the cost above the cell in a long, as neither is ever less than nothing. */
	private static final class Heap {
		long[] items = new long[4096];
		int size;

		void add(float cost, int cell) {
			if (size == items.length) {
				items = Arrays.copyOf(items, size * 2);
			}
			long item = (long) Float.floatToIntBits(cost) << 32 | cell;
			int at = size++;
			while (at > 0 && items[at - 1 >> 1] > item) {
				items[at] = items[at - 1 >> 1];
				at = at - 1 >> 1;
			}
			items[at] = item;
		}

		long poll() {
			long first = items[0], last = items[--size];
			int at = 0;
			while (2 * at + 1 < size) {
				int child = 2 * at + 1;
				if (child + 1 < size && items[child + 1] < items[child]) {
					child++;
				}
				if (items[child] >= last) {
					break;
				}
				items[at] = items[child];
				at = child;
			}
			items[at] = last;
			return first;
		}
	}
}
