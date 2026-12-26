package dev.ski.core.route;

import java.util.Arrays;

import dev.ski.core.route.Route.Mode;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

/**
 * Direction- and speed-aware, bounded multi-label planning for the two optional route profiles
 * ({@link Mode#SAFE} and {@link Mode#FAST}), backed by flat primitive pools and
 * {@link PrimitiveMinHeap.DoubleKey} to avoid per-label object allocations.
 */
final class RouteProfiles {
	private static final int LABELS = 6, MAX_EXPANDED = 160_000;
	private static final Surface[] SURFACES = Surface.values();
	private static final double[][] ANGLES = new double[40][40];
	private static final int[] HEADINGS = new int[40];

	static {
		for (int a = 0; a < 40; a++) {
			HEADINGS[a] = Math.floorMod((int) Math.round(Math.atan2(RouteFinder.MOVE_Z[a], RouteFinder.MOVE_X[a]) * 8 / Math.PI), 16);
			for (int b = 0; b < 40; b++) {
				ANGLES[a][b] = Math.acos(Math.max(-1, Math.min(1,
						RouteFinder.MOVE_X[a] * RouteFinder.MOVE_X[b] + RouteFinder.MOVE_Z[a] * RouteFinder.MOVE_Z[b])));
			}
		}
	}

	private RouteProfiles() {
	}

	static Route find(Ground ground, double x, double z, double speed, Route plan, Wish wish) {
		return find(ground, x, z, speed, plan, wish, null);
	}

	static Route find(Ground ground, double x, double z, double speed, @Nullable Route plan, Wish wish, @Nullable RouteGuidance guidance) {
		int start = ground.at(x, z), size = ground.height.length, scale = ground.scale;
		boolean safe = wish.mode() == Mode.SAFE;
		boolean rejoin = guidance != null && guidance.rejoin() && guidance.reference() != null;
		Route joinRoute = rejoin ? guidance.reference() : plan;
		float[] corridorDist = guidance != null && guidance.hasCorridor()
				? RouteGuidance.distanceField(ground, guidance.reference(), guidance.fromIndex()) : null;
		int planNear = -1, planOut = -1, minJoin = -1;
		boolean lost = false;
		double offDist = 0;
		if (rejoin && joinRoute != null) {
			planNear = joinRoute.track(x, z, guidance.fromIndex(), RouteTracker.TRACK_BACK, RouteTracker.TRACK_AHEAD, RouteTracker.TRACK_WIDE_OFF);
			offDist = Math.hypot(joinRoute.x[planNear] - x, joinRoute.z[planNear] - z);
			lost = offDist > RouteGuidance.MAX_REJOIN_OFF;
			planOut = planNear;
			if (!lost) {
				while (planOut + 1 < joinRoute.size && ground.inside(joinRoute.x[planOut + 1], joinRoute.z[planOut + 1], 8)) planOut++;
				minJoin = Math.min(planOut, planNear + Math.max(16, (int) Math.round(offDist * 0.75)));
			}
		} else if (plan != null) {
			planNear = plan.nearest(x, z, 0, plan.size - 1);
			planOut = planNear;
			lost = Math.hypot(plan.x[planNear] - x, plan.z[planNear] - z) > 96;
			if (!lost) {
				while (planOut + 1 < plan.size && ground.inside(plan.x[planOut + 1], plan.z[planOut + 1], 8)) planOut++;
			}
		}
		boolean destInside = wish.there() && ground.inside(wish.x(), wish.z(), 0);
		int target;
		if (destInside) {
			target = findOpenNear(ground, wish.x(), wish.z(), 2);
			if (target < 0) target = ground.at(wish.x(), wish.z());
		} else if (rejoin && joinRoute != null && !lost && planOut > planNear) {
			int aim = Math.min(planOut, Math.max(minJoin, planNear + Math.max(24, (int) Math.round(offDist * 1.3))));
			target = findOpenAlong(ground, joinRoute, aim, planOut, minJoin);
		} else if (plan != null && !lost && planOut > planNear + 16) {
			target = findOpenAlong(ground, plan, planOut, planNear + 16, planNear + 16);
		} else {
			target = -1;
		}
		boolean[] rejoinZone = null;
		if (rejoin && joinRoute != null && !lost && planOut > planNear) {
			rejoinZone = new boolean[size];
			for (int p = minJoin; p <= planOut; p = p < planOut && p + 2 > planOut ? planOut : p + 2) {
				int middle = ground.at(joinRoute.x[p], joinRoute.z[p]);
				int mx = middle % ground.side, mz = middle / ground.side;
				for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
					int cx = mx + dx, cz = mz + dz;
					if (cx >= 0 && cz >= 0 && cx < ground.side && cz < ground.side) rejoinZone[cx + cz * ground.side] = true;
				}
			}
		}

