package dev.ski.core.route;

import java.util.Arrays;

import static dev.ski.core.route.Route.OPEN;
import static dev.ski.core.route.Route.UNSEEN;
import static dev.ski.core.route.Route.WOODED;

import dev.ski.core.math.Maths;
import dev.ski.core.route.Route.Mode;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

/**
 * How a way is found through a country: what each block of it costs, and the moves that there are from a
 * cell to make it of. What the country is like has to be made out first, as {@link Ground} has it.
 */
public final class RouteFinder {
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
	static final double CUT_OFF = 1.5;

	/** A plan is of no use to a skier who is further from it than this. */
	private static final double OFF_PLAN = 96;
	/**
	 * A plan is joined where it comes this near the edge of what was looked at, or as many points back along
	 * it at a time as it takes to find a place that can be got to; which is to be this many points on from
	 * the skier at the least, and may be this many cells off the plan.
	 */
	private static final int EDGE = 8, BACK = 4, ON = 16, BESIDE = 3;
	/** Where a plan is joined its ground is taken to be as high as what was seen there, and less so for this many points on. */
	private static final int SETTLES = 64;
	private static final Surface[] SURFACES = Surface.values();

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

	private RouteFinder() {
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
		return find(country, x, y, z, speed, plan, wish, null);
	}

