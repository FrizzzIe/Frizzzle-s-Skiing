package dev.ski.map;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.route.Route;
import dev.ski.terrain.Terrain;
import org.junit.jupiter.api.Test;

class MapPredictionTest {
	private static float plane(int x, int z) {
		return (float) (150 + x * 0.03 + z * 0.02);
	}

	@Test
	void finePreviewUsesFewerSamplesAndPreservesActualTerrain() {
		Route.Ground ground = new Route.Ground(-101, 33, 256, 1);
		for (int cell = 0; cell < ground.kind.length; cell += 7) {
			ground.height[cell] = 317.5F;
			ground.kind[cell] = Route.TREE;
			ground.surface[cell] = (byte) Terrain.Surface.POWDER.ordinal();
		}
		AtomicInteger sampled = new AtomicInteger();
		MapPrediction.fill(ground, (preview, cell, x, z) -> {
			sampled.incrementAndGet();
			preview.height[cell] = plane(x, z);
			preview.kind[cell] = Route.OPEN;
			preview.surface[cell] = (byte) Terrain.Surface.SNOW.ordinal();
		});
		assertTrue(sampled.get() > 0 && sampled.get() < ground.kind.length / 12);
		for (int cell = 0; cell < ground.kind.length; cell++) {
			if (cell % 7 == 0) {
				assertEquals(317.5F, ground.height[cell]);
				assertEquals(Route.TREE, ground.kind[cell]);
				assertEquals(Terrain.Surface.POWDER.ordinal(), ground.surface[cell]);
			} else {
				assertEquals(plane(ground.fromX + cell % ground.side, ground.fromZ + cell / ground.side), ground.height[cell], 0.0001F);
				assertEquals(Route.OPEN, ground.kind[cell]);
			}
		}
	}

	@Test
	void completeObservedMapNeedsNoPrediction() {
		Route.Ground ground = new Route.Ground(-1, -1, 16, 1);
		Arrays.fill(ground.kind, Route.OPEN);
		MapPrediction.fill(ground, (preview, cell, x, z) -> fail("Observed ground should never be predicted"));
	}

	@Test
	void coarseMapsRetainTheirOriginalPointSamples() {
		for (int scale : new int[] {4, 8, 16, 32}) {
			Route.Ground ground = new Route.Ground(-17, 7, 16 * scale, scale);
			AtomicInteger sampled = new AtomicInteger();
			MapPrediction.fill(ground, (preview, cell, x, z) -> {
				sampled.incrementAndGet();
				preview.height[cell] = plane(x, z);
				preview.kind[cell] = Route.OPEN;
			});
			assertEquals(ground.kind.length, sampled.get());
			for (int cell = 0; cell < ground.kind.length; cell++) {
				assertEquals(plane(ground.fromX + cell % ground.side * scale + scale / 2,
						ground.fromZ + cell / ground.side * scale + scale / 2), ground.height[cell]);
			}
		}
	}

	@Test
	void coastlinesKeepWaterLevelAndDoNotBlendIntoDryGround() {
		Route.Ground ground = new Route.Ground(0, 0, 16, 1);
		MapPrediction.fill(ground, (preview, cell, x, z) -> {
			preview.height[cell] = x < 0 ? 63 : 100;
			preview.kind[cell] = x < 0 ? Route.WET : Route.OPEN;
			preview.surface[cell] = (byte) Terrain.Surface.GRASS.ordinal();
		});
		for (int cell = 0; cell < ground.kind.length; cell++) {
			int x = ground.fromX + cell % ground.side;
			assertEquals(x < 0 ? Route.WET : Route.OPEN, ground.kind[cell]);
			assertEquals(x < 0 ? 63 : 100, ground.height[cell]);
		}
	}

	@Test
	void unsupportedPredictionsStayUnknown() {
		Route.Ground ground = new Route.Ground(-11, -19, 16, 1);
		MapPrediction.fill(ground, (preview, cell, x, z) -> {});
		for (byte kind : ground.kind) assertEquals(Route.UNSEEN, kind);
	}
}