		// Flat primitive label pool: eliminates hundreds of thousands of Label + RouteMotion allocations per search.
		int cap = 8192;
		int[] stCell = new int[cap];
		int[] stParent = new int[cap];
		int[] stBucket = new int[cap];
		byte[] stMove = new byte[cap];
		byte[] stActive = new byte[cap];
		double[] stCost = new double[cap];
		double[] stLength = new double[cap];
		double[] stSpeed = new double[cap];
		double[] stStore = new double[cap];
		double[] stHeight = new double[cap];
		double[] stPeak = new double[cap];
		double[] stAir = new double[cap];
		double[] stVert = new double[cap];

		int[] kept = new int[size * LABELS];
		int[] cheapest = new int[size];
		Arrays.fill(kept, -1);
		Arrays.fill(cheapest, -1);

		PrimitiveMinHeap.DoubleKey queue = new PrimitiveMinHeap.DoubleKey(4096);
		RouteMotion initial = new RouteMotion(speed), motion = new RouteMotion(0);
		stCell[0] = start;
		stParent[0] = -1;
		stBucket[0] = -1;
		stMove[0] = -1;
		stActive[0] = 1;
		stCost[0] = 0;
		stLength[0] = 0;
		stSpeed[0] = initial.speed;
		stStore[0] = initial.store;
		stHeight[0] = initial.height;
		stPeak[0] = initial.peak;
		stAir[0] = initial.air;
		stVert[0] = initial.vertical;
		kept[start * LABELS] = 0;
		cheapest[start] = 0;
		queue.add(0, 0);

