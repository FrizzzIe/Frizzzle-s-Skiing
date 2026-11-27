package dev.ski.core.route;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static dev.ski.core.route.Route.OPEN;
import static dev.ski.core.route.Route.UNSEEN;
import static dev.ski.core.route.Route.WOODED;

import dev.ski.core.math.Maths;
import dev.ski.core.route.Route.Mode;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

/**
 * Recommends multiple downhill ski routes radiating in distinct directions around a starting point,
 * within {@link #REACH} blocks. Every recommendation obeys the player's chosen {@link Route.Mode}
 * and steepness preference while strictly bounding concentrated climbing ({@link #MAX_RECLIMB} blocks
 * above the lowest point reached so far) and strongly penalising any uphill sections.
 */
public final class RouteRecommender {
	/** Minimum, default, and maximum horizontal reach of recommended routes from the starting position, in blocks. */
	public static final int REACH_LEAST = 512, REACH = 2048, REACH_MOST = 8192;
	/** Default maximum number of recommended routes returned. */
	public static final int MAX_ROUTES = 6;
	/** Hard upper limit on concentrated climb above the path's lowest height so far, in blocks. */
	public static final float MAX_RECLIMB = 10F;

	/** Minimum net drop and length for a route to be worth recommending. */
	private static final double LEAST_DROP = 6, LEAST_LENGTH = 24;
	/** Prefer routes that actually drop more when a strong downhill already exists. */
	private static final double MINOR_DROP = 16;

	/** Search limits: four heading quadrants per cell keep competing valleys separated. */
	private static final int QUADRANTS = 4;
	private static final int MAX_STATES = 600_000;
	private static final int MAX_EXPANDED = 380_000;

	/** Terrain and climb cost parameters aligned with RouteFinder / RouteProfiles. */
	private static final double LENGTH_BALANCED = 0.03, LENGTH_SAFE = 0.025, LENGTH_FAST = 0.012;
	private static final double ROUGH_BALANCED = 0.6, EVEN = 0.25;
	private static final double STEEP = 0.5, STEEPEST = 1, SLOPED = 0.06, DOWN = 0.6;
	private static final double[] NEAR = {0, 0.4, 0.12};
	private static final double AMONG = 0.1;
	private static final double FALL = 1, FALL_MOST = 3, FALL_AWAY = 2;
	private static final double POLED = 0.35, WALKED = 0.5, CLIMBED = 2.5;
	private static final double STEP = 0.6, STEP_MOST = 1.01;
	private static final int STOOD = 2;
	private static final int CUT = 32;
	private static final float CUT_STEEPER = 0.05F;

	/** Candidate bucketing and corridor deduplication parameters. */
	private static final int SECTORS = 24;
	private static final int RINGS = 3;
	private static final double MAX_OVERLAP = 0.30;
	private static final double MAX_END_RECLIMB = 2.0;

	private static final Surface[] SURFACES = Surface.values();
	private static final double[][] ANGLES = new double[RouteFinder.STEPS.length][RouteFinder.STEPS.length];
	private static final int[] QUADRANT_OF_MOVE = new int[RouteFinder.STEPS.length];

	static {
		for (int a = 0; a < RouteFinder.STEPS.length; a++) {
			double angle = Math.atan2(RouteFinder.MOVE_Z[a], RouteFinder.MOVE_X[a]);
			QUADRANT_OF_MOVE[a] = Math.floorMod((int) Math.floor((angle + Math.PI / 4) / (Math.PI / 2)), QUADRANTS);
			for (int b = 0; b < RouteFinder.STEPS.length; b++) {
				ANGLES[a][b] = Math.acos(Math.max(-1, Math.min(1,
						RouteFinder.MOVE_X[a] * RouteFinder.MOVE_X[b] + RouteFinder.MOVE_Z[a] * RouteFinder.MOVE_Z[b])));
			}
		}
	}

	/**
	 * One recommended route with summary metrics measured along the final smoothed path.
	 *
	 * @param route      the recommended route
	 * @param score      quality score (higher is better)
	 * @param bearing    principal direction from start in radians ({@code atan2(dz, dx)})
	 * @param maxReclimb maximum rise above any earlier point on the route, in blocks
	 * @param totalClimb sum of all positive elevation gains along the route, in blocks
	 * @param meanSlope  average net downhill slope ({@code drop / length})
	 */
	public record Recommendation(Route route, double score, double bearing, float maxReclimb, float totalClimb, float meanSlope) {
		/** Eight-way compass index: 0=E, 1=SE, 2=S, 3=SW, 4=W, 5=NW, 6=N, 7=NE. */
		public int compass() {
			return Math.floorMod((int) Math.round(bearing / (Math.PI / 4)), 8);
		}
	}

	private RouteRecommender() {
	}

	/** Finds up to {@link #MAX_ROUTES} diverse downhill routes within {@link #REACH} blocks. */
	public static List<Recommendation> recommend(Ground country, double x, double y, double z, double speed, Wish wish) {
		return recommend(country, x, y, z, speed, wish, MAX_ROUTES, REACH);
	}

