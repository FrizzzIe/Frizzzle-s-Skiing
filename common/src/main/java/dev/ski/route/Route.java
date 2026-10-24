package dev.ski.route;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import dev.ski.Ski;
import dev.ski.compat.WorldGenCompat;
import dev.ski.map.MapPrediction;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.rider.Physics;
import dev.ski.terrain.Observations;
import dev.ski.terrain.Terrain;
import dev.ski.terrain.TerrainSource;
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
public final class Route {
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
	/** And what one costs for being steeper than the skier would have the way be, whichever way that goes over it. */
	private static final double SLOPED = 0.06;
	/** What a block costs next to a tree, and next but one; and what one costs among trees that were not told apart. */
	private static final double[] NEAR = {0, 0.4, 0.12};
	private static final double AMONG = 0.1;
	/**
	 * What a block of the way costs for each block that it drops over a block along more than the skier would
	 * have it: by how the ground lies taken all in all, and not step by step.
	 */
	private static final double DOWN = 0.6;
	/**
	 * What it costs a way that goes across a slope to turn and go back across it the other way. It is going
	 * across where the ground falls away to one side of it by this much for each block along, and by this much
	 * of what it falls away ahead.
	 */
	private static final double TURN = 0.8, SIDED = 0.15, SIDED_OF = 0.3;
	/** How much a way may drop for each block along before that is held against it, where nothing else is said. */
	public static final float GENTLE = 1 / 3F;
	/** Ground is to be this much of as steep as that for a way across it to be looked for at a slant. */
	private static final double ACROSS = 0.8;
	/** A corner is not cut where that makes the way this much steeper than it was, or than it may be. */
	private static final float CUT_STEEPER = 0.05F;
	/** What each block costs that a way stops short of where it was to go. */
	private static final double TOWARDS = 0.5;
	/** How many cells of several blocks from where the skier is the ground is taken to be good enough, whatever it looks like. */
	private static final int STOOD = 2;
	/**
	 * A drop of more than a block costs this for each block more, and there is no going off one of more than
	 * this; nor, where the country is in cells of several blocks, down what drops more than this for each block
	 * along, which is as like as not a cliff.
	 */
	private static final double FALL = 1, FALL_MOST = 3, FALL_AWAY = 2;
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
	/**
	 * Whether whoever plays here has the map open to look over, and would sooner have it drawn than have the
	 * game run smoothly behind it: the country is looked at then for {@link #HURRIED} at a time, however little
	 * was asked for. It is the game that is played here that says so, to itself and to a server that it runs;
	 * one that runs for others is never told, and keeps to what it was asked.
	 */
	public static volatile boolean hurried;
	/**
	 * For how long at a time, in nanoseconds, the country is looked at behind an open map: most of a tick,
	 * and not all of one, or ticks would fall behind each other and the map itself could not be closed.
	 */
	private static final long HURRIED = 30_000_000;
	/** A way from one place to another is planned in the country between them and this far to every side of them at the least, in blocks. */
	private static final int AROUND = 96;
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
	private static final Terrain.Surface[] SURFACES = Terrain.Surface.values();

	/** The eight steps from a cell to one next to it. */
	static final int[] STEP_X = {-1, -1, -1, 0, 0, 1, 1, 1}, STEP_Z = {-1, 0, 1, -1, 1, -1, 0, 1};
	/** A way may go on from a cell one cell this way and this many that, which are the directions between those. */
	private static final int[] SLANTS = {2, 3, 4, 6};
	private static final int MOVES = 8 + 8 * SLANTS.length;
	/** For each of the moves that there are from a cell: the steps that it is made in, which way it goes, and how far. */
	static final byte[][] STEPS = new byte[MOVES][];
	static final double[] MOVE_X = new double[MOVES], MOVE_Z = new double[MOVES], MOVE_LENGTH = new double[MOVES];
	static final int[] MOVE_CELL_X = new int[MOVES], MOVE_CELL_Z = new int[MOVES];
	/** Identical initial steps of different moves share their cost and energy, but not their direction. */
	private static final int[][] PREFIXES = new int[MOVES][];
	private static final int PREFIX_COUNT;