		int end = 0, labelCount = 1, expanded = 0, firstRejoinHit = -1;
		double best = 0;
		boolean arrived = false;
		while (queue.size > 0 && expanded < MAX_EXPANDED) {
			int at = queue.poll();
			if (stActive[at] == 0) continue;
			expanded++;
			int atCell = stCell[at];
			if ((destInside || !rejoin) && atCell == target) { end = at; arrived = true; break; }
			if (rejoinZone != null && rejoinZone[atCell]) {
				if (firstRejoinHit < 0) firstRejoinHit = expanded;
				else if (expanded - firstRejoinHit >= 4000) break;
			}
			double drop = ground.height[start] - ground.height[atCell];
			double outward = distance(ground, start, atCell);
			// Endpoint progress, rather than accumulated acceleration or path length, gives loops no reward.
			double worth = (safe ? drop : 0.6 * drop + 0.20 * outward) - stCost[at];
			if (drop >= 6 && stLength[at] >= 24 && worth > best) { best = worth; end = at; }
			int atX = atCell % ground.side, atZ = atCell / ground.side;
			int atMove = stMove[at];
			double atAir = stAir[at];
			for (int move = 0; move < RouteFinder.STEPS.length; move++) {
				int toX = atX + RouteFinder.MOVE_CELL_X[move], toZ = atZ + RouteFinder.MOVE_CELL_Z[move];
				if (toX < 0 || toZ < 0 || toX >= ground.side || toZ >= ground.side) continue;
				int to = toX + toZ * ground.side;
				if (to == start || !Ground.open(ground.kind[to])) continue;
				double length = RouteFinder.MOVE_LENGTH[move] * scale;
				double angle = atMove < 0 ? 0 : ANGLES[atMove][move];
				if (angle > Math.PI * 0.76 || atAir > 0 && angle > 0.08) continue;
				double span = atMove < 0 ? length : (length + RouteFinder.MOVE_LENGTH[atMove] * scale) / 2;
				motion.speed = stSpeed[at];
				motion.store = stStore[at];
				motion.height = stHeight[at];
				motion.peak = stPeak[at];
				motion.air = atAir;
				motion.vertical = stVert[at];
				motion.ticks = motion.airborneTicks = motion.loss = 0;
				motion.turn(angle / span, SURFACES[ground.surface[atCell]], ground.steep[atCell]);
				double extra = (safe ? 8 : 1.5) * angle * angle / span + (safe ? 0.3 : 0.08) * angle;
				if (atMove < 0 && guidance != null && guidance.hasHeading()) {
					extra += RouteGuidance.headingPenalty(guidance.headingX(), guidance.headingZ(),
							RouteFinder.MOVE_X[move], RouteFinder.MOVE_Z[move], speed, safe);
				}
				int previous = atCell;
				boolean valid = true;
				byte[] steps = RouteFinder.STEPS[move];
				double along = length / steps.length;
				for (byte step : steps) {
					int cell = previous + RouteFinder.STEP_X[step] + RouteFinder.STEP_Z[step] * ground.side;
					if (!step(ground, previous, cell)) { valid = false; break; }
					double rise = ground.height[cell] - ground.height[previous];
					double slope = slope(ground, cell, move), before = slope(ground, previous, move);
					Surface surface = SURFACES[ground.surface[cell]];
					motion.advance(along, rise, before, slope, surface, scale);
					double basePerBlock = StepCostModel.profileCellBase(ground, cell, ground.kind[cell], safe, false);
					if (safe) {
						double grade = Math.abs(slope), over = Math.max(0, grade - wish.gentle());
						extra += along * (basePerBlock + 0.65 * grade * grade + 6 * over * over);
						extra += 2 * Math.abs(slope - before) + 2 * Math.max(0, -rise - scale);
					} else {
						extra += along * basePerBlock;
						extra += 0.3 * Math.max(0, rise) + 0.4 * Math.max(0, -rise - scale);
					}
					if (corridorDist != null) {
						extra += along * RouteGuidance.corridorPenalty(corridorDist[cell], guidance.stickiness(), safe ? 0.12 : 0.09);
					}
					extra += StepCostModel.profileLowSpeedPenalty(surface, motion.speed, along, rise);
					previous = cell;
				}
				if (!valid) continue;
				extra += safe ? 0.3 * motion.airborneTicks + motion.loss : 0.12 * motion.ticks + 0.035 * motion.airborneTicks + 1.5 * motion.loss;
				double cost = stCost[at] + extra;
				int heading = HEADINGS[move];
				int bucket = heading * 16 + (safe ? 0 : Math.min(3, (int) (motion.speed / 0.5)) * 4 + (motion.store >= 0.5 ? 2 : 0) + (motion.air > 0 ? 1 : 0));
				int slot = -1, worst = -1;
				double worstRank = Double.NEGATIVE_INFINITY;
				int baseSlot = to * LABELS;
				for (int i = baseSlot; i < baseSlot + LABELS; i++) {
					int old = kept[i];
					if (old < 0) { if (slot < 0) slot = i; continue; }
					if (stBucket[old] == bucket) { slot = stCost[old] <= cost ? -2 : i; break; }
					double r = rank(stCost[old], stSpeed[old], stStore[old], safe);
					if (worst < 0 || r > worstRank) { worst = i; worstRank = r; }
				}
				if (slot == -2) continue;
				if (slot < 0) {
					if (rank(cost, motion.speed, motion.store, safe) >= worstRank) continue;
					slot = worst;
				}
				if (kept[slot] >= 0) stActive[kept[slot]] = 0;

				if (labelCount == cap) {
					cap *= 2;
					stCell = Arrays.copyOf(stCell, cap);
					stParent = Arrays.copyOf(stParent, cap);
					stBucket = Arrays.copyOf(stBucket, cap);
					stMove = Arrays.copyOf(stMove, cap);
					stActive = Arrays.copyOf(stActive, cap);
					stCost = Arrays.copyOf(stCost, cap);
					stLength = Arrays.copyOf(stLength, cap);
					stSpeed = Arrays.copyOf(stSpeed, cap);
					stStore = Arrays.copyOf(stStore, cap);
					stHeight = Arrays.copyOf(stHeight, cap);
					stPeak = Arrays.copyOf(stPeak, cap);
					stAir = Arrays.copyOf(stAir, cap);
					stVert = Arrays.copyOf(stVert, cap);
				}

				int next = labelCount++;
				stCell[next] = to;
				stParent[next] = at;
				stBucket[next] = bucket;
				stMove[next] = (byte) move;
				stActive[next] = 1;
				stCost[next] = cost;
				stLength[next] = stLength[at] + length;
				stSpeed[next] = motion.speed;
				stStore[next] = motion.store;
				stHeight[next] = motion.height;
				stPeak[next] = motion.peak;
				stAir[next] = motion.air;
				stVert[next] = motion.vertical;

				kept[slot] = next;
				int prevCheapest = cheapest[to];
				if (prevCheapest < 0 || cost < stCost[prevCheapest]) cheapest[to] = next;
				// Free descent uses a benefit-biased queue to reach useful downhill corridors promptly.
				// This is a bounded approximate search, not an optimal-path proof. Costs remain nonnegative,
				// and reward depends only on endpoint progress, so revisiting a loop cannot farm a benefit.
				double heuristic = target < 0 ? -0.85 * (safe ? ground.height[start] - ground.height[to]
						: 0.6 * (ground.height[start] - ground.height[to]) + 0.20 * distance(ground, start, to))
						: distance(ground, to, target) * (safe ? StepCostModel.LENGTH_SAFE : 0.042);
				queue.add(cost + heuristic, next);
			}
		}

