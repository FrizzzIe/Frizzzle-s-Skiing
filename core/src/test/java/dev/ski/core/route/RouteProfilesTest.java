package dev.ski.core.route;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.function.DoubleBinaryOperator;
import dev.ski.core.terrain.Surface;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

class RouteProfilesTest {
	static Ground terrain(int reach, int scale, DoubleBinaryOperator height) {
		Ground ground = new Ground(0, 0, reach, scale);
		Arrays.fill(ground.kind, Route.OPEN);
		Arrays.fill(ground.surface, (byte) Surface.SNOW.ordinal());
		for (int cell = 0; cell < ground.height.length; cell++) {
			double x = ground.fromX + (cell % ground.side + 0.5) * scale;
			double z = ground.fromZ + (cell / ground.side + 0.5) * scale;
			ground.height[cell] = (float) height.applyAsDouble(x, z);
		}
		return ground;
	}

	static Route find(Ground ground, double x, double z, double speed, Route.Wish wish) {
		return RouteFinder.find(ground, x, ground.height[ground.at(x, z)], z, speed, null, wish);
	}

	static double meanGrade(Route route) { return Arrays.stream(toDouble(route.slope)).map(Math::abs).average().orElseThrow(); }
	static double[] toDouble(float[] values) { double[] result = new double[values.length]; for (int i = 0; i < result.length; i++) result[i] = values[i]; return result; }

	@Test
	void safeTraversesAnOpenSteepFaceWhileFastUsesTheFallLine() {
		Route safe = find(terrain(48, 1, (x, z) -> 200 - z * 0.65), 0.5, -30.5, 0,
				Route.Wish.down(0.25F).withMode(Route.Mode.SAFE));
		Route fast = find(terrain(48, 1, (x, z) -> 200 - z * 0.65), 0.5, -30.5, 0,
				Route.Wish.down(0.25F).withMode(Route.Mode.FAST));
		assertNotNull(safe, "safe route"); assertNotNull(fast, "fast route");
		System.out.printf("safe grade %.3f fast %.3f; lengths %.1f %.1f%n", meanGrade(safe), meanGrade(fast), safe.length, fast.length);
		assertTrue(meanGrade(safe) < meanGrade(fast) * 0.8);
		assertTrue(safe.length > safe.drop / 0.5);
		assertTrue(meanGrade(safe) < 0.4, "Safe mode should strongly favor traversing a 0.65 slope");
	}

	@Test
	void fastestChoosesEarlyAccelerationBetweenEqualLengthBranches() {
		Ground g = terrain(48, 1, (x, z) -> {
			double t = Math.max(0, Math.min(1, (z + 40) / 80));
			return 200 - 30 * (x < 0 ? 2 * t - t * t : t * t);
		});
		for (int cell = 0; cell < g.height.length; cell++) {
			double x = g.fromX + cell % g.side + 0.5, z = g.fromZ + cell / g.side + 0.5;
			double t = Math.max(0, Math.min(1, (z + 40) / 80)), lane = 14 * Math.sin(Math.PI * t);
			if (z < -40 || z > 40 || Math.abs(Math.abs(x) - lane) > 3.5) g.kind[cell] = Route.WET;
		}
		Route route = find(g, -0.5, -39.5, 0, Route.Wish.to(1F / 3, -0.5, 39.5).withMode(Route.Mode.FAST));
		assertNotNull(route);
		int middle = route.nearest(0, 0, 0, route.size - 1);
		System.out.printf("early branch x %.2f end %.2f %.2f%n", route.x[middle], route.x[route.size - 1], route.z[route.size - 1]);
		assertTrue(route.x[middle] < -8, "The early downhill branch should win over the late descent");
		assertEquals(39.5, route.z[route.size - 1], 1);
		assertClear(g, route);
	}