	/** Finds up to {@code maxRoutes} diverse downhill routes within {@link #REACH} blocks. */
	public static List<Recommendation> recommend(Ground country, double x, double y, double z, double speed, Wish wish, int maxRoutes) {
		return recommend(country, x, y, z, speed, wish, maxRoutes, REACH);
	}

	/**
	 * Finds up to {@code maxRoutes} diverse downhill routes radiating in different directions around
	 * {@code (x, y, z)} within {@code reach} blocks (clamped to [{@link #REACH_LEAST}, {@link #REACH_MOST}]).
	 * The supplied {@link Ground} may be reused across mode switches; its terrain samples are not destroyed.
	 */
	public static List<Recommendation> recommend(Ground country, double x, double y, double z, double speed, Wish wish, int maxRoutes, int reach) {
		if (maxRoutes <= 0 || country == null) {
			return List.of();
		}
		int side = country.side, scale = country.scale, start = country.at(x, z);
		if (start < 0 || start >= side * side) {
			return List.of();
		}
		float savedHeight = country.height[start];
		byte savedKind = country.kind[start];
		if (scale == 1 && (savedKind == UNSEEN || Math.abs(savedHeight - y) > FALL_MOST)) {
			return List.of();
		}
		if (scale > 1 && savedKind == UNSEEN) {
			return List.of();
		}
		float startHeight = scale > 1 ? (float) y : savedHeight;
		if (country.gradX == null) {
			// Prepare terrain derivatives once so repeated mode switches reuse them cheaply.
			if (scale > 1) {
				country.height[start] = startHeight;
			}
			country.kind[start] = OPEN;
			country.look();
			country.height[start] = savedHeight;
			country.kind[start] = savedKind;
		}

		Mode mode = wish.mode();
		double gentle = wish.gentle();
		int startX = start % side, startZ = start / side;
		int cellCount = side * side;
		double maxReach = Math.min(Maths.clamp(reach, REACH_LEAST, REACH_MOST), (side / 2) * (double) scale);
		double maxReachSq = maxReach * maxReach;

		// Precompute per-cell static penalties (balanced/safe/fast).
		double[] terrain = new double[cellCount];
		boolean[] stoodOn = new boolean[cellCount];
		for (int cell = 0; cell < cellCount; cell++) {
			byte k = cell == start ? OPEN : country.kind[cell];
			if (!Ground.open(k)) {
				continue;
			}
			boolean stood = stoodOn[cell] = scale > 1 && Math.abs(cell % side - startX) <= STOOD && Math.abs(cell / side - startZ) <= STOOD;
			double rough = Math.max(0, country.rough[cell] - EVEN);
			double trees = country.near[cell] == 1 ? (mode == Mode.SAFE ? 0.8 : NEAR[1])
					: country.near[cell] == 2 ? (mode == Mode.SAFE ? 0.2 : NEAR[2])
					: k == WOODED ? (mode == Mode.SAFE ? 0.12 : AMONG) : 0;
			if (mode == Mode.BALANCED) {
				terrain[cell] = LENGTH_BALANCED + (stood ? 0 : ROUGH_BALANCED * rough + STEEP * Math.max(0, country.steep[cell] - STEEPEST)
						+ SLOPED * Math.max(0, country.steep[cell] - gentle)) + trees;
			} else if (mode == Mode.SAFE) {
				terrain[cell] = LENGTH_SAFE + (stood ? 0 : 1.2 * rough) + trees;
			} else {
				terrain[cell] = LENGTH_FAST + (stood ? 0 : 0.18 * rough) + 0.3 * trees;
			}
		}

		// Compact primitive state pool so 360-degree expansion has minimal GC overhead.
		int capacity = 16384;
		int[] stCell = new int[capacity];
		int[] stParent = new int[capacity];
		byte[] stMove = new byte[capacity];
		float[] stCost = new float[capacity];
		float[] stMinH = new float[capacity];
		float[] stClimb = new float[capacity];
		float[] stLen = new float[capacity];
		float[] stSpeed = new float[capacity];
		float[] stStore = new float[capacity];
		float[] stPeak = new float[capacity];
		float[] stAir = new float[capacity];
		float[] stVert = new float[capacity];
		byte[] stActive = new byte[capacity];

		int[] slotState = new int[cellCount * QUADRANTS];
		Arrays.fill(slotState, -1);

		Heap heap = new Heap();
		int stateCount = 0;

		// Seed initial state.
		double initSpeed = Math.max(0, Math.min(4, speed));
		double initPeak = initSpeed * initSpeed / (2 * dev.ski.core.rider.Forces.SLIDE);
		stCell[0] = start;
		stParent[0] = -1;
		stMove[0] = -1;
		stCost[0] = 0;
		stMinH[0] = startHeight;
		stClimb[0] = 0;
		stLen[0] = 0;
		stSpeed[0] = (float) initSpeed;
		stStore[0] = 0;
		stPeak[0] = (float) initPeak;
		stAir[0] = 0;
		stVert[0] = 0;
		stActive[0] = 1;
		slotState[start * QUADRANTS] = 0;
		heap.add(0F, 0);
		stateCount = 1;

		// Track best candidate state in each (sector, radial ring) bucket across all 360 degrees.
		int bucketCount = SECTORS * RINGS;
		int[] bestState = new int[bucketCount];
		double[] bestScore = new double[bucketCount];
		Arrays.fill(bestState, -1);
		Arrays.fill(bestScore, Double.NEGATIVE_INFINITY);

		RouteMotion motion = new RouteMotion(0);
		float[] gradX = country.gradX, gradZ = country.gradZ;
		int expanded = 0;

		while (heap.size > 0 && expanded < MAX_EXPANDED && stateCount < MAX_STATES - RouteFinder.STEPS.length) {
			long entry = heap.poll();
			int sid = (int) entry;
			if (stActive[sid] == 0) {
				continue;
			}
			float curCost = Float.intBitsToFloat((int) (entry >>> 32));
			if (curCost > stCost[sid]) {
				continue;
			}
			expanded++;

			int cell = stCell[sid];
			int cellX = cell % side, cellZ = cell / side;
			float curH = cell == start ? startHeight : country.height[cell];
			float curMinH = stMinH[sid];
			float curReclimb = Math.max(0F, curH - curMinH);
			double drop = startHeight - curH;
			double outward = Math.hypot((cellX - startX) * scale, (cellZ - startZ) * scale);

			// Record qualifying downhill endpoints that are not ending mid-climb.
			if (cell != start && drop >= LEAST_DROP && stLen[sid] >= LEAST_LENGTH && curReclimb <= MAX_END_RECLIMB) {
				double worth = endpointWorth(mode, drop, outward, curCost, stClimb[sid]);
				if (worth > 0) {
					double angle = Math.atan2(cellZ - startZ, cellX - startX);
					int sector = Math.floorMod((int) Math.floor((angle + Math.PI) / (2 * Math.PI) * SECTORS), SECTORS);
					int ring = outward < maxReach * 0.35 ? 0 : outward < maxReach * 0.70 ? 1 : 2;
					int bucket = sector * RINGS + ring;
					if (worth > bestScore[bucket]) {
						bestScore[bucket] = worth;
						bestState[bucket] = sid;
					}
				}
			}

			int prevMove = stMove[sid];
			boolean across = mode != Mode.BALANCED || country.steep[cell] > gentle * 0.8;
			int moves = across ? RouteFinder.STEPS.length : 8;

			moving: for (int move = 0; move < moves; move++) {
				int endX = cellX + RouteFinder.MOVE_CELL_X[move];
				int endZ = cellZ + RouteFinder.MOVE_CELL_Z[move];
				if (endX < 0 || endZ < 0 || endX >= side || endZ >= side) {
					continue;
				}
				double distSq = ((double) (endX - startX) * scale) * ((double) (endX - startX) * scale)
						+ ((double) (endZ - startZ) * scale) * ((double) (endZ - startZ) * scale);
				if (distSq > maxReachSq) {
					continue;
				}
				int dest = endX + endZ * side;
				if (dest == start || !Ground.open(country.kind[dest])) {
					continue;
				}

				double moveLen = RouteFinder.MOVE_LENGTH[move] * scale;
				double angle = prevMove < 0 ? 0 : ANGLES[prevMove][move];
				if (angle > Math.PI * 0.76) {
					continue;
				}
				if (mode != Mode.BALANCED && stAir[sid] > 0 && angle > 0.08) {
					continue;
				}

				int quad = QUADRANT_OF_MOVE[move];
				int slotIdx = dest * QUADRANTS + quad;
				int existing = slotState[slotIdx];
				float ceiling = existing >= 0 ? stCost[existing] : Float.POSITIVE_INFINITY;
				if (curCost >= ceiling) {
					continue;
				}

				// Prepare longitudinal motion for this move.
				double energy = 0;
				double extra = 0;
				if (mode == Mode.BALANCED) {
					energy = stSpeed[sid] * stSpeed[sid] / 2.0;
					if (prevMove >= 0) {
						// Smooth gentle turns even in balanced mode.
						double span = (moveLen + RouteFinder.MOVE_LENGTH[prevMove] * scale) / 2.0;
						extra += 1.2 * angle * angle / span + 0.12 * angle;
					}
				} else {
					motion.speed = stSpeed[sid];
					motion.store = stStore[sid];
					motion.height = curH - startHeight;
					motion.peak = stPeak[sid];
					motion.air = stAir[sid];
					motion.vertical = stVert[sid];
					motion.ticks = motion.airborneTicks = motion.loss = 0;
					double span = prevMove < 0 ? moveLen : (moveLen + RouteFinder.MOVE_LENGTH[prevMove] * scale) / 2.0;
					motion.turn(angle / span, SURFACES[country.surface[cell]], country.steep[cell]);
					extra += (mode == Mode.SAFE ? 8.0 : 1.5) * angle * angle / span + (mode == Mode.SAFE ? 0.3 : 0.08) * angle;
				}

				int at = cell;
				float atH = curH;
				float minH = curMinH;
				float climb = stClimb[sid];
				double downSum = 0;
				boolean stood = stoodOn[dest];
				byte[] steps = RouteFinder.STEPS[move];
				double partAlong = moveLen / steps.length;

				for (int part = 0; part < steps.length; part++) {
					byte step = steps[part];
					int stepX = RouteFinder.STEP_X[step], stepZ = RouteFinder.STEP_Z[step];
					int to = at + stepX + stepZ * side;
					byte toKind = to == start ? OPEN : country.kind[to];
					float toH = to == start ? startHeight : country.height[to];
					double rise = toH - atH;
					if (!Ground.open(toKind) || rise > STEP_MOST * scale || rise < (scale > 1 ? -FALL_AWAY * scale : -FALL_MOST - 0.01)) {
						continue moving;
					}
					if (stepX != 0 && stepZ != 0 && (!Ground.open(country.kind[at + stepX]) || !Ground.open(country.kind[at + stepZ * side]))) {
						continue moving;
					}

					// Concentrated climb check against lowest elevation visited so far.
					float prevReclimb = Math.max(0F, atH - minH);
					if (toH < minH) {
						minH = toH;
					}
					float nextReclimb = Math.max(0F, toH - minH);
					if (nextReclimb > MAX_RECLIMB) {
						continue moving;
					}
					if (rise > 0) {
						climb += (float) rise;
						extra += climbPenalty(rise, prevReclimb, nextReclimb);
					}

					double stepAlong = (stepX != 0 && stepZ != 0 ? Maths.SQRT_OF_TWO : 1.0) * scale;
					Surface surface = SURFACES[country.surface[to]];

					if (mode == Mode.BALANCED) {
						extra += stepAlong * terrain[to] + FALL * Math.max(0, -rise - scale);
						double glided = Route.glide(energy, surface, stepAlong, rise);
						if (!surface.skiable()) {
							extra += WALKED * stepAlong + CLIMBED * Math.max(0, rise);
							glided = 0;
						} else if (glided < surface.push * surface.push / 2) {
							extra += (rise > STEP * scale ? WALKED : POLED) * stepAlong + CLIMBED * Math.max(0, rise);
							glided = rise > STEP * scale ? 0 : surface.push * surface.push / 2;
						}
						energy = glided;
						downSum -= gradX[to] * RouteFinder.MOVE_X[move] + gradZ[to] * RouteFinder.MOVE_Z[move];
					} else {
						double slopeBefore = gradX[at] * RouteFinder.MOVE_X[move] + gradZ[at] * RouteFinder.MOVE_Z[move];
						double slopeAfter = gradX[to] * RouteFinder.MOVE_X[move] + gradZ[to] * RouteFinder.MOVE_Z[move];
						motion.advance(partAlong, rise, slopeBefore, slopeAfter, surface, scale);
						if (mode == Mode.SAFE) {
							double grade = Math.abs(slopeAfter);
							double over = Math.max(0, grade - gentle);
							extra += partAlong * (terrain[to] + (stood ? 0 : 0.65 * grade * grade + 6.0 * over * over));
							extra += (stood ? 0 : 2.0 * Math.abs(slopeAfter - slopeBefore)) + 2.0 * Math.max(0, -rise - scale);
						} else {
							extra += partAlong * terrain[to] + 0.4 * Math.max(0, -rise - scale);
						}
						if (!surface.skiable()) {
							extra += partAlong * 0.8 + 2.5 * Math.max(0, rise);
						} else if (motion.speed <= surface.push + 0.01) {
							extra += partAlong * 0.25 + 2.5 * Math.max(0, rise);
						}
					}

					if ((float) (curCost + extra) >= ceiling) {
						continue moving;
					}
					at = to;
					atH = toH;
				}

				if (mode == Mode.BALANCED) {
					if (!stood) {
						extra += moveLen * DOWN * Math.max(0, downSum / steps.length - gentle);
					}
				} else if (mode == Mode.SAFE) {
					extra += 0.3 * motion.airborneTicks + motion.loss;
				} else {
					extra += 0.12 * motion.ticks + 0.035 * motion.airborneTicks + 1.5 * motion.loss;
				}

				float nextCost = (float) (curCost + extra);
				if (nextCost >= ceiling) {
					continue;
				}

				if (stateCount == capacity) {
					int nextCap = Math.min(MAX_STATES, capacity * 2);
					stCell = Arrays.copyOf(stCell, nextCap);
					stParent = Arrays.copyOf(stParent, nextCap);
					stMove = Arrays.copyOf(stMove, nextCap);
					stCost = Arrays.copyOf(stCost, nextCap);
					stMinH = Arrays.copyOf(stMinH, nextCap);
					stClimb = Arrays.copyOf(stClimb, nextCap);
					stLen = Arrays.copyOf(stLen, nextCap);
					stSpeed = Arrays.copyOf(stSpeed, nextCap);
					stStore = Arrays.copyOf(stStore, nextCap);
					stPeak = Arrays.copyOf(stPeak, nextCap);
					stAir = Arrays.copyOf(stAir, nextCap);
					stVert = Arrays.copyOf(stVert, nextCap);
					stActive = Arrays.copyOf(stActive, nextCap);
					capacity = nextCap;
				}

				if (existing >= 0) {
					stActive[existing] = 0;
				}
				int id = stateCount++;
				stCell[id] = dest;
				stParent[id] = sid;
				stMove[id] = (byte) move;
				stCost[id] = nextCost;
				stMinH[id] = minH;
				stClimb[id] = climb;
				stLen[id] = stLen[sid] + (float) moveLen;
				if (mode == Mode.BALANCED) {
					stSpeed[id] = (float) Math.sqrt(2 * Math.max(0, energy));
					stStore[id] = 0;
					stPeak[id] = 0;
					stAir[id] = 0;
					stVert[id] = 0;
				} else {
					stSpeed[id] = (float) motion.speed;
					stStore[id] = (float) motion.store;
					stPeak[id] = (float) motion.peak;
					stAir[id] = (float) motion.air;
					stVert[id] = (float) motion.vertical;
				}
				stActive[id] = 1;
				slotState[slotIdx] = id;
				heap.add(nextCost, id);
			}
		}

		// Collect candidate paths from every populated (sector, ring) bucket, trim trailing flat/uphill tails,
		// and select up to maxRoutes mutually well-separated routes spreading across directions.
		List<Candidate> candidates = new ArrayList<>();
		for (int bucket = 0; bucket < bucketCount; bucket++) {
			int sid = bestState[bucket];
			if (sid < 0) {
				continue;
			}
			Candidate candidate = traceAndTrim(country, start, startHeight, sid, stCell, stParent, stMove, stCost, stClimb, mode, maxReach);
			if (candidate != null) {
				candidates.add(candidate);
			}
		}
		if (candidates.isEmpty()) {
			return List.of();
		}
		candidates.sort(Comparator.comparingDouble((Candidate c) -> c.score).reversed());

		List<Candidate> picked = selectDiverse(country, start, candidates, maxRoutes);
		List<Recommendation> results = new ArrayList<>(picked.size());
		for (Candidate candidate : picked) {
			Route built = buildRoute(country, start, startHeight, candidate, speed, wish);
			if (built == null || built.drop < LEAST_DROP || built.length < LEAST_LENGTH) {
				continue;
			}
			float[] climbStats = measureClimb(built);
			if (climbStats[0] > MAX_RECLIMB + 0.5F) {
				// Re-trim on the smoothed elevation profile if smoothing introduced a slight rim bump.
				built = trimSmoothedRoute(built, speed);
				if (built == null || built.drop < LEAST_DROP || built.length < LEAST_LENGTH) {
					continue;
				}
				climbStats = measureClimb(built);
				if (climbStats[0] > MAX_RECLIMB + 0.5F) {
					continue;
				}
			}
			double bearing = computeBearing(built);
			float meanSlope = (float) (built.drop / Math.max(1.0, built.length));
			results.add(new Recommendation(built, candidate.score, bearing, climbStats[0], climbStats[1], meanSlope));
		}
		results.sort(Comparator.comparingDouble(Recommendation::score).reversed());
		return results;
	}

