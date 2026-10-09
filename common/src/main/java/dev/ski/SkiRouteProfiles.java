package dev.ski;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.PriorityQueue;

import dev.ski.SkiRoute.Ground;
import dev.ski.SkiRoute.Mode;
import dev.ski.SkiRoute.Wish;

/** Direction- and speed-aware, bounded multi-label planning for the two optional route profiles. */
final class SkiRouteProfiles {
	private static final int LABELS = 6, MAX_EXPANDED = 160_000;
	private static final SkiTerrain.Surface[] SURFACES = SkiTerrain.Surface.values();
	private static final double[][] ANGLES = new double[40][40];
	private static final int[] HEADINGS = new int[40];
	static {
		for (int a = 0; a < 40; a++) {
			HEADINGS[a] = Math.floorMod((int) Math.round(Math.atan2(SkiRoute.MOVE_Z[a], SkiRoute.MOVE_X[a]) * 8 / Math.PI), 16);
			for (int b = 0; b < 40; b++) ANGLES[a][b] = Math.acos(Math.max(-1, Math.min(1,
					SkiRoute.MOVE_X[a] * SkiRoute.MOVE_X[b] + SkiRoute.MOVE_Z[a] * SkiRoute.MOVE_Z[b])));
		}
	}

	private static final class Label {
		final int cell, move, bucket, order;
		final double cost, priority, length;
		final SkiRouteMotion motion;
		final Label parent;
		boolean active = true;

		Label(int cell, int move, int bucket, int order, double cost, double priority, double length, SkiRouteMotion motion, Label parent) {
			this.cell = cell; this.move = move; this.bucket = bucket; this.order = order;
			this.cost = cost; this.priority = priority; this.length = length; this.motion = motion.copy(); this.parent = parent;
		}
	}

