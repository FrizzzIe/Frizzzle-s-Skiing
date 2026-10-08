package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class SkiMapPredictionTest {
	private static float plane(int x, int z) {
		return (float) (150 + x * 0.03 + z * 0.02);
	}

	@Test
	void finePreviewUsesFewerSamplesAndPreservesActualTerrain() {
		SkiRoute.Ground ground = new SkiRoute.Ground(-101, 33, 256, 1);
		for (int cell = 0; cell < ground.kind.length; cell += 7) {
			ground.height[cell] = 317.5F;
			ground.kind[cell] = SkiRoute.TREE;
			ground.surface[cell] = (byte) SkiTerrain.Surface.POWDER.ordinal();
		}
		AtomicInteger sampled = new AtomicInteger();
		SkiMapPrediction.fill(ground, (preview, cell, x, z) -> {
			sampled.incrementAndGet();
			preview.height[cell] = plane(x, z);
			preview.kind[cell] = SkiRoute.OPEN;
			preview.surface[cell] = (byte) SkiTerrain.Surface.SNOW.ordinal();
		});
		assertTrue(sampled.get() > 0 && sampled.get() < ground.kind.length / 12);
		for (int cell = 0; cell < ground.kind.length; cell++) {
			if (cell % 7 == 0) {
				assertEquals(317.5F, ground.height[cell]);
				assertEquals(SkiRoute.TREE, ground.kind[cell]);
				assertEquals(SkiTerrain.Surface.POWDER.ordinal(), ground.surface[cell]);
			} else {
				assertEquals(plane(ground.fromX + cell % ground.side, ground.fromZ + cell / ground.side), ground.height[cell], 0.0001F);
				assertEquals(SkiRoute.OPEN, ground.kind[cell]);
			}
		}
	}

	@Test
	void completeObservedMapNeedsNoPrediction() {
		SkiRoute.Ground ground = new SkiRoute.Ground(-1, -1, 16, 1);
		Arrays.fill(ground.kind, SkiRoute.OPEN);
		SkiMapPrediction.fill(ground, (preview, cell, x, z) -> fail("Observed ground should never be predicted"));
	}

	@Test
	void coarseMapsRetainTheirOriginalPointSamples() {
		for (int scale : new int[] {4, 8, 16, 32}) {
			SkiRoute.Ground ground = new SkiRoute.Ground(-17, 7, 16 * scale, scale);
			AtomicInteger sampled = new AtomicInteger();
			SkiMapPrediction.fill(ground, (preview, cell, x, z) -> {
				sampled.incrementAndGet();
				preview.height[cell] = plane(x, z);
				preview.kind[cell] = SkiRoute.OPEN;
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
		SkiRoute.Ground ground = new SkiRoute.Ground(0, 0, 16, 1);
		SkiMapPrediction.fill(ground, (preview, cell, x, z) -> {
			preview.height[cell] = x < 0 ? 63 : 100;
			preview.kind[cell] = x < 0 ? SkiRoute.WET : SkiRoute.OPEN;
			preview.surface[cell] = (byte) SkiTerrain.Surface.GRASS.ordinal();
		});
		for (int cell = 0; cell < ground.kind.length; cell++) {
			int x = ground.fromX + cell % ground.side;
			assertEquals(x < 0 ? SkiRoute.WET : SkiRoute.OPEN, ground.kind[cell]);
			assertEquals(x < 0 ? 63 : 100, ground.height[cell]);
		}
	}

	@Test
	void unsupportedPredictionsStayUnknown() {
		SkiRoute.Ground ground = new SkiRoute.Ground(-11, -19, 16, 1);
		SkiMapPrediction.fill(ground, (preview, cell, x, z) -> {});
		for (byte kind : ground.kind) assertEquals(SkiRoute.UNSEEN, kind);
	}
}
