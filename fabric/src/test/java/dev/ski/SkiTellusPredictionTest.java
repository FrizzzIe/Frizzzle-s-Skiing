package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SkiTellusPredictionTest {
	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	public record Settings(double worldScale) {}
	public record Column(boolean hasWater, int terrainSurface, int waterSurface) {}

	/** Matches Tellus's public contract; coordinates deliberately cross both zero axes. */
	public static class Generator {
		final AtomicInteger calls = new AtomicInteger();
		boolean fail;
		public Settings settings() { return new Settings(30); }
		public int sampleCoverClass(int x, int z, double resolution) {
			assertEquals(30, resolution);
			calls.incrementAndGet();
			if (fail) throw new IllegalStateException("Unavailable DEM");
			return x < 0 ? 10 : z < 0 ? 80 : 70;
		}
		public Column resolveLodWaterColumn(int x, int z, int cover, boolean detailed, double resolution) {
			assertTrue(detailed, "Use Tellus's detailed water resolver");
			assertEquals(30, resolution);
			return new Column(cover == 80, 100 + x, 143);
		}
		public BlockState resolveLodSurfaceBlock(int x, int z, int y, boolean underwater) {
			assertFalse(underwater);
			assertEquals(100 + x, y);
			return x < 0 ? Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true)
					: Blocks.POWDER_SNOW.defaultBlockState();
		}
	}

	@Test void predictsBlockTopWaterAndSnowWithoutVanillaSeaLevelAssumptions() throws Exception {
		Generator generator = new Generator();
		SkiTellusPrediction guess = new SkiTellusPrediction(generator, -64, 320);
		SkiRoute.Ground ground = new SkiRoute.Ground(0, 0, 16, 1);
		guess.at(ground, 0, -17, -33);
		assertEquals(84, ground.height[0]);
		assertEquals(SkiRoute.WOODED, ground.kind[0]);
		assertEquals(SkiTerrain.Surface.SNOW.ordinal(), ground.surface[0]);
		guess.at(ground, 1, 1, -33);
		assertEquals(144, ground.height[1]);
		assertEquals(SkiRoute.WET, ground.kind[1]);
		assertEquals(SkiTerrain.Surface.NONE.ordinal(), ground.surface[1]);
		guess.at(ground, 2, 1, 33);
		assertEquals(102, ground.height[2]);
		assertEquals(SkiRoute.OPEN, ground.kind[2]);
		assertEquals(SkiTerrain.Surface.POWDER.ordinal(), ground.surface[2]);
	}

	@Test void parallelMapAndRoutePredictionPreserveObservedCellsAndPayloadFlags() throws Exception {
		Generator generator = new Generator();
		SkiTellusPrediction guess = new SkiTellusPrediction(generator, -64, 320);
		for (boolean map : new boolean[] {false, true}) {
			SkiRoute.Ground ground = new SkiRoute.Ground(-7, -11, 16, 1);
			ground.kind[0] = SkiRoute.TREE;
			ground.height[0] = 217.5F;
			ground.surface[0] = (byte) SkiTerrain.Surface.ICE.ordinal();
			if (map) guess.map(ground); else ground.guess(guess);
			assertEquals(217.5F, ground.height[0]);
			assertEquals(SkiRoute.TREE, ground.kind[0]);
			assertEquals(SkiTerrain.Surface.ICE.ordinal(), ground.surface[0]);
			boolean[] observed = new boolean[ground.kind.length];
			observed[0] = true;
			SkiMapPayload payload = SkiMapPayload.of(ground, observed);
			assertTrue(payload.observed(0));
			for (int cell = 1; cell < ground.kind.length; cell++) {
				assertNotEquals(SkiRoute.UNSEEN, ground.kind[cell]);
				assertTrue(payload.seen(cell));
				assertFalse(payload.observed(cell));
			}
		}
	}

	@Test void invalidBoundsAndApiFailuresLeaveCellsUnknown() throws Exception {
		Generator generator = new Generator();
		SkiTellusPrediction guess = new SkiTellusPrediction(generator, -64, 320);
		SkiRoute.Ground ground = new SkiRoute.Ground(0, 0, 16, 1);
		guess.at(ground, 0, 220, 0);
		assertEquals(SkiRoute.UNSEEN, ground.kind[0]);
		guess.at(ground, 0, -165, 0);
		assertEquals(SkiRoute.UNSEEN, ground.kind[0]);
		guess.at(ground, 0, 219, 0);
		assertEquals(320, ground.height[0]);
		generator.fail = true;
		guess.at(ground, 1, 0, 0);
		int calls = generator.calls.get();
		guess.at(ground, 2, 0, 0);
		assertEquals(calls, generator.calls.get(), "Disable a failing predictor instead of logging per cell");
		assertEquals(SkiRoute.UNSEEN, ground.kind[1]);
		assertEquals(SkiRoute.UNSEEN, ground.kind[2]);
		assertNull(SkiTellusPrediction.of(new Object(), -64, 320));
		assertFalse(SkiTellusPrediction.supports(generator), "Only Tellus should use the bridge");
	}

	@Test void distantRouteCanUsePredictedTellusSnow() throws Exception {
		SkiTellusPrediction guess = new SkiTellusPrediction(new Generator(), -64, 320);
		SkiRoute.Ground ground = new SkiRoute.Ground(48, 48, 32, 2);
		ground.guess(guess);
		SkiRoute route = SkiRoute.find(ground, 71, 172, 49, 3, null, SkiRoute.Wish.to(2, 25, 49));
		assertNotNull(route, "An entirely unobserved Tellus slope should support distant route planning");
		assertTrue(route.length > 24);
	}

	public static class Gullies extends Generator {
		@Override public Column resolveLodWaterColumn(int x, int z, int cover, boolean detailed, double resolution) {
			assertTrue(detailed);
			return new Column(false, x == 17 && z == 19 ? 80 : 100, 100);
		}
		@Override public BlockState resolveLodSurfaceBlock(int x, int z, int y, boolean underwater) {
			return Blocks.POWDER_SNOW.defaultBlockState();
		}
	}

	@Test void directFineMapRetainsSingleBlockGullyAndSamplesEachMissingCellExactlyOnce() throws Exception {
		for (int scale : new int[] {1, 2, 4, 8}) {
			Gullies generator = new Gullies();
			SkiTellusPrediction guess = new SkiTellusPrediction(generator, -64, 320);
			SkiRoute.Ground ground = new SkiRoute.Ground(16, 16, 16, scale);
			ground.kind[0] = SkiRoute.TREE;
			ground.height[0] = 217.5F;
			guess.map(ground);
			assertEquals(ground.kind.length - 1, generator.calls.get(), "No preview grid or additional halo at scale " + scale);
			assertEquals(217.5F, ground.height[0]);
			for (int cell = 1; cell < ground.kind.length; cell++) {
				int x = ground.fromX + cell % ground.side * scale + scale / 2;
				int z = ground.fromZ + cell / ground.side * scale + scale / 2;
				assertEquals(x == 17 && z == 19 ? 81 : 101, ground.height[cell], "Direct sample at " + x + "," + z);
			}
			if (scale == 1) assertEquals(81, ground.height[ground.at(17, 19)], "A one-block gully must not disappear in interpolation");
		}
	}
}