	static SkiRoute find(Ground ground, double x, double z, double speed, SkiRoute plan, Wish wish) {
		int start = ground.at(x, z), size = ground.height.length, scale = ground.scale;
		boolean safe = wish.mode() == Mode.SAFE;
		int planNear = plan == null ? -1 : plan.nearest(x, z, 0, plan.size - 1), planOut = planNear;
		boolean lost = plan != null && Math.hypot(plan.x[planNear] - x, plan.z[planNear] - z) > 96;
		if (plan != null && !lost) {
			while (planOut + 1 < plan.size && ground.inside(plan.x[planOut + 1], plan.z[planOut + 1], 8)) planOut++;
		}
		int target = wish.there() && ground.inside(wish.x(), wish.z(), 0) ? ground.at(wish.x(), wish.z())
				: plan != null && !lost && planOut > planNear + 16 ? ground.at(plan.x[planOut], plan.z[planOut]) : -1;
		Label[] kept = new Label[size * LABELS], cheapest = new Label[size];
		PriorityQueue<Label> queue = new PriorityQueue<>(Comparator.comparingDouble((Label label) -> label.priority).thenComparingInt(label -> label.order));
		SkiRouteMotion initial = new SkiRouteMotion(speed), motion = new SkiRouteMotion(0);
		Label first = new Label(start, -1, -1, 0, 0, 0, 0, initial, null), end = first;
		kept[start * LABELS] = cheapest[start] = first;
		queue.add(first);
		double best = 0;
		int order = 1, expanded = 0;
		boolean arrived = false;
		while (!queue.isEmpty() && expanded < MAX_EXPANDED) {
			Label at = queue.poll();
			if (!at.active) continue;
			expanded++;
			if (at.cell == target) { end = at; arrived = true; break; }
			double drop = ground.height[start] - ground.height[at.cell];
			double outward = distance(ground, start, at.cell);
			// Endpoint progress, rather than accumulated acceleration or path length, gives loops no reward.
			double worth = (safe ? drop : 0.6 * drop + 0.20 * outward) - at.cost;
			if (drop >= 6 && at.length >= 24 && worth > best) { best = worth; end = at; }
			int atX = at.cell % ground.side, atZ = at.cell / ground.side;
			for (int move = 0; move < SkiRoute.STEPS.length; move++) {
				int toX = atX + SkiRoute.MOVE_CELL_X[move], toZ = atZ + SkiRoute.MOVE_CELL_Z[move];
				if (toX < 0 || toZ < 0 || toX >= ground.side || toZ >= ground.side) continue;
				int to = toX + toZ * ground.side;
				if (to == start || !open(ground.kind[to])) continue;
				double length = SkiRoute.MOVE_LENGTH[move] * scale;
				double angle = at.move < 0 ? 0 : ANGLES[at.move][move];
				if (angle > Math.PI * 0.76 || at.motion.air > 0 && angle > 0.08) continue;
				double span = at.move < 0 ? length : (length + SkiRoute.MOVE_LENGTH[at.move] * scale) / 2;
				motion.set(at.motion);
				motion.turn(angle / span, SURFACES[ground.surface[at.cell]], ground.steep[at.cell]);
				double extra = (safe ? 8 : 1.5) * angle * angle / span + (safe ? 0.3 : 0.08) * angle;
				int previous = at.cell;
				boolean valid = true;
				for (byte step : SkiRoute.STEPS[move]) {
					int cell = previous + SkiRoute.STEP_X[step] + SkiRoute.STEP_Z[step] * ground.side;
					if (!step(ground, previous, cell)) { valid = false; break; }
					double along = length / SkiRoute.STEPS[move].length, rise = ground.height[cell] - ground.height[previous];
					double slope = slope(ground, cell, move), before = slope(ground, previous, move);
					SkiTerrain.Surface surface = SURFACES[ground.surface[cell]];
					motion.advance(along, rise, before, slope, surface, scale);
					double rough = Math.max(0, ground.rough[cell] - 0.25);
					double trees = ground.near[cell] == 1 ? 0.8 : ground.near[cell] == 2 ? 0.2 : ground.kind[cell] == SkiRoute.WOODED ? 0.12 : 0;
					if (safe) {
						double grade = Math.abs(slope), over = Math.max(0, grade - wish.gentle());
						extra += along * (0.025 + 0.65 * grade * grade + 6 * over * over + 1.2 * rough + trees);
						extra += 2 * Math.abs(slope - before) + 2 * Math.max(0, -rise - scale);
					} else {
						extra += along * (0.012 + 0.18 * rough + 0.3 * trees);
						extra += 0.3 * Math.max(0, rise) + 0.4 * Math.max(0, -rise - scale);
					}
					if (!surface.skiable()) extra += along * 0.8 + 2.5 * Math.max(0, rise);
					else if (motion.speed <= surface.push + 0.01) extra += along * 0.2 + 2.5 * Math.max(0, rise);
					previous = cell;
				}
				if (!valid) continue;
				extra += safe ? 0.3 * motion.airborneTicks + motion.loss : 0.12 * motion.ticks + 0.035 * motion.airborneTicks + 1.5 * motion.loss;
				double cost = at.cost + extra;
				int heading = HEADINGS[move];
				int bucket = heading * 16 + (safe ? 0 : Math.min(3, (int) (motion.speed / 0.5)) * 4 + (motion.store >= 0.5 ? 2 : 0) + (motion.air > 0 ? 1 : 0));
				int slot = -1, worst = -1;
				for (int i = to * LABELS; i < (to + 1) * LABELS; i++) {
					Label old = kept[i];
					if (old == null) { if (slot < 0) slot = i; continue; }
					if (old.bucket == bucket) { slot = old.cost <= cost ? -2 : i; break; }
					if (worst < 0 || rank(old, safe) > rank(kept[worst], safe)) worst = i;
				}
				if (slot == -2) continue;
				if (slot < 0) {
					if (cost - (safe ? 0 : 1.5 * motion.speed + 0.2 * motion.store) >= rank(kept[worst], safe)) continue;
					slot = worst;
				}
				if (kept[slot] != null) kept[slot].active = false;
				// Free descent uses a benefit-biased queue to reach useful downhill corridors promptly.
				// This is a bounded approximate search, not an optimal-path proof. Costs remain nonnegative,
				// and reward depends only on endpoint progress, so revisiting a loop cannot farm a benefit.
				double heuristic = target < 0 ? -0.85 * (safe ? ground.height[start] - ground.height[to]
						: 0.6 * (ground.height[start] - ground.height[to]) + 0.20 * distance(ground, start, to))
						: distance(ground, to, target) * (safe ? 0.025 : 0.042);
				Label next = new Label(to, move, bucket, order++, cost, cost + heuristic, at.length + length, motion, at);
				kept[slot] = next;
				if (cheapest[to] == null || cost < cheapest[to].cost) cheapest[to] = next;
				queue.add(next);
			}
		}

		int join = -1;
		boolean reachedDestination = arrived && wish.there() && ground.inside(wish.x(), wish.z(), 0);
		if (!reachedDestination && plan != null && !lost) {
			for (int point = planOut; point > planNear + 16 && join < 0; point -= 4) {
				int middle = ground.at(plan.x[point], plan.z[point]);
				Label chosen = null;
				for (int dz = -3; dz <= 3; dz++) for (int dx = -3; dx <= 3; dx++) {
					int cx = middle % ground.side + dx, cz = middle / ground.side + dz;
					if (cx < 0 || cz < 0 || cx >= ground.side || cz >= ground.side) continue;
					Label candidate = cheapest[cx + cz * ground.side];
					if (candidate != null && (chosen == null || candidate.cost < chosen.cost)
							&& clear(ground, worldX(ground, candidate.cell), worldZ(ground, candidate.cell), plan.x[point], plan.z[point])) chosen = candidate;
				}
				if (chosen != null) { end = chosen; join = point; }
			}
			lost = join < 0 && planOut + 1 < plan.size;
		}
		if (wish.there() && !reachedDestination && join < 0) {
			double nearest = Double.POSITIVE_INFINITY;
			for (Label label : cheapest) if (label != null) {
				double value = label.cost + 0.5 * Math.hypot(worldX(ground, label.cell) - wish.x(), worldZ(ground, label.cell) - wish.z());
				if (value < nearest) { nearest = value; end = label; }
			}
		}
		if (end == first || !wish.there() && join < 0 && best <= 0) return null;
		return build(ground, end, speed, plan, join, lost, wish);
	}