	/**
	 * Nonlinear climb penalty: small 1–2 block bumps have mild cost, sustained rises ramp sharply,
	 * and approaching 10 blocks becomes prohibitively expensive before the hard cut at {@link #MAX_RECLIMB}.
	 */
	private static double climbPenalty(double rise, float prevReclimb, float nextReclimb) {
		// Base cost discourages sawtooth up-and-down wandering even within small bumps.
		double base = 1.2 * rise;
		double streak = reclimbPotential(nextReclimb) - reclimbPotential(prevReclimb);
		return base + Math.max(0, streak);
	}

	private static double reclimbPotential(double r) {
		double a = Math.max(0, r - 1.5);
		double b = Math.max(0, r - 4.0);
		return 0.30 * a * a + 0.08 * b * b * b;
	}

	private static double endpointWorth(Mode mode, double drop, double outward, double cost, double totalClimb) {
		double climbDrag = 0.35 * totalClimb;
		return switch (mode) {
			case BALANCED -> drop - cost - climbDrag;
			case SAFE -> drop - cost - climbDrag;
			case FAST -> 0.65 * drop + 0.18 * outward - cost - climbDrag;
		};
	}

	private record Candidate(int[] cells, byte[] moved, double score, double drop, double length, double bearing, double endX, double endZ) {}

