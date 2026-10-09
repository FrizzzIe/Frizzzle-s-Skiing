package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.function.DoubleBinaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

class SkiRouteProfilesTest {
	static SkiRoute.Ground terrain(int reach, int scale, DoubleBinaryOperator height) {
		SkiRoute.Ground ground = new SkiRoute.Ground(0, 0, reach, scale);
		Arrays.fill(ground.kind, SkiRoute.OPEN);
		Arrays.fill(ground.surface, (byte) SkiTerrain.Surface.SNOW.ordinal());
		for (int cell = 0; cell < ground.height.length; cell++) {
			double x = ground.fromX + (cell % ground.side + 0.5) * scale;
			double z = ground.fromZ + (cell / ground.side + 0.5) * scale;
			ground.height[cell] = (float) height.applyAsDouble(x, z);
		}
		return ground;
	}

	static SkiRoute find(SkiRoute.Ground ground, double x, double z, double speed, SkiRoute.Wish wish) {
		return SkiRoute.find(ground, x, ground.height[ground.at(x, z)], z, speed, null, wish);
	}

	static double meanGrade(SkiRoute route) { return Arrays.stream(toDouble(route.slope)).map(Math::abs).average().orElseThrow(); }
	static double[] toDouble(float[] values) { double[] result = new double[values.length]; for (int i = 0; i < result.length; i++) result[i] = values[i]; return result; }

	@Test
	void safeTraversesAnOpenSteepFaceWhileFastUsesTheFallLine() {
		SkiRoute safe = find(terrain(48, 1, (x, z) -> 200 - z * 0.65), 0.5, -30.5, 0,
				SkiRoute.Wish.down(0.25F).withMode(SkiRoute.Mode.SAFE));
		SkiRoute fast = find(terrain(48, 1, (x, z) -> 200 - z * 0.65), 0.5, -30.5, 0,
				SkiRoute.Wish.down(0.25F).withMode(SkiRoute.Mode.FAST));
		assertNotNull(safe, "safe route"); assertNotNull(fast, "fast route");
		System.out.printf("safe grade %.3f fast %.3f; lengths %.1f %.1f%n", meanGrade(safe), meanGrade(fast), safe.length, fast.length);
		assertTrue(meanGrade(safe) < meanGrade(fast) * 0.8);
		assertTrue(safe.length > safe.drop / 0.5);
		assertTrue(meanGrade(safe) < 0.4, "Safe mode should strongly favor traversing a 0.65 slope");
	}

	@Test
	void fastestChoosesEarlyAccelerationBetweenEqualLengthBranches() {
		SkiRoute.Ground g = terrain(48, 1, (x, z) -> {
			double t = Math.max(0, Math.min(1, (z + 40) / 80));
			return 200 - 30 * (x < 0 ? 2 * t - t * t : t * t);
		});
		for (int cell = 0; cell < g.height.length; cell++) {
			double x = g.fromX + cell % g.side + 0.5, z = g.fromZ + cell / g.side + 0.5;
			double t = Math.max(0, Math.min(1, (z + 40) / 80)), lane = 14 * Math.sin(Math.PI * t);
			if (z < -40 || z > 40 || Math.abs(Math.abs(x) - lane) > 3.5) g.kind[cell] = SkiRoute.WET;
		}
		SkiRoute route = find(g, -0.5, -39.5, 0, SkiRoute.Wish.to(1F / 3, -0.5, 39.5).withMode(SkiRoute.Mode.FAST));
		assertNotNull(route);
		int middle = route.nearest(0, 0, 0, route.size - 1);
		System.out.printf("early branch x %.2f end %.2f %.2f%n", route.x[middle], route.x[route.size - 1], route.z[route.size - 1]);
		assertTrue(route.x[middle] < -8, "The early downhill branch should win over the late descent");
		assertEquals(39.5, route.z[route.size - 1], 1);
		assertClear(g, route);
	}

	@Test
	void safeRoundsTheBendAndDoesNotSmoothThroughTrees() {
		SkiRoute.Ground g = terrain(48, 1, (x, z) -> 200 - z * 0.18);
		for (int cell = 0; cell < g.height.length; cell++) {
			int x = g.fromX + cell % g.side, z = g.fromZ + cell / g.side;
			if (z >= -3 && z <= 3 && x < 14) g.kind[cell] = SkiRoute.TREE;
		}
		SkiRoute route = find(g, -20.5, -30.5, 0.5, SkiRoute.Wish.to(0.3F, -20.5, 30.5).withMode(SkiRoute.Mode.SAFE));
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
		for (SkiRoute.Mode mode : new SkiRoute.Mode[] {SkiRoute.Mode.SAFE, SkiRoute.Mode.FAST}) {
			assertNull(find(terrain(24, 1, (x, z) -> 200), 0.5, 0.5, 2, SkiRoute.Wish.down(0.3F).withMode(mode)));
		}
	}

