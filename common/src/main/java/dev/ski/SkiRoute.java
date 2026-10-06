package dev.ski;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.IntStream;

import org.jetbrains.annotations.Nullable;

import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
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
 *
 * <p>Near the skier the country is looked at block by block, by the client that has it before it. A way that
 * is to go further than that is planned by the server, in country cut into cells of several blocks: what of
 * it is there is looked at, and the rest guessed at from what the world is made out of. The way through what
 * is near is then found to where the plan leaves it, and the plan is the rest of the way.
 */
public final class SkiRoute {
	/** How far around the skier the country is looked at block by block, in blocks. */
	public static final int REACH = 160;
	/** The furthest that a way is planned, and how many cells across the country that it is planned in is cut into at the most. */
	public static final int REACH_MOST = 4096;
	private static final int CELLS = 513;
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
	/** What a block costs next to a tree, and next but one; and what one costs among trees that were not told apart. */
	private static final double[] NEAR = {0, 0.4, 0.12};
	private static final double AMONG = 0.1;
	/** How many cells of several blocks from where the skier is the ground is taken to be good enough, whatever it looks like. */
	private static final int STOOD = 2;
	/**
	 * A drop of more than a block costs this for each block more, and there is no going off one of more than
	 * this; nor, where the country is in cells of several blocks, down what drops more than this for each block
	 * along, which is as like as not a cliff.
	 */
	private static final double FALL = 0.6, FALL_MOST = 3, FALL_AWAY = 2;
	/** What a block costs that is poled along, that is walked, and what each block climbed without the speed for it costs besides. */
	private static final double POLED = 0.35, WALKED = 0.5, CLIMBED = 2.5;
	/** The most that can be stepped up on skis without the speed for it, and at all. */
	private static final double STEP = 0.6, STEP_MOST = 1.01;
	/** The corners of the way are cut for as far as this many cells, where that leaves the ground this much the same. */
	private static final int CUT = 32;
	private static final double CUT_OFF = 1.5;

	/** A plan is of no use to a skier who is further from it than this. */
	private static final double OFF_PLAN = 96;
	/**
	 * A plan is joined where it comes this near the edge of what was looked at, or as many points back along
	 * it at a time as it takes to find a place that can be got to; which is to be this many points on from
	 * the skier at the least, and may be this many cells off the plan.
	 */
	private static final int EDGE = 8, BACK = 4, ON = 16, BESIDE = 3;
	/** Ground that is guessed at comes out this much lower than it is, taken all in all. */
	private static final float GUESSED_LOW = 2;
	/** Where a plan is joined its ground is taken to be as high as what was seen there, and less so for this many points on. */
	private static final int SETTLES = 64;
	/** For how long at a time, in nanoseconds, a server looks at the country for a plan. */
	private static final long SLICE = 3_000_000;

	/** Open ground, a tree, water, what has not been seen, and trees that were not told apart: ground among them is open, at a price. */
	static final byte OPEN = 0, TREE = 1, WET = 2, UNSEEN = 3, WOODED = 4;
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
	/** How many of its points, from the first, are over ground that was looked at block by block; the rest are as they were planned. */
	public final int seen;
	/** Whether there was a plan for it to go by, and it could not: the skier is far from that, or there is no getting to it. */
	public final boolean lost;
	/** Which {@link SkiTerrain.Surface} is under each point. */
	final byte[] surface;
	@Nullable
	private final Ground country;