	@Nullable
	private static Candidate traceAndTrim(Ground country, int start, float startHeight, int endSid,
			int[] stCell, int[] stParent, byte[] stMove, float[] stCost, float[] stClimb, Mode mode, double maxReach) {
		// Walk back state chain and trim any trailing states that no longer improve worth or climb up at the end.
		int bestSid = endSid;
		int startX = start % country.side, startZ = start / country.side;
		double bestWorth = Double.NEGATIVE_INFINITY;
		for (int cur = endSid; cur > 0; cur = stParent[cur]) {
			int c = stCell[cur];
			float h = c == start ? startHeight : country.height[c];
			double drop = startHeight - h;
			double outward = Math.hypot((c % country.side - startX) * country.scale, (c / country.side - startZ) * country.scale);
			double worth = endpointWorth(mode, drop, outward, stCost[cur], stClimb[cur]);
			if (worth >= bestWorth - 1.0E-4 && drop >= LEAST_DROP && outward >= LEAST_LENGTH * 0.5) {
				bestWorth = worth;
				bestSid = cur;
			}
		}

		// Reconstruct cell-by-cell sequence from start to bestSid.
		int count = 1;
		for (int cur = bestSid; stParent[cur] >= 0; cur = stParent[cur]) {
			count += RouteFinder.STEPS[stMove[cur]].length;
		}
		int[] cells = new int[count];
		byte[] moved = new byte[count];
		cells[0] = start;
		for (int cur = bestSid, i = count - 1; stParent[cur] >= 0; cur = stParent[cur]) {
			byte move = stMove[cur];
			byte[] steps = RouteFinder.STEPS[move];
			i -= steps.length;
			int at = stCell[stParent[cur]];
			for (int s = 0; s < steps.length; s++) {
				at += RouteFinder.STEP_X[steps[s]] + RouteFinder.STEP_Z[steps[s]] * country.side;
				cells[i + 1 + s] = at;
				moved[i + 1 + s] = move;
			}
		}

		// Trim trailing uphill/flat-crawl tail back to the lowest point near the end.
		int trimmedEnd = count - 1;
		float lowest = Float.POSITIVE_INFINITY;
		int lowestIdx = 0;
		for (int i = 0; i < count; i++) {
			float h = i == 0 ? startHeight : country.height[cells[i]];
			if (h < lowest - 0.1F) {
				lowest = h;
				lowestIdx = i;
			}
		}
		if (lowestIdx > 0 && lowestIdx < trimmedEnd) {
			float tailH = country.height[cells[trimmedEnd]];
			if (tailH > lowest + 0.5F) {
				trimmedEnd = lowestIdx;
			}
		}
		// Also strip completely flat tail segments at the very end (e.g. long flat runout without drop).
		while (trimmedEnd > 2) {
			float hEnd = country.height[cells[trimmedEnd]];
			float hPrev = country.height[cells[Math.max(0, trimmedEnd - 3)]];
			if (hPrev - hEnd <= 0.05F && trimmedEnd > lowestIdx) {
				trimmedEnd--;
			} else {
				break;
			}
		}
		if (trimmedEnd < 2) {
			return null;
		}
		if (trimmedEnd + 1 < count) {
			cells = Arrays.copyOf(cells, trimmedEnd + 1);
			moved = Arrays.copyOf(moved, trimmedEnd + 1);
		}

		int endCell = cells[cells.length - 1];
		double drop = startHeight - country.height[endCell];
		double length = 0;
		double sumX = 0, sumZ = 0, weightSum = 0;
		int fromIdx = Math.max(1, cells.length / 4);
		for (int i = 1; i < cells.length; i++) {
			int a = cells[i - 1], b = cells[i];
			length += Math.hypot((b % country.side - a % country.side) * country.scale, (b / country.side - a / country.side) * country.scale);
			if (i >= fromIdx) {
				double dx = (b % country.side - startX) * country.scale;
				double dz = (b / country.side - startZ) * country.scale;
				double w = i;
				sumX += dx * w;
				sumZ += dz * w;
				weightSum += w;
			}
		}
		if (drop < LEAST_DROP || length < LEAST_LENGTH) {
			return null;
		}
		double endX = country.fromX + (endCell % country.side + 0.5) * country.scale;
		double endZ = country.fromZ + (endCell / country.side + 0.5) * country.scale;
		double outward = Math.hypot((endCell % country.side - startX) * country.scale, (endCell / country.side - startZ) * country.scale);
		if (outward > maxReach + country.scale) {
			return null;
		}
		double bearing = weightSum > 0 ? Math.atan2(sumZ, sumX) : Math.atan2(endCell / country.side - startZ, endCell % country.side - startX);
		return new Candidate(cells, moved, bestWorth, drop, length, bearing, endX, endZ);
	}