	@Test
	void flightKeepsVerticalGravityButDoesNotReceiveGroundAcceleration() {
		SkiRouteMotion convex = new SkiRouteMotion(2), concave = new SkiRouteMotion(2);
		convex.advance(10, -5, 0, -1, SkiTerrain.Surface.SNOW);
		concave.advance(10, -5, -1, 0, SkiTerrain.Surface.SNOW);
		assertTrue(convex.airborneTicks > 0);
		assertEquals(0, concave.airborneTicks);
		assertTrue(convex.vertical < 0);
		assertTrue(concave.speed > convex.speed);
	}

	@Test
	void localProfilesJoinAndContinueTheCoarsePlan() {
		SkiRoute plan = SkiRoute.of(new double[] {0.5, 0.5}, new double[] {-30.5, 149.5}, new float[] {206.1F, 170.1F}, new byte[] {0, 0});
		for (SkiRoute.Mode mode : new SkiRoute.Mode[] {SkiRoute.Mode.SAFE, SkiRoute.Mode.FAST}) {
			SkiRoute.Ground g = terrain(48, 1, (x, z) -> 200 - z * 0.2);
			SkiRoute route = SkiRoute.find(g, 0.5, g.height[g.at(0.5, -30.5)], -30.5, 0.7, plan, SkiRoute.Wish.down(0.3F).withMode(mode));
			assertNotNull(route);
			assertFalse(route.lost);
			assertTrue(route.seen > 24 && route.seen < route.size);
			assertEquals(plan.z[plan.size - 1], route.z[route.size - 1]);
			for (int i = 1; i < route.seen; i++) assertTrue(SkiRouteProfiles.clear(g, route.x[i - 1], route.z[i - 1], route.x[i], route.z[i]));
		}
	}

	@Test
	void unreachableDestinationsStopBeforeWaterAndUnknownTerrain() {
		for (byte obstacle : new byte[] {SkiRoute.WET, SkiRoute.UNSEEN}) for (SkiRoute.Mode mode : new SkiRoute.Mode[] {SkiRoute.Mode.SAFE, SkiRoute.Mode.FAST}) {
			SkiRoute.Ground g = terrain(24, 1, (x, z) -> 200 - z * 0.2);
			for (int cell = 0; cell < g.kind.length; cell++) if (g.fromZ + cell / g.side >= 0) g.kind[cell] = obstacle;
			SkiRoute route = find(g, 0.5, -20.5, 0.5, SkiRoute.Wish.to(0.3F, 0.5, 20.5).withMode(mode));
			assertNotNull(route);
			assertTrue(route.z[route.size - 1] < 0);
			assertClear(g, route);
		}
	}

	@Test
	void broadTurnsRetainMoreSpeedThanRightAngleCorners() {
		SkiRouteMotion broad = new SkiRouteMotion(1.4), sharp = new SkiRouteMotion(1.4);
		broad.turn(1.0 / 40, SkiTerrain.Surface.SNOW, 0.3);
		sharp.turn(Math.PI / 2 / 2, SkiTerrain.Surface.SNOW, 0.3);
		assertTrue(broad.speed > sharp.speed * 2);
		assertTrue(sharp.ticks > broad.ticks);
	}

	@Test
	void longDownhillCarriesSpeedOntoTheRunout() {
		SkiRouteMotion motion = new SkiRouteMotion(0);
		motion.advance(80, -40, -0.5, -0.5, SkiTerrain.Surface.SNOW);
		double fast = motion.speed;
		motion.advance(30, 0, 0, 0, SkiTerrain.Surface.SNOW);
		assertTrue(motion.speed > 0.8 * fast);
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.route.benchmark", matches = "true")
	void maximumMapProfilesComplete() {
		for (SkiRoute.Mode mode : new SkiRoute.Mode[] {SkiRoute.Mode.SAFE, SkiRoute.Mode.FAST}) {
			long start = System.nanoTime();
			SkiRoute route = find(terrain(4096, 16, (x, z) -> 500 - Math.max(0, z) * 0.2), 0.5, 0.5, 0, SkiRoute.Wish.down(0.3F).withMode(mode));
			System.out.printf("%s maximum grid: %.1f ms, length %.1f%n", mode, (System.nanoTime() - start) / 1e6, route == null ? 0 : route.length);
			assertNotNull(route);
			assertTrue(route.length > 4096 * 0.75, "The planning budget should still reach the far downhill corridor");
		}
	}

	static void assertClear(SkiRoute.Ground g, SkiRoute route) {
		for (int i = 1; i < route.size; i++) assertTrue(SkiRouteProfiles.clear(g, route.x[i - 1], route.z[i - 1], route.x[i], route.z[i]), "Obstacle on segment " + i);
	}
}
