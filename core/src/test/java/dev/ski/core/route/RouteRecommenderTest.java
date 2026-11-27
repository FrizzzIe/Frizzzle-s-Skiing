package dev.ski.core.route;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.DoubleBinaryOperator;

import dev.ski.core.route.Route.Mode;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.route.RouteRecommender.Recommendation;
import dev.ski.core.terrain.Surface;
import org.junit.jupiter.api.Test;

class RouteRecommenderTest {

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

	@Test
	void summitProducesUpToSixWellSpreadDirectionsWithin2048Blocks() {
		// Smooth conical peak with 6 gentle radial valleys extending to 2048 blocks.
		Ground ground = terrain(RouteRecommender.REACH, 8, (x, z) -> {
			double r = Math.hypot(x, z);
			double theta = Math.atan2(z, x);
			double valley = Math.cos(6 * theta) * Math.min(28, r * 0.04);
			return 420 - Math.min(r, 2000) * 0.14 - valley;
		});

		long before = System.nanoTime();
		List<Recommendation> recs = RouteRecommender.recommend(ground, 0.5, ground.height[ground.at(0.5, 0.5)], 0.5, 0,
				Wish.down(Route.GENTLE).withMode(Mode.BALANCED));
		long elapsedMs = (System.nanoTime() - before) / 1_000_000L;

		assertEquals(6, recs.size(), "Six radial valleys should produce 6 distinct routes (took " + elapsedMs + " ms)");
		Set<Integer> compasses = new HashSet<>();
		for (Recommendation rec : recs) {
			Route r = rec.route();
			double endDist = Math.hypot(r.x[r.size - 1] - r.x[0], r.z[r.size - 1] - r.z[0]);
			assertTrue(endDist <= RouteRecommender.REACH + 8, "Route exceeded 2048 reach: " + endDist);
			assertTrue(r.drop > 150, "Expected long downhill drop, got " + r.drop);
			assertTrue(rec.maxReclimb() <= RouteRecommender.MAX_RECLIMB + 0.5F, "Reclimb exceeded cap: " + rec.maxReclimb());
			assertTrue(rec.totalClimb() < 8F, "Radial valleys should have negligible climb: " + rec.totalClimb());
			compasses.add(rec.compass());
		}
		assertTrue(compasses.size() >= 5, "Routes should radiate across multiple compass directions: " + compasses);
	}

	@Test
	void blocksConcentratedClimbAboveTenBlocksEvenBeforeDeepCanyon() {
		// Full-width southbound valley drops 60 blocks, then hits a full-width 16-block ridge
		// blocking a tempting 200-block deep canyon beyond it; no side bypass exists.
		Ground ground = terrain(640, 8, (x, z) -> {
			if (z < 0) return 300 - z * 0.4; // uphill behind start
			if (z <= 240) {
				return 300 - z * 0.25; // down to 240 across the whole width
			} else if (z <= 320) {
				return 240 + (z - 240) * 0.20; // unavoidable 16-block ridge to 256
			} else {
				return 256 - (z - 320) * 0.50; // tempting deep drop beyond the ridge
			}
		});
		// Bound the corridor laterally with water walls so the ridge cannot be flanked.
		for (int cell = 0; cell < ground.kind.length; cell++) {
			double x = ground.fromX + (cell % ground.side + 0.5) * ground.scale;
			if (Math.abs(x) > 96) ground.kind[cell] = Route.WET;
		}

		for (Mode mode : Mode.values()) {
			List<Recommendation> recs = RouteRecommender.recommend(ground, 0.5, ground.height[ground.at(0.5, 0.5)], 0.5, 0.5,
					Wish.down(Route.GENTLE).withMode(mode));
			assertFalse(recs.isEmpty(), "Should still recommend the downhill before the ridge in mode " + mode);
			for (Recommendation rec : recs) {
				Route r = rec.route();
				assertTrue(rec.maxReclimb() <= RouteRecommender.MAX_RECLIMB + 0.5F,
						mode + " exceeded max reclimb: " + rec.maxReclimb());
				assertTrue(r.z[r.size - 1] <= 264,
						mode + " should stop before crossing the 16-block ridge, ended at z=" + r.z[r.size - 1]);
			}
		}
	}

	@Test
	void avoidsOptionalSmallRiseWhenMonotonicDownhillExists() {
		// Two parallel corridors south: west has a 6-block hump in the middle, east is purely downhill.
		Ground ground = terrain(480, 4, (x, z) -> {
			if (z < -16) return 260 - (z + 16) * 0.5;
			double downhill = 260 - Math.max(0, z) * 0.20;
			double hump = (x < 0 && z > 120 && z < 200) ? 7.0 * Math.sin((z - 120) / 80.0 * Math.PI) : 0;
			double wall = Math.abs(x) < 16 && z > 40 ? 25 : 0; // central divider
			return downhill + hump + wall + Math.max(0, Math.abs(x) - 80) * 0.3;
		});

		List<Recommendation> recs = RouteRecommender.recommend(ground, 0.5, ground.height[ground.at(0.5, 0.5)], 0.5, 0.4,
				Wish.down(Route.GENTLE).withMode(Mode.BALANCED));
		assertFalse(recs.isEmpty());
		Recommendation best = recs.get(0);
		assertTrue(best.route().x[best.route().size - 1] > 0, "Best route should pick the purely downhill eastern corridor");
		assertTrue(best.totalClimb() < 2.0F, "Purely downhill corridor should have near-zero climb: " + best.totalClimb());
	}