	/**
	 * Greedily selects up to {@code maxRoutes} candidates that have low mid/late-corridor overlap
	 * while favouring angular spread across distinct directions.
	 */
	private static List<Candidate> selectDiverse(Ground country, int start, List<Candidate> candidates, int maxRoutes) {
		List<Candidate> chosen = new ArrayList<>(maxRoutes);
		double topScore = candidates.get(0).score;
		boolean[] used = new boolean[candidates.size()];

		for (int pick = 0; pick < maxRoutes; pick++) {
			int bestIdx = -1;
			double bestAdjusted = Double.NEGATIVE_INFINITY;
			for (int i = 0; i < candidates.size(); i++) {
				if (used[i]) {
					continue;
				}
				Candidate cand = candidates.get(i);
				// Avoid padding with tiny trivial bumps when strong runs exist.
				if (pick > 0 && cand.score < topScore * 0.15 && cand.drop < MINOR_DROP) {
					continue;
				}
				if (overlapsAny(country, start, cand, chosen)) {
					continue;
				}
				double dirFactor = 1.0;
				if (!chosen.isEmpty()) {
					double minDiff = Math.PI;
					for (Candidate other : chosen) {
						double diff = Math.abs(angleDiff(cand.bearing, other.bearing));
						if (diff < minDiff) {
							minDiff = diff;
						}
					}
					// Reward directions not yet covered (full weight once >= 60 deg apart).
					dirFactor = 0.65 + 0.35 * Math.min(1.0, minDiff / (Math.PI / 3.0));
				}
				double adjusted = cand.score * dirFactor;
				if (adjusted > bestAdjusted) {
					bestAdjusted = adjusted;
					bestIdx = i;
				}
			}
			if (bestIdx < 0) {
				break;
			}
			used[bestIdx] = true;
			chosen.add(candidates.get(bestIdx));
		}
		return chosen;
	}