	private SkiRoute(@Nullable Ground country, double[] x, double[] z, float[] ground, byte[] surface, int seen, boolean lost, double speed) {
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
			SkiTerrain.Surface under = SURFACES[surface[i]];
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
	public static SkiRoute of(double[] x, double[] z, float[] ground, byte[] surface) {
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
				pointX[points] = Mth.lerp(part, x[i - 1], x[i]);
				pointZ[points] = Mth.lerp(part, z[i - 1], z[i]);
				grounds[points] = (float) Mth.lerp(part, ground[i - 1], ground[i]);
				surfaces[points++] = surface[i - 1];
			}
		}
		pointX[points] = x[x.length - 1];
		pointZ[points] = z[x.length - 1];
		grounds[points] = ground[x.length - 1];
		surfaces[points] = surface[x.length - 1];
		return new SkiRoute(null, pointX, pointZ, grounds, surfaces, 0, false, 0);
	}

	/** How high the ground that was looked at block by block for the way is at a place, or NaN where that was not seen. */
	public float ground(double x, double z) {
		if (country == null) {
			return Float.NaN;
		}
		int i = Mth.floor(x) - country.fromX, j = Mth.floor(z) - country.fromZ;
		return i < 0 || j < 0 || i >= country.side || j >= country.side || country.kind[i + j * country.side] == UNSEEN ? Float.NaN : country.height[i + j * country.side];
	}

	/** How high the ground is at a place in the world, or NaN where the world is not there to be seen. */
	public static float ground(Level level, double x, double z) {
		int blockX = Mth.floor(x), blockZ = Mth.floor(z);
		ChunkAccess chunk = level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4);
		float[] height = new float[1];
		byte[] kind = {UNSEEN}, surface = new byte[1];
		if (chunk != null) {
			scan(level, chunk, new BlockPos.MutableBlockPos(), blockX, blockZ, height, kind, surface, 0);
		}
		return kind[0] == UNSEEN ? Float.NaN : height[0];
	}

	/** Which of its points, of those from one to another, is the nearest to a place. */
	public int nearest(double x, double z, int from, int to) {
		int nearest = from;
		double least = Double.MAX_VALUE;
		for (int i = from; i <= to; i++) {
			double away = Mth.lengthSquared(this.x[i] - x, this.z[i] - z);
			if (away < least) {
				least = away;
				nearest = i;
			}
		}
		return nearest;
	}

	/** What is left of the energy of a skier, which is half the square of their speed, after sliding on. */
	private static double glide(double energy, SkiTerrain.Surface surface, double along, double rise) {
		double speed = Math.sqrt(2 * Math.max(0, energy));
		return energy - SkiPhysics.SLIDE * rise - (surface.friction + SkiPhysics.DRAG * surface.drag * speed * speed * speed) * Math.sqrt(along * along + rise * rise);
	}

	/**
	 * Plans a way down from a place for as far as is asked, for a skier who is there going at some speed: to
	 * be called by the server, from the thread that the world belongs to. What of the country is there is
	 * looked at from that thread, a little at a time; the rest of it is guessed at, and the way found, elsewhere.
	 *
	 * @param later runs what it is given on the thread that the world belongs to, some time after this
	 * @return what will be the way, or null if there is none worth the name
	 */
	public static CompletableFuture<SkiRoute> plan(ServerLevel level, double x, double y, double z, double speed, int reach, Executor later) {
		Ground country = Ground.far(x, z, reach);
		Guess guess = Guess.of(level);
		CompletableFuture<SkiRoute> planned = new CompletableFuture<>();
		new Runnable() {
			@Override
			public void run() {
				if (!country.survey(level, System.nanoTime() + SLICE)) {
					later.execute(this);
					return;
				}
				CompletableFuture.supplyAsync(() -> {
					if (guess != null) {
						country.guess(guess);
					}
					return find(country, x, y, z, speed, null);
				}, Util.backgroundExecutor()).whenComplete((route, thrown) -> {
					if (thrown != null) {
						Ski.LOGGER.error("No way down could be planned", thrown);
					}
					planned.complete(route);
				});
			}
		}.run();
		return planned;
	}

	/**
	 * The finding of a way down through the country near a skier, a little at a time, for a game that is being
	 * played meanwhile. The country has to be looked at from the thread that the world belongs to, and is, for
	 * a few thousandths of a second at a time; what is made of it then needs nothing of the world, and is
	 * worked out elsewhere.
	 */
	public static final class Search {
		private final Ground country;
		private final double x, y, z, speed;
		@Nullable
		private final SkiRoute plan;
		@Nullable
		private CompletableFuture<SkiRoute> found;

		/**
		 * @param reach how far around the place to look, which is no further than {@link #REACH}
		 * @param plan  the way that was planned from hereabouts, to be joined where it leaves what is looked at, or null
		 */
		public Search(double x, double y, double z, double speed, int reach, @Nullable SkiRoute plan) {
			this.country = new Ground(Mth.floor(x), Mth.floor(z), Math.min(reach, REACH), 1);
			this.x = x;
			this.y = y;
			this.z = z;
			this.speed = speed;
			this.plan = plan;
		}

		/** Goes on with it, looking at the country for no longer than this many nanoseconds, and says whether it is done. */
		public boolean look(Level level, long nanos) {
			if (found == null) {
				if (!country.survey(level, System.nanoTime() + nanos)) {
					return false;
				}
				found = CompletableFuture.supplyAsync(() -> find(country, x, y, z, speed, plan), Util.backgroundExecutor());
			}
			return found.isDone();
		}

		/** The way, once it is done, or null if there is none worth the name. */
		@Nullable
		public SkiRoute route() {
			return found != null && found.isDone() && !found.isCompletedExceptionally() ? found.join() : null;
		}
	}

	private static boolean open(byte kind) {
		return kind == OPEN || kind == WOODED;
	}

	/**
	 * Finds the way down through a country from a place in it, for a skier who is there going at some speed.
	 *
	 * @param plan a way that was planned from hereabouts and goes on out of this country, to be joined where
	 *             it does, or null for the way to end where it is best ended
	 * @return the way, or null if there is none worth the name
	 */
	@Nullable
	static SkiRoute find(Ground country, double x, double y, double z, double speed, @Nullable SkiRoute plan) {
		int side = country.side, scale = country.scale, start = country.at(x, z);
		float[] height = country.height;
		byte[] kind = country.kind;
		if (scale > 1) {
			// The skier is somewhere in the cell, and it is from where they are that the way goes down.
			height[start] = (float) y;
		} else if (kind[start] == UNSEEN || Math.abs(height[start] - y) > FALL_MOST) {
			// Not from inside a cave, or from the air: the ground looked at is the top of things.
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
				// A cell of several blocks is as so many steps, each of which may be as high as a step may.
				double rise = height[to] - height[cell];
				if (!open(kind[to]) || rise > STEP_MOST * scale || rise < (scale > 1 ? -FALL_AWAY * scale : -FALL_MOST - 0.01)) {
					continue;
				}
				// No squeezing between two things that stand corner to corner.
				if (stepX != 0 && stepZ != 0 && (!open(kind[cell + stepX]) || !open(kind[cell + stepZ * side]))) {
					continue;
				}
				double along = (stepX != 0 && stepZ != 0 ? Mth.SQRT_OF_TWO : 1) * scale;
				SkiTerrain.Surface surface = SURFACES[country.surface[to]];
				// In cells of several blocks, what the ground is like where the skier stands is what it is like for
				// some way off to every side, which may be over the edge of what they stand on: and they are there
				// already, and the way from there is looked for block by block when it comes to it.
				boolean stood = scale > 1 && Math.abs(toX - start % side) <= STOOD && Math.abs(toZ - start / side) <= STOOD;
				double costs = cost[cell] + along * (LENGTH + (stood ? 0 : ROUGH * Math.max(0, country.rough[to] - EVEN) + STEEP * Math.max(0, country.steep[to] - STEEPEST))
						+ NEAR[country.near[to]] + (kind[to] == WOODED ? AMONG : 0)) + FALL * Math.max(0, -rise - scale);
				double left = glide(energy[cell], surface, along, rise);
				if (!surface.skiable()) {
					costs += WALKED * along + CLIMBED * Math.max(0, rise);
					left = 0;
				} else if (left < surface.push * surface.push / 2) {
					costs += (rise > STEP * scale ? WALKED : POLED) * along + CLIMBED * Math.max(0, rise);
					left = rise > STEP * scale ? 0 : surface.push * surface.push / 2;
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

		// With a plan that goes on out of this country, the way is to where it does; or to where, short of that,
		// there is any getting to it. A plan that ends in this country is gone by to its end as well, unless there
		// is as low a place to be got to that is worth the going for itself: what was worth setting out for from
		// the top is not to be thought better of half way down, at the foot of the one rise in it.
		int join = -1;
		boolean lost = false;
		if (plan != null) {
			int nearest = plan.nearest(x, z, 0, plan.size - 1);
			if (Mth.lengthSquared(plan.x[nearest] - x, plan.z[nearest] - z) > OFF_PLAN * OFF_PLAN) {
				lost = true;
			} else {
				int out = nearest, joined = -1;
				while (out + 1 < plan.size && country.inside(plan.x[out + 1], plan.z[out + 1], EDGE)) {
					out++;
				}
				for (int point = out; point > nearest + ON && join < 0; point -= BACK) {
					int middle = country.at(plan.x[point], plan.z[point]);
					float cheapest = Float.POSITIVE_INFINITY;
					for (int toZ = Math.max(0, middle / side - BESIDE); toZ <= Math.min(side - 1, middle / side + BESIDE); toZ++) {
						for (int toX = Math.max(0, middle % side - BESIDE); toX <= Math.min(side - 1, middle % side + BESIDE); toX++) {
							if (cost[toX + toZ * side] < cheapest) {
								cheapest = cost[toX + toZ * side];
								joined = toX + toZ * side;
								join = point;
							}
						}
					}
				}
				if (out + 1 < plan.size) {
					lost = join < 0;
				} else if (join >= 0 && best > 0 && height[end] <= height[joined]) {
					join = -1;
				}
				if (join >= 0) {
					end = joined;
				}
			}
		}
		if (join < 0 && height[start] - height[end] < LEAST_DROP) {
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

		// From cell to cell the way goes in eight directions and no other. Where the ground is as good straight
		// across from one place on it to another further on, that is the way to go.
		int[] corners = new int[count];
		int cornered = 0;
		corners[cornered++] = 0;
		float[] roughs = new float[CUT + 1], steeps = new float[CUT + 1];
		byte[] nears = new byte[CUT + 1];
		for (int i = 0; i < count - 1;) {
			int to = i + 1;
			float rough = country.rough[cells[i]], steep = country.steep[cells[i]];
			byte near = country.near[cells[i]];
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
		double[] pointX = new double[(count * 2 + 1) * scale], pointZ = new double[(count * 2 + 1) * scale];
		int points = 0;
		for (int corner = 0; corner < cornered - 1; corner++) {
			int a = cells[corners[corner]], b = cells[corners[corner + 1]];
			double fromX = a % side + 0.5, fromZ = a / side + 0.5, toX = b % side + 0.5, toZ = b / side + 0.5;
			int steps = Math.max(1, (int) Math.round(Math.hypot(toX - fromX, toZ - fromZ) * scale));
			for (int step = 0; step < steps; step++) {
				pointX[points] = Mth.lerp((double) step / steps, fromX, toX);
				pointZ[points++] = Mth.lerp((double) step / steps, fromZ, toZ);
			}
		}
		pointX[points] = end % side + 0.5;
		pointZ[points++] = end / side + 0.5;
		for (int pass = 0; pass < 4 * scale * scale; pass++) {
			double beforeX = pointX[0], beforeZ = pointZ[0];
			for (int i = 1; i < points - 1; i++) {
				double roundX = (beforeX + 2 * pointX[i] + pointX[i + 1]) / 4, roundZ = (beforeZ + 2 * pointZ[i] + pointZ[i + 1]) / 4;
				beforeX = pointX[i];
				beforeZ = pointZ[i];
				int cell = Mth.floor(roundX) + Mth.floor(roundZ) * side;
				// Not round a corner that is there for something to be gone around.
				if (open(kind[cell]) && country.near[cell] != 1) {
					pointX[i] = roundX;
					pointZ[i] = roundZ;
				}
			}
		}

		// And the rest of the plan after it, from where that was joined.
		int planned = join < 0 ? 0 : plan.size - 1 - join;
		double[] wayX = new double[points + planned], wayZ = new double[points + planned];
		float[] ground = new float[points + planned];
		byte[] surface = new byte[points + planned];
		for (int i = 0; i < points; i++) {
			wayX[i] = country.fromX + pointX[i] * scale;
			wayZ[i] = country.fromZ + pointZ[i] * scale;
			ground[i] = country.level(wayX[i], wayZ[i]);
			surface[i] = country.surface[country.at(wayX[i], wayZ[i])];
		}
		if (planned > 0) {
			System.arraycopy(plan.x, join + 1, wayX, points, planned);
			System.arraycopy(plan.z, join + 1, wayZ, points, planned);
			System.arraycopy(plan.surface, join + 1, surface, points, planned);
			// It was planned over ground that was for the most part guessed at.
			float higher = ground[points - 1] - plan.ground[join];
			for (int i = 0; i < planned; i++) {
				ground[points + i] = plan.ground[join + 1 + i] + higher * Math.max(0, 1 - (i + 1F) / SETTLES);
			}
		}
		SkiRoute route = new SkiRoute(scale == 1 ? country : null, wayX, wayZ, ground, surface, scale == 1 ? points : 0, lost, speed);
		return route.drop < LEAST_DROP || route.length < LEAST_LENGTH ? null : route;
	}

	/**
	 * Looks down a column of the world for the ground: through what snow lies on top, and through the trees, to
	 * what they stand on. What it finds is put down for a cell, of which nothing is said if there is no ground.
	 */
	private static void scan(Level level, ChunkAccess chunk, BlockPos.MutableBlockPos pos, int blockX, int blockZ, float[] height, byte[] kind, byte[] surface, int cell) {
		BlockState air = Blocks.AIR.defaultBlockState(), above = air;
		int roof = Integer.MAX_VALUE;
		boolean trunk = false;
		for (int blockY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ) + 2, bottom = level.getMinBuildHeight(); blockY >= bottom; blockY--) {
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
				return;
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
			return;
		}
	}

	/** The country that a way is looked for in: cut into cells of a block, or of several, each of which is looked at in the middle. */
	static final class Ground {
		/** How many cells there are to a side, the block that the first is from, and how many blocks there are to the side of a cell. */
		final int side, fromX, fromZ, scale;
		/** How high the top of the ground is, where that has been seen. */
		final float[] height;
		/** What is to be said of each cell as a place to ski, and which {@link SkiTerrain.Surface} it has. */
		final byte[] kind, surface;
		/** Whether a cell is next to a tree, 1, or next but one, 2. */
		byte[] near;
		/** How far, for each block of a cell, the ground around it is off a plane through it, and how steep that plane is. */
		float[] rough, steep;
		/** How many of its chunks have been looked at. */
		private int surveyed;

		/** The country for so far around a place: nothing is known of it until it has been looked at. */
		Ground(int centreX, int centreZ, int reach, int scale) {
			this.scale = scale;
			this.side = 2 * (reach / scale) + 1;
			this.fromX = centreX - reach / scale * scale - scale / 2;
			this.fromZ = centreZ - reach / scale * scale - scale / 2;
			this.height = new float[side * side];
			this.kind = new byte[side * side];
			this.surface = new byte[side * side];
			Arrays.fill(kind, UNSEEN);
			Arrays.fill(surface, (byte) SkiTerrain.Surface.NONE.ordinal());
		}

		/**
		 * The country that a way is planned in, for so far around a place: in cells of as many blocks as it
		 * takes for there not to be too many of them, and of more than one, the plan being no more than that.
		 */
		static Ground far(double x, double z, int reach) {
			int far = Mth.clamp(reach, REACH, REACH_MOST), scale = 2;
			while (2 * (far / scale) + 1 > CELLS) {
				scale *= 2;
			}
			return new Ground(Mth.floor(x), Mth.floor(z), far, scale);
		}

		int at(double x, double z) {
			return Mth.clamp(Math.floorDiv(Mth.floor(x) - fromX, scale), 0, side - 1) + Mth.clamp(Math.floorDiv(Mth.floor(z) - fromZ, scale), 0, side - 1) * side;
		}

		/** Whether a place is in it, and this many cells from the edge of it at the least. */
		boolean inside(double x, double z, int edge) {
			int cellX = Math.floorDiv(Mth.floor(x) - fromX, scale), cellZ = Math.floorDiv(Mth.floor(z) - fromZ, scale);
			return cellX >= edge && cellZ >= edge && cellX < side - edge && cellZ < side - edge;
		}

		/** How high the ground is at a place: as its cell is, or between the middles of the cells around it where they are of several blocks. */
		float level(double x, double z) {
			if (scale == 1) {
				return height[at(x, z)];
			}
			double cellX = Mth.clamp((x - fromX) / scale - 0.5, 0, side - 1.001), cellZ = Mth.clamp((z - fromZ) / scale - 0.5, 0, side - 1.001);
			int cell = (int) cellX + (int) cellZ * side;
			if (kind[cell] == UNSEEN || kind[cell + 1] == UNSEEN || kind[cell + side] == UNSEEN || kind[cell + side + 1] == UNSEEN) {
				return height[at(x, z)];
			}
			return (float) Mth.lerp2(cellX - (int) cellX, cellZ - (int) cellZ, height[cell], height[cell + 1], height[cell + side], height[cell + side + 1]);
		}

		/**
		 * Looks at the country as far as it is there to be seen, a chunk at a time, until all of it has been or
		 * the time is up.
		 *
		 * @return whether all of it has been
		 */
		boolean survey(Level level, long until) {
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			int across = (fromX + side * scale - 1 >> 4) - (fromX >> 4) + 1, down = (fromZ + side * scale - 1 >> 4) - (fromZ >> 4) + 1;
			for (; surveyed < across * down; surveyed++) {
				if (System.nanoTime() > until) {
					return false;
				}
				int chunkX = (fromX >> 4) + surveyed % across, chunkZ = (fromZ >> 4) + surveyed / across;
				ChunkAccess chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
				if (chunk == null) {
					continue;
				}
				for (int cellX = Math.max(0, Math.floorDiv((chunkX << 4) - fromX - scale / 2 + scale - 1, scale)); cellX < side && fromX + cellX * scale + scale / 2 <= (chunkX << 4) + 15; cellX++) {
					for (int cellZ = Math.max(0, Math.floorDiv((chunkZ << 4) - fromZ - scale / 2 + scale - 1, scale)); cellZ < side && fromZ + cellZ * scale + scale / 2 <= (chunkZ << 4) + 15; cellZ++) {
						int cell = cellX + cellZ * side;
						scan(level, chunk, pos, fromX + cellX * scale + scale / 2, fromZ + cellZ * scale + scale / 2, height, kind, surface, cell);
						// One tree does not close a cell of several blocks.
						if (scale > 1 && kind[cell] == TREE) {
							kind[cell] = WOODED;
						}
					}
				}
			}
			return true;
		}

		/** Guesses at what of it has not been seen. */
		void guess(Guess guess) {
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
					double gradX = sumX / 50, gradZ = sumZ / 50;
					steep[cell] = (float) Math.hypot(gradX, gradZ) / scale;
					rough[cell] = (float) Math.sqrt(Math.max(0, squares - sum * sum / 25 - gradX * sumX - gradZ * sumZ) / 25) / scale;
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
				if (!open(kind[cell]) || rough[cell] > roughest || steep[cell] > steepest || (near[cell] == 0 ? 0 : 3 - near[cell]) > nearest
						|| Math.abs(height[cell] - Mth.lerp(part, height[from], height[to])) > CUT_OFF * scale) {
					return false;
				}
			}
			return true;
		}
	}

	/**
	 * What can be told of ground that is not there to be looked at, from what the world is made out of: how
	 * high the land was meant to be before it was cut into and built up, which is within a few blocks of how
	 * high it is for the most part, and what grows there and whether snow lies. It can be asked from any thread.
	 */
	static final class Guess {
		/** How deep in the ground a place is meant to be, and how much less so it is for each block up. */
		private final DensityFunction depth;
		private final double shallower;
		private final BiomeSource biomes;
		private final Climate.Sampler climate;
		private final int sea, bottom, top;

		private Guess(DensityFunction depth, double shallower, BiomeSource biomes, Climate.Sampler climate, int sea, int bottom, int top) {
			this.depth = depth;
			this.shallower = shallower;
			this.biomes = biomes;
			this.climate = climate;
			this.sea = sea;
			this.bottom = bottom;
			this.top = top;
		}

		/** What can be told of a world, or null if it is not of the kind that anything can: one that is not made of noise, or that has a roof. */
		@Nullable
		static Guess of(ServerLevel level) {
			ChunkGenerator generator = level.getChunkSource().getGenerator();
			if (!(generator instanceof NoiseBasedChunkGenerator) || level.dimensionType().hasCeiling()) {
				return null;
			}
			RandomState random = level.getChunkSource().randomState();
			DensityFunction depth = random.router().depth();
			double shallower = (depth.compute(new DensityFunction.SinglePointContext(0, 0, 0)) - depth.compute(new DensityFunction.SinglePointContext(0, 128, 0))) / 128;
			if (!(shallower > 1.0E-6)) {
				return null;
			}
			return new Guess(depth, shallower, generator.getBiomeSource(), random.sampler(), level.getSeaLevel(), level.getMinBuildHeight(), level.getMaxBuildHeight());
		}

		/** Puts down for a cell what the block that it is looked at in is likely to be. */
		void at(Ground country, int cell, int x, int z) {
			double high = depth.compute(new DensityFunction.SinglePointContext(x, 0, z)) / shallower + GUESSED_LOW;
			if (!(high > bottom && high < top)) {
				return;
			}
			BlockPos pos = new BlockPos(x, Mth.floor(Math.max(high, sea)), z);
			Holder<Biome> biome = biomes.getNoiseBiome(x >> 2, pos.getY() >> 2, z >> 2, climate);
			boolean cold = biome.value().coldEnoughToSnow(pos);
			if (high < sea) {
				// Water, with ice on it where it is cold enough.
				country.height[cell] = sea;
				country.kind[cell] = cold ? OPEN : WET;
				country.surface[cell] = (byte) SkiTerrain.Surface.ICE.ordinal();
				return;
			}
			country.height[cell] = (float) high;
			country.kind[cell] = biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE) ? WOODED : OPEN;
			country.surface[cell] = (byte) (cold ? SkiTerrain.Surface.SNOW
					: !biome.value().hasPrecipitation() || biome.is(BiomeTags.IS_BEACH) || biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE) ? SkiTerrain.Surface.NONE
							: SkiTerrain.Surface.GRASS).ordinal();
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