	static {
		int[] movesX = MOVE_CELL_X, movesZ = MOVE_CELL_Z;
		for (int move = 0; move < 8; move++) {
			movesX[move] = STEP_X[move];
			movesZ[move] = STEP_Z[move];
		}
		for (int slant = 0; slant < SLANTS.length; slant++) {
			for (int turn = 0; turn < 8; turn++) {
				int far = (turn & 1) == 0 ? SLANTS[slant] : -SLANTS[slant], near = (turn & 2) == 0 ? 1 : -1;
				movesX[8 + slant * 8 + turn] = (turn & 4) == 0 ? far : near;
				movesZ[8 + slant * 8 + turn] = (turn & 4) == 0 ? near : far;
			}
		}
		for (int move = 0; move < MOVES; move++) {
			int most = Math.max(Math.abs(movesX[move]), Math.abs(movesZ[move]));
			MOVE_LENGTH[move] = Math.hypot(movesX[move], movesZ[move]);
			MOVE_X[move] = movesX[move] / MOVE_LENGTH[move];
			MOVE_Z[move] = movesZ[move] / MOVE_LENGTH[move];
			STEPS[move] = new byte[most];
			for (int i = 1, atX = 0, atZ = 0; i <= most; i++) {
				int toX = Math.floorDiv(2 * i * movesX[move] + most, 2 * most), toZ = Math.floorDiv(2 * i * movesZ[move] + most, 2 * most);
				for (byte step = 0; step < 8; step++) {
					if (STEP_X[step] == toX - atX && STEP_Z[step] == toZ - atZ) {
						STEPS[move][i - 1] = step;
					}
				}
				atX = toX;
				atZ = toZ;
			}
		}
		int prefixes = 0;
		for (int move = 0; move < MOVES; move++) {
			PREFIXES[move] = new int[STEPS[move].length];
			for (int step = 0; step < STEPS[move].length; step++) {
				int shared = -1;
				for (int before = 0; before < move; before++) {
					if (STEPS[before].length > step && Arrays.equals(STEPS[move], 0, step + 1, STEPS[before], 0, step + 1)) {
						shared = PREFIXES[before][step];
						break;
					}
				}
				PREFIXES[move][step] = shared < 0 ? prefixes++ : shared;
			}
		}
		PREFIX_COUNT = prefixes;
	}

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
			gentle = Float.isFinite(gentle) ? Mth.clamp(gentle, 0.05F, 16) : GENTLE;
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
	/** Which {@link Terrain.Surface} is under each point. */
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
			Terrain.Surface under = SURFACES[surface[i]];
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
		return new Route(null, pointX, pointZ, grounds, surfaces, 0, false, 0);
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

	/** What is left of the energy of a skier, which is half the square of their speed, after sliding on. */
	private static double glide(double energy, Terrain.Surface surface, double along, double rise) {
		double speed = Math.sqrt(2 * Math.max(0, energy));
		return energy - Physics.SLIDE * rise - (surface.friction + Physics.DRAG * surface.drag * speed * speed * speed) * Math.sqrt(along * along + rise * rise);
	}

	/**
	 * Plans a way down from a place for as far as is asked, for a skier who is there going at some speed: to
	 * be called by the server, from the thread that the world belongs to. What of the country is there is
	 * looked at from that thread, a little at a time; the rest of it is guessed at, and the way found, elsewhere.
	 *
	 * @param reach how far around the place the way may go, if it is not to go anywhere in particular
	 * @param later runs what it is given on the thread that the world belongs to, some time after this
	 * @return what will be the way, or null if there is none worth the name
	 */
	public static CompletableFuture<Route> plan(ServerLevel level, double x, double y, double z, double speed, int reach, Wish wish, Executor later) {
		Ground country = wish.there ? Ground.between(x, z, wish.x, wish.z) : Ground.far(x, z, reach);
		return made(level, country, later).thenApplyAsync(made -> find(made, x, y, z, speed, null, wish), Util.backgroundExecutor()).exceptionally(thrown -> {
			Ski.LOGGER.error("No way could be planned", thrown);
			return null;
		});
	}

	/**
	 * Makes out a country as a server can: what of it is there is looked at from the thread that the world
	 * belongs to, which this is to be called from, a little at a time; and the rest of it is guessed at elsewhere.
	 *
	 * @param later runs what it is given on the thread that the world belongs to, some time after this
	 * @return what will be the country, when all that can be told of it has been
	 */
	/** For how long, in nanoseconds, the country is looked at when it is asked to be for this long. */
	public static long slice(long nanos) {
		return hurried ? Math.max(nanos, HURRIED) : nanos;
	}