	private static boolean overlapsAny(Ground country, int start, Candidate cand, List<Candidate> chosen) {
		int side = country.side, scale = country.scale;
		double startX = country.fromX + (start % side + 0.5) * scale;
		double startZ = country.fromZ + (start / side + 0.5) * scale;

		for (Candidate other : chosen) {
			double minLen = Math.min(cand.length, other.length);
			double endDist = Math.hypot(cand.endX - other.endX, cand.endZ - other.endZ);
			if (endDist < Math.max(120.0, minLen * 0.30)) {
				return true;
			}
			double sharedStart = Math.min(160.0, minLen * 0.20);
			double corridor = Math.max(64.0, Math.min(260.0, minLen * 0.12));
			double corridorSq = corridor * corridor;
			if (corridorOverlap(country, startX, startZ, cand.cells, other.cells, sharedStart, corridorSq) > MAX_OVERLAP
					|| corridorOverlap(country, startX, startZ, other.cells, cand.cells, sharedStart, corridorSq) > MAX_OVERLAP) {
				return true;
			}
		}
		return false;
	}

	private static double corridorOverlap(Ground country, double startX, double startZ, int[] cellsA, int[] cellsB,
			double sharedStart, double corridorSq) {
		int side = country.side, scale = country.scale;
		int stepA = Math.max(1, cellsA.length / 48);
		int stepB = Math.max(1, cellsB.length / 48);
		int checked = 0, near = 0;
		for (int i = 1; i < cellsA.length; i += stepA) {
			int cellA = cellsA[i];
			double ax = country.fromX + (cellA % side + 0.5) * scale;
			double az = country.fromZ + (cellA / side + 0.5) * scale;
			if (Math.hypot(ax - startX, az - startZ) < sharedStart) {
				continue;
			}
			checked++;
			for (int j = 1; j < cellsB.length; j += stepB) {
				int cellB = cellsB[j];
				double bx = country.fromX + (cellB % side + 0.5) * scale;
				double bz = country.fromZ + (cellB / side + 0.5) * scale;
				double dx = ax - bx, dz = az - bz;
				if (dx * dx + dz * dz < corridorSq) {
					near++;
					break;
				}
			}
		}
		return checked == 0 ? 0 : (double) near / checked;
	}