	@Test
	void safeRoundsTheBendAndDoesNotSmoothThroughTrees() {
		Ground g = terrain(48, 1, (x, z) -> 200 - z * 0.18);
		for (int cell = 0; cell < g.height.length; cell++) {
			int x = g.fromX + cell % g.side, z = g.fromZ + cell / g.side;
			if (z >= -3 && z <= 3 && x < 14) g.kind[cell] = Route.TREE;
		}
		Route route = find(g, -20.5, -30.5, 0.5, Route.Wish.to(0.3F, -20.5, 30.5).withMode(Route.Mode.SAFE));
		assertNotNull(route);
		assertEquals(30.5, route.z[route.size - 1], 1);
		double peak = 0;
		for (int i = 2; i < route.size - 2; i++) {
			double ax = route.x[i] - route.x[i - 2], az = route.z[i] - route.z[i - 2];
			double bx = route.x[i + 2] - route.x[i], bz = route.z[i + 2] - route.z[i];
			peak = Math.max(peak, Math.acos(Math.max(-1, Math.min(1, (ax * bx + az * bz) / Math.hypot(ax, az) / Math.hypot(bx, bz)))));
		}
		System.out.printf("safe peak turn over four blocks %.1f deg%n", Math.toDegrees(peak));
		assertTrue(peak < Math.PI / 4, "A wide open detour should not contain abrupt right-angle bends");
		assertClear(g, route);
	}

	@Test
	void freeRoutesNeedDescentAndCannotFarmFlatGroundForSpeedReward() {
		for (Route.Mode mode : new Route.Mode[] {Route.Mode.SAFE, Route.Mode.FAST}) {
			assertNull(find(terrain(24, 1, (x, z) -> 200), 0.5, 0.5, 2, Route.Wish.down(0.3F).withMode(mode)));
		}
	}

	@Test
	void flightKeepsVerticalGravityButDoesNotReceiveGroundAcceleration() {
		RouteMotion convex = new RouteMotion(2), concave = new RouteMotion(2);
		convex.advance(10, -5, 0, -1, Surface.SNOW);
		concave.advance(10, -5, -1, 0, Surface.SNOW);
		assertTrue(convex.airborneTicks > 0);
		assertEquals(0, concave.airborneTicks);
		assertTrue(convex.vertical < 0);
		assertTrue(concave.speed > convex.speed);
	}

	@Test
	void localProfilesJoinAndContinueTheCoarsePlan() {
		Route plan = Route.of(new double[] {0.5, 0.5}, new double[] {-30.5, 149.5}, new float[] {206.1F, 170.1F}, new byte[] {0, 0});
		for (Route.Mode mode : new Route.Mode[] {Route.Mode.SAFE, Route.Mode.FAST}) {
			Ground g = terrain(48, 1, (x, z) -> 200 - z * 0.2);
			Route route = RouteFinder.find(g, 0.5, g.height[g.at(0.5, -30.5)], -30.5, 0.7, plan, Route.Wish.down(0.3F).withMode(mode));
			assertNotNull(route);
			assertFalse(route.lost);
			assertTrue(route.seen > 24 && route.seen < route.size);
			assertEquals(plan.z[plan.size - 1], route.z[route.size - 1]);
			for (int i = 1; i < route.seen; i++) assertTrue(RouteProfiles.clear(g, route.x[i - 1], route.z[i - 1], route.x[i], route.z[i]));
		}
	}

	@Test
	void unreachableDestinationsStopBeforeWaterAndUnknownTerrain() {
		for (byte obstacle : new byte[] {Route.WET, Route.UNSEEN}) for (Route.Mode mode : new Route.Mode[] {Route.Mode.SAFE, Route.Mode.FAST}) {
			Ground g = terrain(24, 1, (x, z) -> 200 - z * 0.2);
			for (int cell = 0; cell < g.kind.length; cell++) if (g.fromZ + cell / g.side >= 0) g.kind[cell] = obstacle;
			Route route = find(g, 0.5, -20.5, 0.5, Route.Wish.to(0.3F, 0.5, 20.5).withMode(mode));
			assertNotNull(route);
			assertTrue(route.z[route.size - 1] < 0);
			assertClear(g, route);
		}
	}