	/**
	 * Finds a route with optional continuity {@code guidance} (corridor stickiness, local rejoin, and initial heading).
	 * Passing {@code guidance == null} preserves the exact baseline planner output.
	 */
	@Nullable
	public static Route find(Ground country, double x, double y, double z, double speed, @Nullable Route plan, Wish wish, @Nullable RouteGuidance guidance) {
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
		if (wish.mode() != Mode.BALANCED) return RouteProfiles.find(country, x, z, speed, plan, wish, guidance);
		float[] gradX = country.gradX, gradZ = country.gradZ;
		double gentle = wish.gentle();
		int there = wish.there() && country.inside(wish.x(), wish.z(), 0) ? country.at(wish.x(), wish.z()) : -1;
		int startX = start % side, startZ = start / side;
		boolean rejoin = guidance != null && guidance.rejoin() && guidance.reference() != null;
		Route joinRoute = rejoin ? guidance.reference() : plan;
		float[] corridorDist = guidance != null && guidance.hasCorridor()
				? RouteGuidance.distanceField(country, guidance.reference(), guidance.fromIndex()) : null;
		// Terrain penalties do not depend on how a cell was reached. Keep them in double precision and
		// retain the original expression order so equal-cost routes still break ties the same way.
		double[] terrain = new double[side * side];
		double[] baseTerrain = rejoin ? new double[side * side] : null;
		boolean[] stoodOn = new boolean[side * side];
		float lowest = height[start];
		for (int cell = 0; cell < terrain.length; cell++) {
			if (!Ground.open(kind[cell])) {
				continue;
			}
			lowest = Math.min(lowest, height[cell]);
			// In a coarse plan, trust the ground under the skier for a few cells around them. The local
			// search will check that part block by block when the plan is joined.
			boolean stood = stoodOn[cell] = scale > 1 && Math.abs(cell % side - startX) <= STOOD && Math.abs(cell / side - startZ) <= STOOD;
			double base = LENGTH + (stood ? 0 : ROUGH * Math.max(0, country.rough[cell] - EVEN) + STEEP * Math.max(0, country.steep[cell] - STEEPEST)
					+ SLOPED * Math.max(0, country.steep[cell] - gentle)) + NEAR[country.near[cell]] + (kind[cell] == WOODED ? AMONG : 0);
			if (baseTerrain != null) {
				baseTerrain[cell] = base;
			}
			terrain[cell] = corridorDist == null ? base : base + RouteGuidance.corridorPenalty(corridorDist[cell], guidance.stickiness(), 0.12);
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
			if (!wish.there() && joinRoute == null && height[start] - lowest - cost[come] <= best) {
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
				if (!Ground.open(kind[destination])) {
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
						if (!Ground.open(kind[to]) || rise > STEP_MOST * scale || rise < (scale > 1 ? -FALL_AWAY * scale : -FALL_MOST - 0.01)) {
							continue moving;
						}
						// No squeezing between two things that stand corner to corner.
						if (stepX != 0 && stepZ != 0 && (!Ground.open(kind[at + stepX]) || !Ground.open(kind[at + stepZ * side]))) {
							continue moving;
						}
						double along = (stepX != 0 && stepZ != 0 ? Maths.SQRT_OF_TWO : 1) * scale;
						Surface surface = SURFACES[country.surface[to]];
						costs += along * terrain[to] + FALL * Math.max(0, -rise - scale);
						double glided = Route.glide(left, surface, along, rise);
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
				if (guidance != null && guidance.hasHeading() && cell == start) {
					costs += RouteGuidance.headingPenalty(guidance.headingX(), guidance.headingZ(), MOVE_X[move], MOVE_Z[move], speed, false);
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
			if (rejoin && joinRoute != null) {
				int nearest = joinRoute.track(x, z, guidance.fromIndex(), RouteTracker.TRACK_BACK, RouteTracker.TRACK_AHEAD, RouteTracker.TRACK_WIDE_OFF);
				double offDist = Math.hypot(joinRoute.x[nearest] - x, joinRoute.z[nearest] - z);
				if (offDist > RouteGuidance.MAX_REJOIN_OFF) {
					lost = true;
				} else {
					int out = nearest;
					while (out + 1 < joinRoute.size && country.inside(joinRoute.x[out + 1], joinRoute.z[out + 1], EDGE)) {
						out++;
					}
					int minLead = Math.max(ON, (int) Math.round(offDist * 0.75));
					int minJoin = Math.min(out, nearest + minLead);
					if (out > nearest) {
						double[] cumCost = new double[out - nearest + 1];
						for (int p = nearest + 1; p <= out; p++) {
							double segLen = Math.hypot(joinRoute.x[p] - joinRoute.x[p - 1], joinRoute.z[p] - joinRoute.z[p - 1]);
							int c = country.at(joinRoute.x[p], joinRoute.z[p]);
							cumCost[p - nearest] = cumCost[p - nearest - 1] + segLen * (Ground.open(kind[c]) ? baseTerrain[c] : LENGTH);
						}
						double bestScore = Double.POSITIVE_INFINITY;
						int joined = -1;
						for (int point = minJoin; point <= out; point = point < out && point + 2 > out ? out : point + 2) {
							int middle = country.at(joinRoute.x[point], joinRoute.z[point]);
							float cheapest = Float.POSITIVE_INFINITY;
							int bestCell = -1;
							for (int toZ = Math.max(0, middle / side - BESIDE); toZ <= Math.min(side - 1, middle / side + BESIDE); toZ++) {
								for (int toX = Math.max(0, middle % side - BESIDE); toX <= Math.min(side - 1, middle % side + BESIDE); toX++) {
									float candidate = least[toX + toZ * side];
									if (candidate < cheapest) {
										cheapest = candidate;
										bestCell = toX + toZ * side;
									}
								}
							}
							if (bestCell >= 0) {
								double score = cheapest - cumCost[point - nearest] + 0.02 * (point - minJoin);
								if (score < bestScore) {
									bestScore = score;
									joined = bestCell;
									join = point;
								}
							}
						}
						if (join >= 0) {
							end = 2 * joined + (cost[2 * joined] <= cost[2 * joined + 1] ? 0 : 1);
						} else {
							lost = true;
						}
					} else {
						lost = true;
					}
				}
			} else if (plan != null) {
				int nearest = plan.nearest(x, z, 0, plan.size - 1);
				if (Maths.lengthSquared(plan.x[nearest] - x, plan.z[nearest] - z) > OFF_PLAN * OFF_PLAN) {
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
					} else if (!wish.there() && join >= 0 && best > 0 && height[end >> 1] <= height[joined]
							&& (guidance == null || guidance.stickiness() <= 0)) {
						join = -1;
					}
					if (join >= 0) {
						end = 2 * joined + (cost[2 * joined] <= cost[2 * joined + 1] ? 0 : 1);
					}
				}
			}
			if (wish.there() && join < 0) {
				// As near to it as can be got for the trouble, which is that much of the way there.
				double nearest = Double.POSITIVE_INFINITY;
				for (int cell = 0; cell < side * side; cell++) {
					if (least[cell] < Float.POSITIVE_INFINITY) {
						double nearer = least[cell] + TOWARDS * Math.hypot(country.fromX + (cell % side + 0.5) * scale - wish.x(), country.fromZ + (cell / side + 0.5) * scale - wish.z());
						if (nearer < nearest) {
							nearest = nearer;
							end = 2 * cell + (cost[2 * cell] <= cost[2 * cell + 1] ? 0 : 1);
						}
					}
				}
			}
		}
		if (end >> 1 == start || !wish.there() && join < 0 && height[start] - height[end >> 1] < LEAST_DROP) {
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
				pointX[points] = Maths.lerp((double) step / steps, fromX, toX);
				pointZ[points++] = Maths.lerp((double) step / steps, fromZ, toZ);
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
				int cell = Maths.floor(roundX) + Maths.floor(roundZ) * side;
				// Not round a corner that is there for something to be gone around.
				if (Ground.open(kind[cell]) && country.near[cell] != 1) {
					pointX[i] = roundX;
					pointZ[i] = roundZ;
				}
			}
		}

		// And the rest of the plan (or rejoined reference route) after it, from where that was joined.
		int planned = join < 0 || joinRoute == null ? 0 : joinRoute.size - 1 - join;
		double[] wayX = new double[points + planned], wayZ = new double[points + planned];
		float[] ground = new float[points + planned];
		byte[] surface = new byte[points + planned];
		for (int i = 0; i < points; i++) {
			wayX[i] = country.fromX + pointX[i] * scale;
			wayZ[i] = country.fromZ + pointZ[i] * scale;
			ground[i] = country.level(wayX[i], wayZ[i]);
			surface[i] = country.surface[country.at(wayX[i], wayZ[i])];
		}
		int keptSeen = 0;
		if (planned > 0) {
			System.arraycopy(joinRoute.x, join + 1, wayX, points, planned);
			System.arraycopy(joinRoute.z, join + 1, wayZ, points, planned);
			System.arraycopy(joinRoute.surface, join + 1, surface, points, planned);
			// Already-observed points on a rejoined route keep their exact surveyed height; coarse points settle smoothly.
			keptSeen = rejoin && join + 1 < joinRoute.seen ? joinRoute.seen - 1 - join : 0;
			float higher = ground[points - 1] - joinRoute.ground[join];
			for (int i = 0; i < planned; i++) {
				ground[points + i] = i < keptSeen
						? joinRoute.ground[join + 1 + i]
						: joinRoute.ground[join + 1 + i] + higher * Math.max(0, 1 - (i + 1F) / SETTLES);
			}
		}
		Route route = new Route(scale == 1 ? country : null, wayX, wayZ, ground, surface, scale == 1 ? points + keptSeen : 0, lost, speed);
		return route.size < 2 || !wish.there() && (route.drop < LEAST_DROP || route.length < LEAST_LENGTH) ? null : route;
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