		int join = -1;
		boolean reachedDestination = arrived && wish.there() && ground.inside(wish.x(), wish.z(), 0);
		if (!reachedDestination && rejoin && joinRoute != null && !lost && planOut > planNear) {
			double[] cumCost = new double[planOut - planNear + 1];
			for (int p = planNear + 1; p <= planOut; p++) {
				double segLen = Math.hypot(joinRoute.x[p] - joinRoute.x[p - 1], joinRoute.z[p] - joinRoute.z[p - 1]);
				int c = ground.at(joinRoute.x[p], joinRoute.z[p]);
				double perBlock = StepCostModel.profileCellBase(ground, c, ground.kind[c], safe, false);
				cumCost[p - planNear] = cumCost[p - planNear - 1] + segLen * perBlock;
			}
			double bestScore = Double.POSITIVE_INFINITY;
			int bestLabel = -1;
			for (int point = minJoin; point <= planOut; point = point < planOut && point + 2 > planOut ? planOut : point + 2) {
				int middle = ground.at(joinRoute.x[point], joinRoute.z[point]);
				int chosen = -1;
				for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
					int cx = middle % ground.side + dx, cz = middle / ground.side + dz;
					if (cx < 0 || cz < 0 || cx >= ground.side || cz >= ground.side) continue;
					int candidate = cheapest[cx + cz * ground.side];
					if (candidate >= 0 && (chosen < 0 || stCost[candidate] < stCost[chosen])
							&& clear(ground, worldX(ground, stCell[candidate]), worldZ(ground, stCell[candidate]), joinRoute.x[point], joinRoute.z[point])) {
						chosen = candidate;
					}
				}
				if (chosen >= 0) {
					double score = stCost[chosen] - cumCost[point - planNear] + 0.02 * (point - minJoin);
					if (score < bestScore) {
						bestScore = score;
						bestLabel = chosen;
						join = point;
					}
				}
			}
			if (bestLabel >= 0) end = bestLabel;
			else lost = true;
		} else if (!reachedDestination && plan != null && !lost) {
			for (int point = planOut; point > planNear + 16 && join < 0; point -= 4) {
				int middle = ground.at(plan.x[point], plan.z[point]);
				int chosen = -1;
				for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
					int cx = middle % ground.side + dx, cz = middle / ground.side + dz;
					if (cx < 0 || cz < 0 || cx >= ground.side || cz >= ground.side) continue;
					int candidate = cheapest[cx + cz * ground.side];
					if (candidate >= 0 && (chosen < 0 || stCost[candidate] < stCost[chosen])
							&& clear(ground, worldX(ground, stCell[candidate]), worldZ(ground, stCell[candidate]), plan.x[point], plan.z[point])) {
						chosen = candidate;
					}
				}
				if (chosen >= 0) { end = chosen; join = point; }
			}
			lost = join < 0 && planOut + 1 < plan.size;
		}
		if (wish.there() && !reachedDestination && join < 0) {
			double nearest = Double.POSITIVE_INFINITY;
			for (int label : cheapest) if (label >= 0) {
				double value = stCost[label] + 0.5 * Math.hypot(worldX(ground, stCell[label]) - wish.x(), worldZ(ground, stCell[label]) - wish.z());
				if (value < nearest) { nearest = value; end = label; }
			}
		}
		if (end == 0 || !wish.there() && join < 0 && best <= 0) return null;
		return build(ground, end, stCell, stParent, stMove, speed, joinRoute, join, lost, rejoin, wish);
	}

	private static int findOpenNear(Ground g, double x, double z, int maxRadius) {
		if (!g.inside(x, z, 0)) return -1;
		int middle = g.at(x, z);
		if (Ground.open(g.kind[middle])) return middle;
		int mx = middle % g.side, mz = middle / g.side;
		for (int r = 1; r <= maxRadius; r++) {
			for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
				if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
				int cx = mx + dx, cz = mz + dz;
				if (cx >= 0 && cz >= 0 && cx < g.side && cz < g.side && Ground.open(g.kind[cx + cz * g.side])) return cx + cz * g.side;
			}
		}
		return -1;
	}

	/** Finds an open target cell near {@code preferred} along {@code route}, scanning forward to {@code hi} then back to {@code lo}. */
	private static int findOpenAlong(Ground g, Route route, int preferred, int hi, int lo) {
		int p = Math.max(0, Math.min(route.size - 1, preferred));
		int found = findOpenNear(g, route.x[p], route.z[p], 3);
		if (found >= 0) return found;
		for (int i = p + 2; i <= hi && i < route.size; i += 2) {
			found = findOpenNear(g, route.x[i], route.z[i], 3);
			if (found >= 0) return found;
		}
		for (int i = p - 2; i >= lo && i >= 0; i -= 2) {
			found = findOpenNear(g, route.x[i], route.z[i], 3);
			if (found >= 0) return found;
		}
		return -1;
	}

	private static double rank(double cost, double speed, double store, boolean safe) {
		return cost - (safe ? 0 : 1.5 * speed + 0.2 * store);
	}

	private static double distance(Ground g, int a, int b) {
		return Math.hypot(a % g.side - b % g.side, a / g.side - b / g.side) * g.scale;
	}

	private static double worldX(Ground g, int cell) { return g.fromX + (cell % g.side + 0.5) * g.scale; }
	private static double worldZ(Ground g, int cell) { return g.fromZ + (cell / g.side + 0.5) * g.scale; }
	private static double slope(Ground g, int cell, int move) { return g.gradX[cell] * RouteFinder.MOVE_X[move] + g.gradZ[cell] * RouteFinder.MOVE_Z[move]; }

	private static boolean step(Ground g, int from, int to) {
		if (!Ground.open(g.kind[to])) return false;
		if (!StepCostModel.verticalStepValid(g.height[to] - g.height[from], g.scale)) return false;
		int dx = to % g.side - from % g.side, dz = to / g.side - from / g.side;
		return dx == 0 || dz == 0 || Ground.open(g.kind[from + dx]) && Ground.open(g.kind[from + dz * g.side]);
	}

	/** Check every crossed cell and both sides of diagonal transitions, including during smoothing. */
	static boolean clear(Ground g, double x, double z, double toX, double toZ) {
		if (!g.inside(x, z, 0) || !g.inside(toX, toZ, 0)) return false;
		int parts = Math.max(1, (int) Math.ceil(Math.hypot(toX - x, toZ - z) * 2 / g.scale)), previous = g.at(x, z);
		if (!Ground.open(g.kind[previous])) return false;
		for (int i = 1; i <= parts; i++) {
			int cell = g.at(x + (toX - x) * i / parts, z + (toZ - z) * i / parts);
			if (!step(g, previous, cell)) return false;
			previous = cell;
		}
		return true;
	}

	private static Route build(Ground g, int end, int[] stCell, int[] stParent, byte[] stMove,
			double speed, @Nullable Route plan, int join, boolean lost, boolean rejoin, Wish wish) {
		int chainLen = 0;
		for (int at = end; at >= 0; at = stParent[at]) chainLen++;
		int[] chain = new int[chainLen];
		for (int at = end, i = chainLen - 1; at >= 0; at = stParent[at], i--) chain[i] = at;

		double[] bufX = new double[Math.max(64, chainLen * 4)];
		double[] bufZ = new double[bufX.length];
		int local = 0;
		for (int i = 0; i < chainLen - 1; i++) {
			int a = stCell[chain[i]], b = stCell[chain[i + 1]];
			double x = worldX(g, a), z = worldZ(g, a), toX = worldX(g, b), toZ = worldZ(g, b);
			// A slanted grid move may need its staircase to avoid a corner obstacle.
			if (clear(g, x, z, toX, toZ)) {
				int steps = Math.max(1, (int) Math.ceil(Math.hypot(toX - x, toZ - z)));
				if (local + steps + 2 > bufX.length) {
					int nextCap = Math.max(bufX.length * 2, local + steps + 2);
					bufX = Arrays.copyOf(bufX, nextCap);
					bufZ = Arrays.copyOf(bufZ, nextCap);
				}
				for (int s = 0; s < steps; s++) {
					bufX[local] = x + (toX - x) * s / steps;
					bufZ[local++] = z + (toZ - z) * s / steps;
				}
			} else {
				for (byte step : RouteFinder.STEPS[stMove[chain[i + 1]]]) {
					int next = a + RouteFinder.STEP_X[step] + RouteFinder.STEP_Z[step] * g.side;
					double sx = worldX(g, a), sz = worldZ(g, a), nx = worldX(g, next), nz = worldZ(g, next);
					int steps = Math.max(1, (int) Math.ceil(Math.hypot(nx - sx, nz - sz)));
					if (local + steps + 2 > bufX.length) {
						int nextCap = Math.max(bufX.length * 2, local + steps + 2);
						bufX = Arrays.copyOf(bufX, nextCap);
						bufZ = Arrays.copyOf(bufZ, nextCap);
					}
					for (int s = 0; s < steps; s++) {
						bufX[local] = sx + (nx - sx) * s / steps;
						bufZ[local++] = sz + (nz - sz) * s / steps;
					}
					a = next;
				}
			}
		}
		double endX = worldX(g, stCell[end]), endZ = worldZ(g, stCell[end]);
		if (join >= 0) {
			double jx = plan.x[join], jz = plan.z[join];
			int steps = Math.max(1, (int) Math.ceil(Math.hypot(jx - endX, jz - endZ)));
			if (local + steps + 2 > bufX.length) {
				int nextCap = Math.max(bufX.length * 2, local + steps + 2);
				bufX = Arrays.copyOf(bufX, nextCap);
				bufZ = Arrays.copyOf(bufZ, nextCap);
			}
			for (int s = 0; s < steps; s++) {
				bufX[local] = endX + (jx - endX) * s / steps;
				bufZ[local++] = endZ + (jz - endZ) * s / steps;
			}
			endX = jx;
			endZ = jz;
		}
		if (local + 1 > bufX.length) {
			bufX = Arrays.copyOf(bufX, local + 1);
			bufZ = Arrays.copyOf(bufZ, local + 1);
		}
		bufX[local] = endX;
		bufZ[local++] = endZ;

		int rest = join < 0 ? 0 : plan.size - join - 1;
		double[] xs = new double[local + rest], zs = new double[local + rest];
		System.arraycopy(bufX, 0, xs, 0, local);
		System.arraycopy(bufZ, 0, zs, 0, local);
		// A broader kernel rounds bends over several blocks, with terrain checks at every update.
		double[] oldX = new double[local], oldZ = new double[local];
		for (int pass = 0; pass < (wish.mode() == Mode.SAFE ? 48 : 32); pass++) {
			System.arraycopy(xs, 0, oldX, 0, local);
			System.arraycopy(zs, 0, oldZ, 0, local);
			for (int i = 1; i < local - 1; i++) {
				double x = (oldX[i - 1] + 2 * oldX[i] + oldX[i + 1]) / 4;
				double z = (oldZ[i - 1] + 2 * oldZ[i] + oldZ[i + 1]) / 4;
				int cell = g.at(x, z), old = g.at(oldX[i], oldZ[i]);
				if (g.near[cell] == 1 || g.rough[cell] > g.rough[old] + 0.1) continue;
				if (!clear(g, xs[i - 1], zs[i - 1], x, z) || !clear(g, x, z, oldX[i + 1], oldZ[i + 1])) continue;
				if (wish.mode() == Mode.SAFE) {
					double dx = oldX[i + 1] - xs[i - 1], dz = oldZ[i + 1] - zs[i - 1], length = Math.max(0.01, Math.hypot(dx, dz));
					double grade = Math.abs(g.gradX[cell] * dx + g.gradZ[cell] * dz) / length;
					double was = Math.abs(g.gradX[old] * dx + g.gradZ[old] * dz) / length;
					if (grade > Math.max(wish.gentle(), was) + 0.025) continue;
				}
				xs[i] = x; zs[i] = z;
			}
		}
		float[] heights = new float[xs.length];
		byte[] surfaces = new byte[xs.length];
		for (int i = 0; i < local; i++) { heights[i] = g.level(xs[i], zs[i]); surfaces[i] = g.surface[g.at(xs[i], zs[i])]; }
		int keptSeen = 0;
		if (rest > 0) {
			System.arraycopy(plan.x, join + 1, xs, local, rest);
			System.arraycopy(plan.z, join + 1, zs, local, rest);
			System.arraycopy(plan.surface, join + 1, surfaces, local, rest);
			keptSeen = rejoin && join + 1 < plan.seen ? plan.seen - 1 - join : 0;
			double higher = heights[local - 1] - plan.ground[join];
			for (int i = 0; i < rest; i++) {
				heights[local + i] = i < keptSeen
						? plan.ground[join + 1 + i]
						: (float) (plan.ground[join + 1 + i] + higher * Math.max(0, 1 - (i + 1.0) / 64));
			}
		}
		Route route = new Route(g.scale == 1 ? g : null, xs, zs, heights, surfaces, g.scale == 1 ? local + keptSeen : 0, lost, speed);
		measure(g, route, speed, local);
		if (keptSeen > 0) {
			System.arraycopy(plan.speed, join + 1, route.speed, local, keptSeen);
		}
		return !wish.there() && (route.drop < 6 || route.length < 24) ? null : route;
	}

	/** Recompute display estimates along the smoothed path, using actual spacing rather than point count. */
	private static void measure(Ground g, Route route, double speed, int local) {
		double[] distance = new double[route.size];
		for (int i = 1; i < route.size; i++) distance[i] = distance[i - 1] + Math.hypot(route.x[i] - route.x[i - 1], route.z[i] - route.z[i - 1]);
		for (int i = 0; i < route.size; i++) {
			int from = Math.max(0, i - 6), to = Math.min(route.size - 1, i + 6);
			route.slope[i] = (float) ((route.ground[from] - route.ground[to]) / Math.max(0.01, distance[to] - distance[from]));
		}
		RouteMotion motion = new RouteMotion(speed);
		double previousX = 0, previousZ = 0, previousLength = 0;
		for (int i = 1; i < local; i++) {
			double dx = route.x[i] - route.x[i - 1], dz = route.z[i] - route.z[i - 1], along = Math.hypot(dx, dz);
			if (along < 1.0E-6) { route.speed[i] = route.speed[i - 1]; continue; }
			dx /= along; dz /= along;
			int from = g.at(route.x[i - 1], route.z[i - 1]), to = g.at(route.x[i], route.z[i]);
			Surface surface = SURFACES[route.surface[i]];
			if (previousLength > 0) {
				double angle = Math.acos(Math.max(-1, Math.min(1, dx * previousX + dz * previousZ)));
				motion.turn(2 * angle / (along + previousLength), surface, g.steep[from]);
			}
			motion.advance(along, route.ground[i] - route.ground[i - 1], g.gradX[from] * dx + g.gradZ[from] * dz,
					g.gradX[to] * dx + g.gradZ[to] * dz, surface);
			route.speed[i] = surface.skiable() && motion.speed > surface.push + 0.01 ? (float) motion.speed : 0;
			previousX = dx; previousZ = dz; previousLength = along;
		}
	}
}