	@Test
	void broadTurnsRetainMoreSpeedThanRightAngleCorners() {
		RouteMotion broad = new RouteMotion(1.4), sharp = new RouteMotion(1.4);
		broad.turn(1.0 / 40, Surface.SNOW, 0.3);
		sharp.turn(Math.PI / 2 / 2, Surface.SNOW, 0.3);
		assertTrue(broad.speed > sharp.speed * 2);
		assertTrue(sharp.ticks > broad.ticks);
	}

	@Test
	void longDownhillCarriesSpeedOntoTheRunout() {
		RouteMotion motion = new RouteMotion(0);
		motion.advance(80, -40, -0.5, -0.5, Surface.SNOW);
		double fast = motion.speed;
		assertTrue(motion.store > 1.0, "40-block downhill should bank substantial momentum even in a tuck: " + motion.store);
		motion.advance(80, 0, 0, 0, Surface.SNOW);
		assertTrue(motion.speed > 0.95 * fast, "stored momentum should sustain speed across a long flat runout");
	}

	@Test
	void storedMomentumNeverLiftsASkierHigherThanWhereTheyStarted() {
		// Drop 20 blocks into a valley, then climb back up 20 blocks to the starting height (y = 0).
		RouteMotion motion = new RouteMotion(0);
		motion.advance(50, -20, -0.4, -0.4, Surface.SNOW);
		assertTrue(motion.store > 0.5);
		motion.advance(50, 20, 0.4, 0.4, Surface.SNOW);
		// By the starting elevation (y = 0), momentum must be spent down to crawling/poling speed rather than flying over the rim.
		assertEquals(0, motion.height, 1.0E-6);
		assertTrue(motion.speed <= Surface.SNOW.push + 0.12, "climbing back to starting height should spend kinetic energy: " + motion.speed);
	}

	@Test
	void routeFinderRestoresCallerGroundStartCellAcrossAllModes() {
		for (Route.Mode mode : Route.Mode.values()) {
			Ground g = terrain(64, 4, (x, z) -> 200 - z * 0.25);
			int start = g.at(0.5, 0.5);
			float originalHeight = g.height[start];
			g.kind[start] = Route.WOODED;
			Route route = RouteFinder.find(g, 0.5, originalHeight + 7.5, 0.5, 0.5, null, Route.Wish.down(0.3F).withMode(mode));
			assertNotNull(route, mode + " route");
			assertEquals(originalHeight, g.height[start], "Caller Ground height[start] must be restored after " + mode);
			assertEquals(Route.WOODED, g.kind[start], "Caller Ground kind[start] must be restored after " + mode);
		}
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.route.benchmark", matches = "true")
	void maximumMapProfilesComplete() {
		for (Route.Mode mode : new Route.Mode[] {Route.Mode.SAFE, Route.Mode.FAST}) {
			long start = System.nanoTime();
			Route route = find(terrain(4096, 16, (x, z) -> 500 - Math.max(0, z) * 0.2), 0.5, 0.5, 0, Route.Wish.down(0.3F).withMode(mode));
			System.out.printf("%s maximum grid: %.1f ms, length %.1f%n", mode, (System.nanoTime() - start) / 1e6, route == null ? 0 : route.length);
			assertNotNull(route);
			assertTrue(route.length > 4096 * 0.75, "The planning budget should still reach the far downhill corridor");
		}
	}

	static void assertClear(Ground g, Route route) {
		for (int i = 1; i < route.size; i++) assertTrue(RouteProfiles.clear(g, route.x[i - 1], route.z[i - 1], route.x[i], route.z[i]), "Obstacle on segment " + i);
	}
}