	static CompletableFuture<Ground> made(ServerLevel level, Ground country, Executor later) {
		Guess guess = Guess.of(level);
		CompletableFuture<Ground> made = new CompletableFuture<>();
		new Runnable() {
			@Override
			public void run() {
				if (!country.survey(level, System.nanoTime() + slice(SLICE))) {
					later.execute(this);
					return;
				}
				CompletableFuture.runAsync(() -> {
					if (guess != null) {
						country.guess(guess);
					}
				}, Util.backgroundExecutor()).whenComplete((nothing, thrown) -> {
					if (thrown != null) {
						made.completeExceptionally(thrown);
					} else {
						made.complete(country);
					}
				});
			}
		}.run();
		return made;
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
		private final Route plan;
		private final Wish wish;
		@Nullable
		private CompletableFuture<Route> found;

		/**
		 * @param reach how far around the place to look, which is no further than {@link #REACH}
		 * @param plan  the way that was planned from hereabouts, to be joined where it leaves what is looked at, or null
		 */
		public Search(double x, double y, double z, double speed, int reach, @Nullable Route plan, Wish wish) {
			this.country = new Ground(Mth.floor(x), Mth.floor(z), Math.min(reach, REACH), 1);
			this.x = x;
			this.y = y;
			this.z = z;
			this.speed = speed;
			this.plan = plan;
			this.wish = wish;
		}

		/**
		 * Goes on with it, looking at the country for no longer than this many nanoseconds, or than it may be
		 * behind an open {@linkplain Route#hurried map}, and says whether it is done.
		 */
		public boolean look(Level level, long nanos) {
			if (found == null) {
				if (!country.survey(level, System.nanoTime() + slice(Math.min(nanos, 1_000_000_000L)))) {
					return false;
				}
				found = CompletableFuture.supplyAsync(() -> find(country, x, y, z, speed, plan, wish), Util.backgroundExecutor());
			}
			return found.isDone();
		}

		/** The way, once it is done, or null if there is none worth the name. */
		@Nullable
		public Route route() {
			return found != null && found.isDone() && !found.isCompletedExceptionally() ? found.join() : null;
		}
	}

	/** A coarse client plan: live observations, saved LOD columns, then server terrain for remaining cells. */
	public static final class RemoteSearch {
		private final Ground country;
		private final double x, y, z, speed;
		private final Wish wish;
		private final TerrainSource source;
		private final AtomicBoolean cancelled = new AtomicBoolean();
		private CompletableFuture<?> sampled;
		private CompletableFuture<Route> found;
		private MapPayload fallback;
		private boolean[] saved;
		private boolean missing;
		private boolean closed;

		public RemoteSearch(double x, double y, double z, double speed, int reach, Wish wish, TerrainSource source) {
			this.country = wish.there ? Ground.between(x, z, wish.x, wish.z) : Ground.far(x, z, reach);
			this.x = x; this.y = y; this.z = z; this.speed = speed; this.wish = wish; this.source = source;
		}

		public MapAskPayload area() {
			return new MapAskPayload(country.fromX + country.side / 2 * country.scale + country.scale / 2,
					country.fromZ + country.side / 2 * country.scale + country.scale / 2, country.scale, country.side / 2);
		}

		public void fallback(MapPayload map) { if (area().matches(map)) fallback = map; }

		/** Waiting only affects the fallback; disk reading and live sampling proceed meanwhile. */
		public boolean look(Level level, long nanos, boolean waiting) {
			if (sampled == null) {
				if (!country.survey(level, System.nanoTime() + slice(Math.min(nanos, 1_500_000L)))) return false;
				sampled = CompletableFuture.runAsync(() -> {
					try (source) {
						saved = country.cached(source, cancelled::get);
						for (byte kind : country.kind) if (kind == UNSEEN) { missing = true; break; }
					}
				}, Util.backgroundExecutor());
			}
			if (found == null && sampled.isDone() && (!waiting || !missing || fallback != null)) {
				MapPayload extra = fallback;
				found = sampled.handleAsync((ignored, failure) -> {
					if (cancelled.get()) return null;
					if (failure != null) Ski.LOGGER.warn("Saved route terrain could not be read", failure);
					if (extra != null) country.fallback(extra, saved);
					return find(country, x, y, z, speed, null, wish);
				}, Util.backgroundExecutor());
			}
			return found != null && found.isDone();
		}

		public Route route() { return found != null && found.isDone() && !found.isCompletedExceptionally() ? found.join() : null; }

		public void cancel() {
			cancelled.set(true);
			if (sampled == null && !closed) { source.close(); closed = true; }
		}
	}

	private static boolean open(byte kind) {
		return kind == OPEN || kind == WOODED;
	}