	private static double rank(Label label, boolean safe) { return label.cost - (safe ? 0 : 1.5 * label.motion.speed + 0.2 * label.motion.store); }
	private static double distance(Ground g, int a, int b) { return Math.hypot(a % g.side - b % g.side, a / g.side - b / g.side) * g.scale; }
	private static double worldX(Ground g, int cell) { return g.fromX + (cell % g.side + 0.5) * g.scale; }
	private static double worldZ(Ground g, int cell) { return g.fromZ + (cell / g.side + 0.5) * g.scale; }
	private static double slope(Ground g, int cell, int move) { return g.gradX[cell] * SkiRoute.MOVE_X[move] + g.gradZ[cell] * SkiRoute.MOVE_Z[move]; }
	private static boolean open(byte kind) { return kind == SkiRoute.OPEN || kind == SkiRoute.WOODED; }

	private static boolean step(Ground g, int from, int to) {
		if (!open(g.kind[to])) return false;
		double rise = g.height[to] - g.height[from];
		if (rise > 1.01 * g.scale || rise < (g.scale == 1 ? -3.01 : -2 * g.scale)) return false;
		int dx = to % g.side - from % g.side, dz = to / g.side - from / g.side;
		return dx == 0 || dz == 0 || open(g.kind[from + dx]) && open(g.kind[from + dz * g.side]);
	}

	/** Check every crossed cell and both sides of diagonal transitions, including during smoothing. */
	static boolean clear(Ground g, double x, double z, double toX, double toZ) {
		if (!g.inside(x, z, 0) || !g.inside(toX, toZ, 0)) return false;
		int parts = Math.max(1, (int) Math.ceil(Math.hypot(toX - x, toZ - z) * 2 / g.scale)), previous = g.at(x, z);
		if (!open(g.kind[previous])) return false;
		for (int i = 1; i <= parts; i++) {
			int cell = g.at(x + (toX - x) * i / parts, z + (toZ - z) * i / parts);
			if (!step(g, previous, cell)) return false;
			previous = cell;
		}
		return true;
	}

