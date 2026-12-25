package dev.ski.core.route;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.function.DoubleBinaryOperator;

import dev.ski.core.terrain.Surface;
import org.junit.jupiter.api.Test;

/** Verifies corridor stickiness, drift rejoin, anchor-locked continuation, plan obstacle tolerance, and tracker hysteresis. */
class RouteStabilityTest {

	private static Ground terrain(int reach, int scale, DoubleBinaryOperator height) {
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

	/**
	 * Two parallel ski valleys (around x = -18 and x = +18) separated by a mild ridge at x = 0.
	 * Without stickiness, nudging a skier slightly toward the opposite side easily flips the chosen valley.
	 */
	private static Ground twinValleys(int reach) {
		return terrain(reach, 1, (x, z) -> {
			double slope = 220 - z * 0.25;
			double valleyWest = -4.0 * Math.exp(-Math.pow((x + 18) / 9.0, 2));
			double valleyEast = -4.2 * Math.exp(-Math.pow((x - 18) / 9.0, 2));
			return slope + valleyWest + valleyEast;
		});
	}

	@Test
	void corridorStickinessPreventsFlippingBetweenCompetingValleysAcrossAllModes() {
		for (Route.Mode mode : Route.Mode.values()) {
			Route.Wish wish = Route.Wish.down(0.35F).withMode(mode);
			// Establish an initial route down the west valley (x ≈ -18).
			Ground g1 = twinValleys(96);
			Route original = RouteFinder.find(g1, -18.5, g1.height[g1.at(-18.5, -70.5)], -70.5, 0.8, null, wish);
			assertNotNull(original, "original route in " + mode);
			int midOrig = original.nearest(0, 0, 0, original.size - 1);
			assertTrue(original.x[midOrig] < -8, mode + " original should follow west valley, got x=" + original.x[midOrig]);

			// Shift skier slightly toward the east ridge (x = -2.5) where an unconstrained search tends to flip east.
			Ground g2 = twinValleys(96);
			Route sticky = RouteFinder.find(g2, -2.5, g2.height[g2.at(-2.5, -55.5)], -55.5, 0.8, null, wish,
					RouteGuidance.sticky(original, 0, 0, 1));
			assertNotNull(sticky, "sticky route in " + mode);
			int midSticky = sticky.nearest(0, 0, 0, sticky.size - 1);
			assertTrue(sticky.x[midSticky] < -4, mode + " sticky search should remain in west valley, got x=" + sticky.x[midSticky]);
		}
	}

	@Test
	void localRejoinMergesBackOntoExistingRouteAndPreservesTailAndSeenAcrossAllModes() {
		for (Route.Mode mode : Route.Mode.values()) {
			Route.Wish wish = Route.Wish.down(0.35F).withMode(mode);
			Ground g1 = terrain(120, 1, (x, z) -> 240 - z * 0.25);
			Route original = RouteFinder.find(g1, -15.5, g1.height[g1.at(-15.5, -90.5)], -90.5, 0.8, null, wish);
			assertNotNull(original, "original route in " + mode);
			assertTrue(original.size > 100 && original.seen == original.size);

			// Skier drifts 28 blocks east of the route mid-run.
			int around = original.nearest(-15.5, -40.5, 0, original.size - 1);
			double driftX = original.x[around] + 28.0;
			double driftZ = original.z[around];
			Ground g2 = terrain(120, 1, (x, z) -> 240 - z * 0.25);
			Route rejoined = RouteFinder.find(g2, driftX, g2.height[g2.at(driftX, driftZ)], driftZ, 0.9, null, wish,
					RouteGuidance.rejoin(original, around, 0, 1));
			assertNotNull(rejoined, "rejoined route in " + mode);
			assertFalse(rejoined.lost, mode + " rejoin should succeed");
			// The end of the rejoined route must match the original route's exact tail and keep observed coverage.
			assertEquals(original.x[original.size - 1], rejoined.x[rejoined.size - 1], 1.0E-4, mode + " tail X");
			assertEquals(original.z[original.size - 1], rejoined.z[rejoined.size - 1], 1.0E-4, mode + " tail Z");
			assertEquals(rejoined.size, rejoined.seen, mode + " rejoined already-seen route should preserve full seen count");
			// Should merge back cleanly before reaching the final 40 points.
			int checkTail = Math.max(0, rejoined.size - 30);
			int origTail = original.size - (rejoined.size - checkTail);
			assertEquals(original.x[origTail], rejoined.x[checkTail], 1.0E-4, mode + " tail preserved verbatim");
			assertEquals(original.z[origTail], rejoined.z[checkTail], 1.0E-4, mode + " tail preserved verbatim");
		}
	}

	@Test
	void stickySearchStillDetoursAroundNewLocalObstacles() {
		Route.Wish wish = Route.Wish.to(0.35F, 0.5, 55.5).withMode(Route.Mode.BALANCED);
		Ground open = terrain(64, 1, (x, z) -> 220 - z * 0.22);
		Route original = RouteFinder.find(open, 0.5, open.height[open.at(0.5, -50.5)], -50.5, 0.6, null, wish);
		assertNotNull(original);

		// Place a tree barrier directly across the original corridor around z = 0.
		Ground blocked = terrain(64, 1, (x, z) -> 220 - z * 0.22);
		for (int cell = 0; cell < blocked.height.length; cell++) {
			int x = blocked.fromX + cell % blocked.side;
			int z = blocked.fromZ + cell / blocked.side;
			if (z >= -2 && z <= 2 && x >= -6 && x <= 6) {
				blocked.kind[cell] = Route.TREE;
			}
		}
		Route detoured = RouteFinder.find(blocked, 0.5, blocked.height[blocked.at(0.5, -50.5)], -50.5, 0.6, null, wish,
				RouteGuidance.sticky(original, 0, 0, 1));
		assertNotNull(detoured);
		assertEquals(55.5, detoured.z[detoured.size - 1], 1.5);
		for (int i = 0; i < detoured.size; i++) {
			assertNotEquals(Route.TREE, blocked.kind[blocked.at(detoured.x[i], detoured.z[i])], "Detour must not cross trees");
		}
	}

	@Test
	void routeProfilesStillJoinPlanWhenCoarseEdgePointLandsOnATree() {
		// Coarse plan runs straight along x = 0.5 out to z = 140.5, and a tree stands right at the local edge.
		Route plan = Route.of(new double[] {0.5, 0.5}, new double[] {-30.5, 140.5}, new float[] {210F, 175F}, new byte[] {0, 0});
		for (Route.Mode mode : new Route.Mode[] {Route.Mode.SAFE, Route.Mode.FAST}) {
			Ground g = terrain(48, 1, (x, z) -> 204 - z * 0.2);
			// Block the exact plan edge cell around (0, 39..41) with trees.
			for (int z = 38; z <= 42; z++) {
				for (int x = -1; x <= 1; x++) {
					g.kind[g.at(x + 0.5, z + 0.5)] = Route.TREE;
				}
			}
			Route route = RouteFinder.find(g, 0.5, g.height[g.at(0.5, -30.5)], -30.5, 0.7, plan,
					Route.Wish.down(0.3F).withMode(mode), RouteGuidance.sticky(plan, 0, 0, 1));
			assertNotNull(route, mode + " should still join plan around edge tree");
			assertFalse(route.lost, mode + " must not report lost when plan edge cell is blocked");
			assertEquals(plan.z[plan.size - 1], route.z[route.size - 1], 0.5);
		}
	}

	@Test
	void trackFollowsWideSwitchbackCutsAndSmallStepBacks() {
		// Hairpin route: goes south 60 blocks, west 20 blocks, then north 60 blocks (total 140 points).
		Route hairpin = Route.of(
				new double[] {0, 0, 20, 20},
				new double[] {0, 60, 60, 0},
				new float[] {200, 190, 185, 175},
				new byte[] {0, 0, 0, 0});
		assertNotNull(hairpin);
		// Cutting across from (0, 10) directly east to (20, 10) skips > 100 route points.
		int at = hairpin.track(20, 10, 10, RouteTracker.TRACK_BACK, RouteTracker.TRACK_AHEAD, RouteTracker.TRACK_WIDE_OFF);
		assertTrue(at > 110, "Wide switchback cut should snap to the return leg, got " + at);
		assertEquals(0, Math.hypot(hairpin.x[at] - 20, hairpin.z[at] - 10), 1.0);

		// Stepping back 4 points should track backward cleanly instead of freezing.
		int backed = hairpin.track(0, 6, 10, RouteTracker.TRACK_BACK, RouteTracker.TRACK_AHEAD, RouteTracker.TRACK_WIDE_OFF);
		assertEquals(6, backed);
	}

	@Test
	void prependAndAppendPreserveLockedPrefixAndSeamlessExtension() {
		Ground g = terrain(120, 1, (x, z) -> 240 - z * 0.25);
		Route first = RouteFinder.find(g, 0.5, g.height[g.at(0.5, -90.5)], -90.5, 0.7, null, Route.Wish.down(0.35F));
		assertNotNull(first);
		int lockEnd = 35;
		Route continuation = RouteFinder.find(g, first.x[lockEnd], first.ground[lockEnd], first.z[lockEnd],
				first.speed[lockEnd], null, Route.Wish.down(0.35F));
		assertNotNull(continuation);

		Route spliced = Route.prepend(first, 5, lockEnd, continuation, 0.7);
		assertEquals(first.x[5], spliced.x[0], 1.0E-6);
		assertEquals(first.z[5], spliced.z[0], 1.0E-6);
		assertEquals(first.x[lockEnd - 1], spliced.x[lockEnd - 6], 1.0E-6);
		assertEquals(first.z[lockEnd - 1], spliced.z[lockEnd - 6], 1.0E-6);
		assertTrue(spliced.seen >= (lockEnd - 5) + continuation.seen - 1);

		Route tail = Route.of(new double[] {spliced.x[spliced.size - 1], spliced.x[spliced.size - 1]},
				new double[] {spliced.z[spliced.size - 1], spliced.z[spliced.size - 1] + 80},
				new float[] {spliced.ground[spliced.size - 1] - 2F, spliced.ground[spliced.size - 1] - 22F},
				new byte[] {0, 0});
		Route extended = Route.append(spliced, tail);
		assertEquals(spliced.seen, extended.seen);
		assertEquals(spliced.x[0], extended.x[0], 1.0E-6);
		assertEquals(spliced.z[spliced.size - 1] + 80, extended.z[extended.size - 1], 1.0E-4);
	}

	@Test
	void trackerToleratesCarvingHysteresisAndProtectsLockedPlans() {
		Route straight = Route.of(new double[] {0, 0}, new double[] {0, 200}, new float[] {200, 150}, new byte[] {0, 0});
		assertNotNull(straight);
		RouteTracker tracker = new RouteTracker();

		// Wide carving swing of 16 blocks at moderate speed never triggers rejoin.
		for (int t = 0; t < 40; t++) {
			double x = 16.0 * Math.sin(t * 0.25);
			assertEquals(RouteTracker.Action.NONE, tracker.tick(straight, x, t * 1.2, 1.0, true, false, false));
		}

		// Brief excursion out to 24 blocks that immediately carves back inward does not trigger rejoin.
		for (int t = 0; t < 10; t++) {
			assertEquals(RouteTracker.Action.NONE, tracker.tick(straight, 24.0, 50 + t, 0.5, true, false, false));
		}
		for (int t = 0; t < 15; t++) {
			double x = 24.0 - t * 1.2;
			assertEquals(RouteTracker.Action.NONE, tracker.tick(straight, x, 60 + t, 0.5, true, false, false));
		}
		assertTrue(tracker.backInCorridor(0.5));

		// Sustained moderate drift (30 blocks) triggers REJOIN after STRAY_HOLD ticks, NOT ABANDON.
		RouteTracker.Action last = RouteTracker.Action.NONE;
		for (int t = 0; t < RouteTracker.STRAY_HOLD + 2; t++) {
			last = tracker.tick(straight, 30.0, 80 + t * 0.5, 0.4, true, false, false);
		}
		assertEquals(RouteTracker.Action.REJOIN, last);

		// Tumbling/crashing suppresses replan triggers.
		assertEquals(RouteTracker.Action.NONE, tracker.tick(straight, 95.0, 100, 0.4, true, true, false));

		// Locked recommended route tolerates up to ABANDON_LOCKED (120 blocks) while free plan abandons past ABANDON_FREE (84).
		RouteTracker locked = new RouteTracker();
		for (int t = 0; t < RouteTracker.ABANDON_HOLD + 5; t++) {
			last = locked.tick(straight, 100.0, 40 + t * 0.5, 0.4, true, false, true);
		}
		assertEquals(RouteTracker.Action.REJOIN, last, "Locked route at 100 blocks off should still try to rejoin");

		RouteTracker free = new RouteTracker();
		for (int t = 0; t < RouteTracker.ABANDON_HOLD + 5; t++) {
			last = free.tick(straight, 100.0, 40 + t * 0.5, 0.4, true, false, false);
		}
		assertEquals(RouteTracker.Action.ABANDON, last, "Free plan sustained at 100 blocks off should abandon");
	}
}