	@Test
	void hillsideDoesNotInventUphillRoutesBehindThePlayer() {
		// Steep mountain wall to the north (z < 0); southern half drops with three valleys fanning SE, S, SW.
		Ground ground = terrain(1024, 8, (x, z) -> {
			if (z < 0) {
				return 320 + (-z) * 0.45;
			}
			double r = Math.hypot(x, z);
			double angle = Math.atan2(z, x); // 0=E, PI/2=S, PI=W
			double southness = Math.sin(angle); // 0 along E/W edge, 1 due south
			double valleys = Math.cos((angle - Math.PI / 2) * 6) * Math.min(24, r * 0.04) * southness;
			return 320 - z * 0.18 - valleys;
		});

		List<Recommendation> recs = RouteRecommender.recommend(ground, 0.5, ground.height[ground.at(0.5, 0.5)], 0.5, 0,
				Wish.down(Route.GENTLE).withMode(Mode.BALANCED));
		assertTrue(recs.size() >= 2 && recs.size() <= 6, "Expected multiple southern valley routes, got " + recs.size());
		for (Recommendation rec : recs) {
			Route r = rec.route();
			assertTrue(r.z[r.size - 1] > 40, "Should only recommend downhill southern routes, ended at z=" + r.z[r.size - 1]);
			assertTrue(rec.maxReclimb() <= RouteRecommender.MAX_RECLIMB + 0.5F);
		}
	}

	@Test
	void followsSelectedModeAndAllowsGroundReuseAcrossModes() {
		// Steep open face where SAFE should traverse more gently than FAST on the same cached Ground.
		Ground ground = terrain(256, 4, (x, z) -> z < 0 ? 300 - z * 0.3 : 300 - z * 0.62);
		float startY = ground.height[ground.at(0.5, 0.5)];

		List<Recommendation> safe = RouteRecommender.recommend(ground, 0.5, startY, 0.5, 0,
				Wish.down(0.25F).withMode(Mode.SAFE));
		List<Recommendation> fast = RouteRecommender.recommend(ground, 0.5, startY, 0.5, 0,
				Wish.down(0.25F).withMode(Mode.FAST));
		List<Recommendation> balanced = RouteRecommender.recommend(ground, 0.5, startY, 0.5, 0,
				Wish.down(0.25F).withMode(Mode.BALANCED));

		assertFalse(safe.isEmpty(), "safe");
		assertFalse(fast.isEmpty(), "fast");
		assertFalse(balanced.isEmpty(), "balanced");
		assertTrue(safe.get(0).meanSlope() < fast.get(0).meanSlope() * 0.9,
				"SAFE mean slope " + safe.get(0).meanSlope() + " should be gentler than FAST " + fast.get(0).meanSlope());
	}

	@Test
	void supportsConfigurableSearchRadiusUpTo8192Blocks() {
		Ground ground = Ground.area(0, 0, RouteRecommender.REACH_MOST, RouteRecommender.REACH_MOST);
		assertEquals(32, ground.scale);
		assertEquals(513, ground.side);
		Arrays.fill(ground.kind, Route.OPEN);
		Arrays.fill(ground.surface, (byte) Surface.SNOW.ordinal());
		for (int cell = 0; cell < ground.height.length; cell++) {
			double x = ground.fromX + (cell % ground.side + 0.5) * ground.scale;
			double z = ground.fromZ + (cell / ground.side + 0.5) * ground.scale;
			double r = Math.hypot(x, z);
			double theta = Math.atan2(z, x);
			double valley = Math.cos(6 * theta) * Math.min(48, r * 0.02);
			ground.height[cell] = (float) (900 - Math.min(r, 8000) * 0.09 - valley);
		}

		List<Recommendation> wide = RouteRecommender.recommend(ground, 0.5, ground.height[ground.at(0.5, 0.5)], 0.5, 0,
				Wish.down(Route.GENTLE).withMode(Mode.BALANCED), RouteRecommender.MAX_ROUTES, RouteRecommender.REACH_MOST);
		assertEquals(6, wide.size(), "8192-block summit should produce 6 radial routes");
		double maxEnd = 0;
		for (Recommendation rec : wide) {
			Route r = rec.route();
			double endDist = Math.hypot(r.x[r.size - 1] - r.x[0], r.z[r.size - 1] - r.z[0]);
			assertTrue(endDist <= RouteRecommender.REACH_MOST + 32, "Exceeded 8192 reach: " + endDist);
			assertTrue(rec.maxReclimb() <= RouteRecommender.MAX_RECLIMB + 0.5F);
			maxEnd = Math.max(maxEnd, endDist);
		}
		assertTrue(maxEnd > 5000, "Routes should extend well past 4096 when 8192 reach is requested, got " + maxEnd);

		// Respect a smaller requested reach on the same wide ground.
		List<Recommendation> tight = RouteRecommender.recommend(ground, 0.5, ground.height[ground.at(0.5, 0.5)], 0.5, 0,
				Wish.down(Route.GENTLE).withMode(Mode.BALANCED), RouteRecommender.MAX_ROUTES, 1024);
		assertFalse(tight.isEmpty());
		for (Recommendation rec : tight) {
			Route r = rec.route();
			double endDist = Math.hypot(r.x[r.size - 1] - r.x[0], r.z[r.size - 1] - r.z[0]);
			assertTrue(endDist <= 1024 + 32, "Exceeded requested 1024 reach: " + endDist);
		}
	}

	@Test
	void flatAndBasinTerrainReturnNoRecommendations() {
		Ground flat = terrain(256, 8, (x, z) -> 120);
		assertTrue(RouteRecommender.recommend(flat, 0.5, 120, 0.5, 0, Wish.down(Route.GENTLE)).isEmpty());

		Ground basin = terrain(256, 8, (x, z) -> 100 + Math.hypot(x, z) * 0.15);
		assertTrue(RouteRecommender.recommend(basin, 0.5, 100, 0.5, 0, Wish.down(Route.GENTLE)).isEmpty());
	}
}