	private static SkiRoute build(Ground g, Label end, double speed, SkiRoute plan, int join, boolean lost, Wish wish) {
		ArrayList<Label> labels = new ArrayList<>();
		for (Label at = end; at != null; at = at.parent) labels.add(at);
		Collections.reverse(labels);
		ArrayList<double[]> points = new ArrayList<>();
		for (int i = 0; i < labels.size() - 1; i++) {
			int a = labels.get(i).cell, b = labels.get(i + 1).cell;
			double x = worldX(g, a), z = worldZ(g, a), toX = worldX(g, b), toZ = worldZ(g, b);
			// A slanted grid move may need its staircase to avoid a corner obstacle.
			if (clear(g, x, z, toX, toZ)) append(points, x, z, toX, toZ);
			else for (byte step : SkiRoute.STEPS[labels.get(i + 1).move]) {
				int next = a + SkiRoute.STEP_X[step] + SkiRoute.STEP_Z[step] * g.side;
				append(points, worldX(g, a), worldZ(g, a), worldX(g, next), worldZ(g, next));
				a = next;
			}
		}
		double endX = worldX(g, end.cell), endZ = worldZ(g, end.cell);
		if (join >= 0) {
			append(points, endX, endZ, plan.x[join], plan.z[join]);
			endX = plan.x[join]; endZ = plan.z[join];
		}
		points.add(new double[] {endX, endZ});
		int local = points.size(), rest = join < 0 ? 0 : plan.size - join - 1;
		double[] xs = new double[local + rest], zs = new double[xs.length];
		for (int i = 0; i < local; i++) { xs[i] = points.get(i)[0]; zs[i] = points.get(i)[1]; }
		// A broader kernel rounds bends over several blocks, with terrain checks at every update.
		for (int pass = 0; pass < (wish.mode() == Mode.SAFE ? 48 : 32); pass++) {
			double[] oldX = Arrays.copyOf(xs, local), oldZ = Arrays.copyOf(zs, local);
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
		if (rest > 0) {
			System.arraycopy(plan.x, join + 1, xs, local, rest);
			System.arraycopy(plan.z, join + 1, zs, local, rest);
			System.arraycopy(plan.surface, join + 1, surfaces, local, rest);
			double higher = heights[local - 1] - plan.ground[join];
			for (int i = 0; i < rest; i++) heights[local + i] = (float) (plan.ground[join + 1 + i] + higher * Math.max(0, 1 - (i + 1.0) / 64));
		}
		SkiRoute route = new SkiRoute(g.scale == 1 ? g : null, xs, zs, heights, surfaces, g.scale == 1 ? local : 0, lost, speed);
		measure(g, route, speed, local);
		return !wish.there() && (route.drop < 6 || route.length < 24) ? null : route;
	}

	/** Recompute display estimates along the smoothed path, using actual spacing rather than point count. */
	private static void measure(Ground g, SkiRoute route, double speed, int local) {
		double[] distance = new double[route.size];
		for (int i = 1; i < route.size; i++) distance[i] = distance[i - 1] + Math.hypot(route.x[i] - route.x[i - 1], route.z[i] - route.z[i - 1]);
		for (int i = 0; i < route.size; i++) {
			int from = Math.max(0, i - 6), to = Math.min(route.size - 1, i + 6);
			route.slope[i] = (float) ((route.ground[from] - route.ground[to]) / Math.max(0.01, distance[to] - distance[from]));
		}
		SkiRouteMotion motion = new SkiRouteMotion(speed);
		double previousX = 0, previousZ = 0, previousLength = 0;
		for (int i = 1; i < local; i++) {
			double dx = route.x[i] - route.x[i - 1], dz = route.z[i] - route.z[i - 1], along = Math.hypot(dx, dz);
			if (along < 1.0E-6) { route.speed[i] = route.speed[i - 1]; continue; }
			dx /= along; dz /= along;
			int from = g.at(route.x[i - 1], route.z[i - 1]), to = g.at(route.x[i], route.z[i]);
			SkiTerrain.Surface surface = SURFACES[route.surface[i]];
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

	private static void append(ArrayList<double[]> points, double x, double z, double toX, double toZ) {
		int steps = Math.max(1, (int) Math.ceil(Math.hypot(toX - x, toZ - z)));
		for (int i = 0; i < steps; i++) points.add(new double[] {x + (toX - x) * i / steps, z + (toZ - z) * i / steps});
	}
}