	/**
	 * Finds the way through a country from a place in it, for a skier who is there going at some speed: down,
	 * or to where they would go.
	 *
	 * <p>From a cell the way may go to any of the eight next to it, and, where the ground is steep, further off
	 * in the directions between those: a mountain made of blocks is all steps, and it is across them at a slant
	 * that the way down one is gentle. How steep the way is, is how steep the ground lies in the direction that
	 * it goes, taken all in all over the steps: and what is steeper than the skier would have it costs the more
	 * the steeper it is. Turning back across a slope costs too, or the way down a face would be all turns: so
	 * a steep cell is come to twice over, by a way that last went across with the slope falling away to the one
	 * hand of it, and to the other.
	 *
	 * @param plan a way that was planned from hereabouts and goes on out of this country, to be joined where
	 *             it does, or null for the way to end where it is best ended
	 * @return the way, or null if there is none worth the name
	 */
	@Nullable
	public static Route find(Ground country, double x, double y, double z, double speed, @Nullable Route plan, Wish wish) {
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
		if (wish.mode != Mode.BALANCED) return RouteProfiles.find(country, x, z, speed, plan, wish);
		float[] gradX = country.gradX, gradZ = country.gradZ;
		double gentle = wish.gentle;
		int there = wish.there && country.inside(wish.x, wish.z, 0) ? country.at(wish.x, wish.z) : -1;
		int startX = start % side, startZ = start / side;
		// Terrain penalties do not depend on how a cell was reached. Keep them in double precision and
		// retain the original expression order so equal-cost routes still break ties the same way.
		double[] terrain = new double[side * side];
		boolean[] stoodOn = new boolean[side * side];
		float lowest = height[start];
		for (int cell = 0; cell < terrain.length; cell++) {
			if (!open(kind[cell])) {
				continue;
			}
			lowest = Math.min(lowest, height[cell]);
			// In a coarse plan, trust the ground under the skier for a few cells around them. The local
			// search will check that part block by block when the plan is joined.
			boolean stood = stoodOn[cell] = scale > 1 && Math.abs(cell % side - startX) <= STOOD && Math.abs(cell / side - startZ) <= STOOD;
			terrain[cell] = LENGTH + (stood ? 0 : ROUGH * Math.max(0, country.rough[cell] - EVEN) + STEEP * Math.max(0, country.steep[cell] - STEEPEST)
					+ SLOPED * Math.max(0, country.steep[cell] - gentle)) + NEAR[country.near[cell]] + (kind[cell] == WOODED ? AMONG : 0);
		}
		double[] prefixCost = new double[PREFIX_COUNT], prefixEnergy = new double[PREFIX_COUNT];
		int[] prefixVisit = new int[PREFIX_COUNT];
		int visit = 0;

		// Each cell twice: come to with the slope to the one hand, which is all there is of one that is not steep,
		// and to the other.
		float[] cost = new float[2 * side * side], energy = new float[2 * side * side];
		int[] from = new int[2 * side * side];
		byte[] headed = new byte[2 * side * side];
		Arrays.fill(cost, Float.POSITIVE_INFINITY);
		Heap heap = new Heap();
		for (int hand = 0; hand < 2; hand++) {
			cost[2 * start + hand] = 0;
			energy[2 * start + hand] = (float) (speed * speed / 2);
			from[2 * start + hand] = -1;
			heap.add(0, 2 * start + hand);
		}
		int end = 2 * start;
		double best = 0;
		boolean arrived = false;
		while (heap.size > 0) {
			long next = heap.poll();
			int come = (int) next, cell = come >> 1;
			if (Float.intBitsToFloat((int) (next >>> 32)) > cost[come]) {
				continue;
			}
			// With no destination or plan to join, even the lowest ground cannot improve the answer once
			// its height benefit is spent. All remaining costs are at least this large. Match worth's float
			// arithmetic here, including its rounding, before comparing with best.
			if (!wish.there && plan == null && height[start] - lowest - cost[come] <= best) {
				break;
			}
			if (cell == there) {
				end = come;
				arrived = true;
				break;
			}
			double worth = height[start] - height[cell] - cost[come];
			if (worth > best) {
				best = worth;
				end = come;
			}
			int cellX = cell % side, cellZ = cell / side;
			// Where the ground is not steep there is nothing to be had from going across it at a slant.
			boolean across = country.steep[cell] > gentle * ACROSS;
			int moves = across ? MOVES : 8;
			visit++;
			moving: for (int move = 0; move < moves; move++) {
				int endX = cellX + MOVE_CELL_X[move], endZ = cellZ + MOVE_CELL_Z[move];
				// Every intermediate step lies between the ends in both coordinates.
				if (endX < 0 || endZ < 0 || endX >= side || endZ >= side) {
					continue;
				}
				int destination = endX + endZ * side;
				if (!open(kind[destination])) {
					continue;
				}
				float ceiling = country.steep[destination] <= gentle * ACROSS ? cost[2 * destination]
						: Math.max(cost[2 * destination], cost[2 * destination + 1]);
				// Every added penalty is nonnegative; neither hand can improve from here.
				if (cost[come] >= ceiling) {
					continue;
				}
				int at = cell, atX = cellX, atZ = cellZ;
				double costs = cost[come], left = energy[come], down = 0, beside = 0;
				boolean stood = stoodOn[destination];
				for (int part = 0; part < STEPS[move].length; part++) {
					byte step = STEPS[move][part];
					int stepX = STEP_X[step], stepZ = STEP_Z[step], toX = atX + stepX, toZ = atZ + stepZ;
					int to = toX + toZ * side;
					int prefix = PREFIXES[move][part];
					if (prefixVisit[prefix] != visit) {
						prefixVisit[prefix] = visit;
						prefixCost[prefix] = Double.POSITIVE_INFINITY;
						// A cell of several blocks is as so many steps, each of which may be as high as a step may.
						double rise = height[to] - height[at];
						if (!open(kind[to]) || rise > STEP_MOST * scale || rise < (scale > 1 ? -FALL_AWAY * scale : -FALL_MOST - 0.01)) {
							continue moving;
						}
						// No squeezing between two things that stand corner to corner.
						if (stepX != 0 && stepZ != 0 && (!open(kind[at + stepX]) || !open(kind[at + stepZ * side]))) {
							continue moving;
						}
						double along = (stepX != 0 && stepZ != 0 ? Mth.SQRT_OF_TWO : 1) * scale;
						Terrain.Surface surface = SURFACES[country.surface[to]];
						costs += along * terrain[to] + FALL * Math.max(0, -rise - scale);
						double glided = glide(left, surface, along, rise);
						if (!surface.skiable()) {
							costs += WALKED * along + CLIMBED * Math.max(0, rise);
							glided = 0;
						} else if (glided < surface.push * surface.push / 2) {
							costs += (rise > STEP * scale ? WALKED : POLED) * along + CLIMBED * Math.max(0, rise);
							glided = rise > STEP * scale ? 0 : surface.push * surface.push / 2;
						}
						prefixCost[prefix] = costs;
						prefixEnergy[prefix] = glided;
					}
					costs = prefixCost[prefix];
					left = prefixEnergy[prefix];
					if ((float) costs >= ceiling) {
						continue moving;
					}
					down -= gradX[to] * MOVE_X[move] + gradZ[to] * MOVE_Z[move];
					beside += gradX[to] * MOVE_Z[move] - gradZ[to] * MOVE_X[move];
					at = to;
					atX = toX;
					atZ = toZ;
				}
				if (!stood) {
					costs += MOVE_LENGTH[move] * scale * DOWN * Math.max(0, down / STEPS[move].length - gentle);
				}
				// Which hand the slope is to now. Out of ground that is not steep the way may set off across with it
				// to either; and what goes straight down has it to the hand that it had it to.
				int first = come & 1, last = first;
				if (country.steep[at] <= gentle * ACROSS) {
					first = last = 0;
				} else if (Math.abs(beside) > Math.max(SIDED * STEPS[move].length, SIDED_OF * Math.abs(down))) {
					int hand = beside > 0 ? 1 : 0;
					if (across && hand != first) {
						costs += TURN;
					}
					first = last = hand;
				} else if (!across) {
					first = 0;
					last = 1;
				}
				for (int to = 2 * at + first; to <= 2 * at + last; to++) {
					// As it is kept, or what is less by less than that can tell would be less for ever.
					if ((float) costs < cost[to]) {
						cost[to] = (float) costs;
						energy[to] = (float) left;
						from[to] = come;
						headed[to] = (byte) move;
						heap.add(cost[to], to);
					}
				}
			}
		}
		// What it costs to come to each cell, by the cheaper hand.
		float[] least = new float[side * side];
		for (int cell = 0; cell < side * side; cell++) {
			least[cell] = Math.min(cost[2 * cell], cost[2 * cell + 1]);
		}

		// To where the skier would go, if that is in this country and can be got to. Or else, with a plan that goes
		// on out of this country, the way is to where it does; or to where, short of that, there is any getting to
		// it. A plan that ends in this country is gone by to its end as well, unless there is as low a place to be
		// got to that is worth the going for itself: what was worth setting out for from the top is not to be
		// thought better of half way down, at the foot of the one rise in it.
		int join = -1;
		boolean lost = false;
		if (!arrived) {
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
								if (least[toX + toZ * side] < cheapest) {
									cheapest = least[toX + toZ * side];
									joined = toX + toZ * side;
									join = point;
								}
							}
						}
					}
					if (out + 1 < plan.size) {
						lost = join < 0;
					} else if (!wish.there && join >= 0 && best > 0 && height[end >> 1] <= height[joined]) {
						join = -1;
					}
					if (join >= 0) {
						end = 2 * joined + (cost[2 * joined] <= cost[2 * joined + 1] ? 0 : 1);
					}
				}
			}
			if (wish.there && join < 0) {
				// As near to it as can be got for the trouble, which is that much of the way there.
				double nearest = Double.POSITIVE_INFINITY;
				for (int cell = 0; cell < side * side; cell++) {
					if (least[cell] < Float.POSITIVE_INFINITY) {
						double nearer = least[cell] + TOWARDS * Math.hypot(country.fromX + (cell % side + 0.5) * scale - wish.x, country.fromZ + (cell / side + 0.5) * scale - wish.z);
						if (nearer < nearest) {
							nearest = nearer;
							end = 2 * cell + (cost[2 * cell] <= cost[2 * cell + 1] ? 0 : 1);
						}
					}
				}
			}
		}
		if (end >> 1 == start || !wish.there && join < 0 && height[start] - height[end >> 1] < LEAST_DROP) {
			return null;
		}

		// The cells of it, from the first to the last, and which way it was going through each.
		int count = 1;
		for (int come = end; from[come] >= 0; come = from[come]) {
			count += STEPS[headed[come]].length;
		}
		int[] cells = new int[count];
		byte[] moved = new byte[count];
		cells[0] = start;
		for (int come = end, i = count - 1; from[come] >= 0; come = from[come]) {
			byte[] steps = STEPS[headed[come]];
			i -= steps.length;
			for (int step = 0, at = from[come] >> 1; step < steps.length; step++) {
				at += STEP_X[steps[step]] + STEP_Z[steps[step]] * side;
				cells[i + 1 + step] = at;
				moved[i + 1 + step] = headed[come];
			}
		}

		// From cell to cell the way goes in so many directions and no other. Where the ground is as good straight
		// across from one place on it to another further on, and no steeper that way, that is the way to go.
		int[] corners = new int[count];
		int cornered = 0;
		corners[cornered++] = 0;
		float[] roughs = new float[CUT + 1], steeps = new float[CUT + 1], downs = new float[CUT + 1];
		byte[] nears = new byte[CUT + 1];
		for (int i = 0; i < count - 1;) {
			int to = i + 1;
			float rough = country.rough[cells[i]], steep = country.steep[cells[i]], down = 0;
			byte near = country.near[cells[i]];
			for (int j = i + 1; j <= Math.min(count - 1, i + CUT); j++) {
				rough = roughs[j - i] = Math.max(rough, country.rough[cells[j]]);
				steep = steeps[j - i] = Math.max(steep, country.steep[cells[j]]);
				near = nears[j - i] = (byte) Math.max(near, country.near[cells[j]] == 0 ? 0 : 3 - country.near[cells[j]]);
				down = downs[j - i] = Math.max(down, -(float) (gradX[cells[j]] * MOVE_X[moved[j]] + gradZ[cells[j]] * MOVE_Z[moved[j]]));
			}
			for (int j = Math.min(count - 1, i + CUT); j > i + 1; j--) {
				if (country.straight(cells[i], cells[j], roughs[j - i] + 0.1F, Math.max(steeps[j - i], (float) STEEPEST), nears[j - i], (float) Math.max(downs[j - i], gentle) + CUT_STEEPER)) {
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
		pointX[points] = (end >> 1) % side + 0.5;
		pointZ[points++] = (end >> 1) / side + 0.5;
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
		Route route = new Route(scale == 1 ? country : null, wayX, wayZ, ground, surface, scale == 1 ? points : 0, lost, speed);
		return route.size < 2 || !wish.there && (route.drop < LEAST_DROP || route.length < LEAST_LENGTH) ? null : route;
	}

	/**
	 * Looks down a column of the world for the ground: through what snow lies on top, and through the trees, to
	 * what they stand on. What it finds is put down for a cell, of which nothing is said if there is no ground.
	 */
	static void scan(Level level, ChunkAccess chunk, BlockPos.MutableBlockPos pos, int blockX, int blockZ, float[] height, byte[] kind, byte[] surface, int cell) {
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
			Terrain.Surface lying = Terrain.surface(above);
			height[cell] = (float) (blockY + level(shape));
			surface[cell] = (byte) (lying != Terrain.Surface.NONE ? lying : Terrain.surface(state)).ordinal();
			// A trunk is in the way, and so are branches with no room to stand under them.
			kind[cell] = trunk || roof < blockY + 3 ? TREE : OPEN;
			return;
		}
	}

	/**
	 * How high a block is to ski over that has this shape. One that is not all of a height, as the ground is
	 * that the octant mod makes, is as high as its four quarters come to between them, where skis are held up;
	 * and one that has nothing in the middle of any quarter is as high as it reaches at all.
	 */
	public static double level(VoxelShape shape) {
		if (shape == Shapes.block()) {
			return 1;
		}
		double all = 0;
		boolean any = false;
		for (int quarter = 0; quarter < 4; quarter++) {
			double high = Terrain.quarter(shape, quarter);
			if (high > 0) {
				all += high;
				any = true;
			}
		}
		return any ? all / 4 : shape.max(Direction.Axis.Y);
	}

	/** The country that a way is looked for in: cut into cells of a block, or of several, each of which is looked at in the middle. */
	public static final class Ground {
		/** How many cells there are to a side, the block that the first is from, and how many blocks there are to the side of a cell. */
		public final int side, fromX, fromZ, scale;
		public int sampled, reused;
		/** How high the top of the ground is, where that has been seen. */
		public final float[] height;
		/** What is to be said of each cell as a place to ski, and which {@link Terrain.Surface} it has. */
		public final byte[] kind, surface;
		/** Whether a cell is next to a tree, 1, or next but one, 2. */
		byte[] near;
		/** How far, for each block of a cell, the ground around it is off a plane through it, and how steep that plane is. */
		float[] rough, steep;
		/** How much that plane rises for each block to the east, and to the south. */
		float[] gradX, gradZ;
		/** How many of its chunks have been looked at. */
		private int surveyed;

		/** Completed chunks, for a map recorder to publish only the new observations. */
		public int surveyedChunks() {
			return surveyed;
		}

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
			Arrays.fill(surface, (byte) Terrain.Surface.NONE.ordinal());
		}

		/**
		 * The country that a way is planned in, for so far around a place: in cells of as many blocks as it
		 * takes for there not to be too many of them, and of more than one, the plan being no more than that.
		 */
		public static Ground far(double x, double z, int reach) {
			int far = Mth.clamp(reach, REACH, REACH_MOST), scale = 2;
			while (2 * (far / scale) + 1 > CELLS) {
				scale *= 2;
			}
			return new Ground(Mth.floor(x), Mth.floor(z), far, scale);
		}

		/** The country that a way is planned in from one place to another: the two of them, and as much to every side as a way between them may want. */
		static Ground between(double x, double z, double toX, double toZ) {
			double apart = Math.hypot(toX - x, toZ - z);
			return far((x + toX) / 2, (z + toZ) / 2, (int) Math.min(REACH_MOST, apart / 2 + Math.max(AROUND, apart / 4)));
		}

		public int at(double x, double z) {
			return Mth.clamp(Math.floorDiv(Mth.floor(x) - fromX, scale), 0, side - 1) + Mth.clamp(Math.floorDiv(Mth.floor(z) - fromZ, scale), 0, side - 1) * side;
		}

		/** Whether a place is in it, and this many cells from the edge of it at the least. */
		boolean inside(double x, double z, int edge) {
			int cellX = Math.floorDiv(Mth.floor(x) - fromX, scale), cellZ = Math.floorDiv(Mth.floor(z) - fromZ, scale);
			return cellX >= edge && cellZ >= edge && cellX < side - edge && cellZ < side - edge;
		}

		/** How high the ground is at a place: as its cell is, or between the middles of the cells around it where they are of several blocks. */
		public float level(double x, double z) {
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
		public boolean survey(Level level, long until) {
			return survey(level, until, null);
		}

		/** Maps can publish nearby chunks first; route sampling retains its original order. */
		public boolean survey(Level level, long until, @Nullable int[] order) {
			return survey(level, until, order, true);
		}

		/** The uncached path is retained for development comparisons against actual world observations. */
		public boolean survey(Level level, long until, @Nullable int[] order, boolean reuse) {
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			int across = (fromX + side * scale - 1 >> 4) - (fromX >> 4) + 1, down = (fromZ + side * scale - 1 >> 4) - (fromZ >> 4) + 1;
			for (; surveyed < across * down; surveyed++) {
				if (System.nanoTime() > until) {
					return false;
				}
				int chunk = order == null ? surveyed : order[surveyed];
				int chunkX = (fromX >> 4) + chunk % across, chunkZ = (fromZ >> 4) + chunk / across;
				ChunkAccess terrain = level.getChunkSource().getChunkNow(chunkX, chunkZ);
				if (terrain == null) {
					continue;
				}
				Observations observed = reuse ? Observations.prepare(level, terrain) : null;
				for (int cellX = Math.max(0, Math.floorDiv((chunkX << 4) - fromX - scale / 2 + scale - 1, scale)); cellX < side && fromX + cellX * scale + scale / 2 <= (chunkX << 4) + 15; cellX++) {
					for (int cellZ = Math.max(0, Math.floorDiv((chunkZ << 4) - fromZ - scale / 2 + scale - 1, scale)); cellZ < side && fromZ + cellZ * scale + scale / 2 <= (chunkZ << 4) + 15; cellZ++) {
						int cell = cellX + cellZ * side;
						int x = fromX + cellX * scale + scale / 2, z = fromZ + cellZ * scale + scale / 2;
						if (observed == null) {
							scan(level, terrain, pos, x, z, height, kind, surface, cell);
							sampled++;
						} else if (observed.read(level, terrain, pos, x, z, height, kind, surface, cell)) reused++;
						else sampled++;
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

		/** Only missing columns use the server snapshot; saved and live terrain keep their precision. */
		void fallback(MapPayload map) {
			fallback(map, null);
		}

		void fallback(MapPayload map, boolean[] cached) {
			if (map.fromX() != fromX || map.fromZ() != fromZ || map.scale() != scale || map.side() != side) return;
			for (int cell = 0; cell < kind.length; cell++) {
				if (!map.seen(cell) || kind[cell] != UNSEEN && !(cached != null && cached[cell] && map.observed(cell))) continue;
				height[cell] = map.height(cell);
				kind[cell] = map.kind(cell);
				surface[cell] = (byte) map.surface(cell).ordinal();
			}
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
				int cell = Mth.floor(Mth.lerp(part, fromX, toX) + 0.5F) + Mth.floor(Mth.lerp(part, fromZ, toZ) + 0.5F) * side;
				if (!open(kind[cell]) || rough[cell] > roughest || steep[cell] > steepest || (near[cell] == 0 ? 0 : 3 - near[cell]) > nearest || -(gradX[cell] * wayX + gradZ[cell] * wayZ) > down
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
	public static abstract class Guess {
		/** Selects the world's predictor without loading or generating chunks. */
		@Nullable
		public static Guess of(ServerLevel level) {
			return of(level.getChunkSource().getGenerator(), level.getChunkSource().randomState(),
					level.getMinBuildHeight(), level.getMaxBuildHeight(), level.dimensionType().hasCeiling());
		}

		@Nullable
		public static Guess of(ChunkGenerator generator, RandomState random, int bottom, int top, boolean ceiling) {
			if (ceiling) return null;
			if (WorldGenCompat.claims(generator)) return WorldGenCompat.guess(generator, random, bottom, top);
			if (!(generator instanceof NoiseBasedChunkGenerator)) return null;
			DensityFunction depth = random.router().depth();
			double shallower = (depth.compute(new DensityFunction.SinglePointContext(0, 0, 0)) - depth.compute(new DensityFunction.SinglePointContext(0, 128, 0))) / 128;
			if (!(shallower > 1.0E-6)) return null;
			return new VanillaGuess(depth, shallower, generator.getBiomeSource(), random.sampler(), generator.getSeaLevel(), bottom, top);
		}

		public abstract void at(Ground country, int cell, int x, int z);

		/** Read from the data the world is generated from, so that every cell can be had as it is, and not a preview. */
		public boolean exact() {
			return false;
		}

		/** Vanilla maps use a coarse preview; data-backed generators can provide every requested cell. */
		public void map(Ground country) {
			MapPrediction.fill(country, this::at);
		}
	}

	private static final class VanillaGuess extends Guess {
		/** How deep in the ground a place is meant to be, and how much less so it is for each block up. */
		private final DensityFunction depth;
		private final double shallower;
		private final BiomeSource biomes;
		private final Climate.Sampler climate;
		private final int sea, bottom, top;

		private VanillaGuess(DensityFunction depth, double shallower, BiomeSource biomes, Climate.Sampler climate, int sea, int bottom, int top) {
			this.depth = depth;
			this.shallower = shallower;
			this.biomes = biomes;
			this.climate = climate;
			this.sea = sea;
			this.bottom = bottom;
			this.top = top;
		}

		/** Puts down for a cell what the block that it is looked at in is likely to be. */
		@Override
		public void at(Ground country, int cell, int x, int z) {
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
				country.surface[cell] = (byte) Terrain.Surface.ICE.ordinal();
				return;
			}
			country.height[cell] = (float) high;
			country.kind[cell] = biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE) ? WOODED : OPEN;
			country.surface[cell] = (byte) (cold ? Terrain.Surface.SNOW
					: !biome.value().hasPrecipitation() || biome.is(BiomeTags.IS_BEACH) || biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE) ? Terrain.Surface.NONE
							: Terrain.Surface.GRASS).ordinal();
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