	private static double angleDiff(double a, double b) {
		double d = a - b;
		while (d > Math.PI) d -= 2 * Math.PI;
		while (d < -Math.PI) d += 2 * Math.PI;
		return d;
	}

	/** Converts a cell chain into a smoothed {@link Route} while preserving terrain clearances and slope limits. */
	@Nullable
	private static Route buildRoute(Ground country, int start, float startHeight, Candidate cand, double speed, Wish wish) {
		int side = country.side, scale = country.scale;
		int[] cells = cand.cells;
		byte[] moved = cand.moved;
		int count = cells.length;
		if (count < 2) {
			return null;
		}
		double gentle = wish.gentle();
		float[] gradX = country.gradX, gradZ = country.gradZ;
		byte[] kind = country.kind;

		// Corner cutting (same geometric spirit as RouteFinder).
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
				down = downs[j - i] = Math.max(down, -(float) (gradX[cells[j]] * RouteFinder.MOVE_X[moved[j]] + gradZ[cells[j]] * RouteFinder.MOVE_Z[moved[j]]));
			}
			for (int j = Math.min(count - 1, i + CUT); j > i + 1; j--) {
				if (country.straight(cells[i], cells[j], roughs[j - i] + 0.1F, Math.max(steeps[j - i], (float) STEEPEST),
						nears[j - i], (float) Math.max(downs[j - i], gentle) + CUT_STEEPER)) {
					to = j;
					break;
				}
			}
			corners[cornered++] = to;
			i = to;
		}

		// Resample to ~1-block spacing and smooth gently without crossing obstacles.
		int maxPoints = (count * 2 + 2) * scale;
		double[] pointX = new double[maxPoints], pointZ = new double[maxPoints];
		int points = 0;
		for (int corner = 0; corner < cornered - 1; corner++) {
			int a = cells[corners[corner]], b = cells[corners[corner + 1]];
			double fromX = a % side + 0.5, fromZ = a / side + 0.5, toX = b % side + 0.5, toZ = b / side + 0.5;
			int steps = Math.max(1, (int) Math.round(Math.hypot(toX - fromX, toZ - fromZ) * scale));
			if (points + steps + 1 >= pointX.length) {
				int nextCap = Math.max(pointX.length * 2, points + steps + 2);
				pointX = Arrays.copyOf(pointX, nextCap);
				pointZ = Arrays.copyOf(pointZ, nextCap);
			}
			for (int step = 0; step < steps; step++) {
				pointX[points] = Maths.lerp((double) step / steps, fromX, toX);
				pointZ[points++] = Maths.lerp((double) step / steps, fromZ, toZ);
			}
		}
		int lastCell = cells[count - 1];
		pointX[points] = lastCell % side + 0.5;
		pointZ[points++] = lastCell / side + 0.5;

		int passes = wish.mode() == Mode.SAFE ? Math.min(64, 6 * scale * scale) : Math.min(48, 4 * scale * scale);
		for (int pass = 0; pass < passes; pass++) {
			double beforeX = pointX[0], beforeZ = pointZ[0];
			for (int i = 1; i < points - 1; i++) {
				double roundX = (beforeX + 2 * pointX[i] + pointX[i + 1]) / 4;
				double roundZ = (beforeZ + 2 * pointZ[i] + pointZ[i + 1]) / 4;
				beforeX = pointX[i];
				beforeZ = pointZ[i];
				int cell = Maths.clamp(Maths.floor(roundX), 0, side - 1) + Maths.clamp(Maths.floor(roundZ), 0, side - 1) * side;
				if (Ground.open(kind[cell]) && country.near[cell] != 1) {
					pointX[i] = roundX;
					pointZ[i] = roundZ;
				}
			}
		}

		double[] wayX = new double[points], wayZ = new double[points];
		float[] ground = new float[points];
		byte[] surface = new byte[points];
		for (int i = 0; i < points; i++) {
			wayX[i] = country.fromX + pointX[i] * scale;
			wayZ[i] = country.fromZ + pointZ[i] * scale;
			ground[i] = i == 0 ? startHeight : country.level(wayX[i], wayZ[i]);
			surface[i] = country.surface[country.at(wayX[i], wayZ[i])];
		}
		Route route = new Route(scale == 1 ? country : null, wayX, wayZ, ground, surface, scale == 1 ? points : 0, false, speed);
		return route.size < 2 ? null : route;
	}

	/** Measures [maxReclimb, totalClimb] along a finalised route. */
	static float[] measureClimb(Route route) {
		float minH = route.ground[0];
		float maxReclimb = 0F;
		float totalClimb = 0F;
		for (int i = 1; i < route.size; i++) {
			float h = route.ground[i];
			float rise = h - route.ground[i - 1];
			if (rise > 0) {
				totalClimb += rise;
			}
			if (h < minH) {
				minH = h;
			} else {
				float reclimb = h - minH;
				if (reclimb > maxReclimb) {
					maxReclimb = reclimb;
				}
			}
		}
		return new float[] {maxReclimb, totalClimb};
	}

	@Nullable
	private static Route trimSmoothedRoute(Route route, double speed) {
		float minH = route.ground[0];
		int cut = route.size;
		for (int i = 1; i < route.size; i++) {
			float h = route.ground[i];
			if (h < minH) {
				minH = h;
			} else if (h - minH > MAX_RECLIMB) {
				cut = i;
				break;
			}
		}
		// Walk back to the lowest point before the breach.
		int best = cut - 1;
		float lowest = Float.POSITIVE_INFINITY;
		for (int i = 0; i < cut; i++) {
			if (route.ground[i] < lowest) {
				lowest = route.ground[i];
				best = i;
			}
		}
		if (best < 2) {
			return null;
		}
		int len = best + 1;
		return new Route(null, Arrays.copyOf(route.x, len), Arrays.copyOf(route.z, len),
				Arrays.copyOf(route.ground, len), Arrays.copyOf(route.surface, len), 0, false, speed);
	}

	private static double computeBearing(Route route) {
		double x0 = route.x[0], z0 = route.z[0];
		double sumX = 0, sumZ = 0;
		int from = Math.max(1, route.size / 4);
		for (int i = from; i < route.size; i++) {
			double w = i;
			sumX += (route.x[i] - x0) * w;
			sumZ += (route.z[i] - z0) * w;
		}
		if (sumX == 0 && sumZ == 0) {
			return Math.atan2(route.z[route.size - 1] - z0, route.x[route.size - 1] - x0);
		}
		return Math.atan2(sumZ, sumX);
	}

	/** Compact min-heap packing non-negative float cost in high 32 bits and state id in low 32 bits. */
	private static final class Heap {
		long[] items = new long[8192];
		int size;

		void add(float cost, int state) {
			if (size == items.length) {
				items = Arrays.copyOf(items, size * 2);
			}
			long item = (long) Float.floatToIntBits(cost) << 32 | (state & 0xFFFFFFFFL);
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
