package dev.ski.compat.tellus;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import dev.ski.core.route.RouteFinder;
import dev.ski.core.terrain.Surface;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.network.MapPayload;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class TellusPredictionTest {
	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	public record Settings(double worldScale) {}
	public record Column(boolean hasWater, int terrainSurface, int waterSurface) {}

	/** Matches Tellus's public contract; coordinates deliberately cross both zero axes. */
	public static class Generator {
		public final AtomicInteger calls = new AtomicInteger();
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
		TellusPrediction guess = new TellusPrediction(generator, -64, 320);
		Ground ground = new Ground(0, 0, 16, 1);
		guess.at(ground, 0, -17, -33);
		assertEquals(84, ground.height[0]);
		assertEquals(Route.WOODED, ground.kind[0]);
		assertEquals(Surface.SNOW.ordinal(), ground.surface[0]);
		guess.at(ground, 1, 1, -33);
		assertEquals(144, ground.height[1]);
		assertEquals(Route.WET, ground.kind[1]);
		assertEquals(Surface.NONE.ordinal(), ground.surface[1]);
		guess.at(ground, 2, 1, 33);
		assertEquals(102, ground.height[2]);
		assertEquals(Route.OPEN, ground.kind[2]);
		assertEquals(Surface.POWDER.ordinal(), ground.surface[2]);
	}

	@Test void parallelMapAndRoutePredictionPreserveObservedCellsAndPayloadFlags() throws Exception {
		Generator generator = new Generator();
		TellusPrediction guess = new TellusPrediction(generator, -64, 320);
		for (boolean map : new boolean[] {false, true}) {
			Ground ground = new Ground(-7, -11, 16, 1);
			ground.kind[0] = Route.TREE;
			ground.height[0] = 217.5F;
			ground.surface[0] = (byte) Surface.ICE.ordinal();
			if (map) guess.map(ground); else ground.guess(guess);
			assertEquals(217.5F, ground.height[0]);
			assertEquals(Route.TREE, ground.kind[0]);
			assertEquals(Surface.ICE.ordinal(), ground.surface[0]);
			boolean[] observed = new boolean[ground.kind.length];
			observed[0] = true;
			MapPayload payload = MapPayload.of(ground, observed);
			assertTrue(payload.observed(0));
			for (int cell = 1; cell < ground.kind.length; cell++) {
				assertNotEquals(Route.UNSEEN, ground.kind[cell]);
				assertTrue(payload.seen(cell));
				assertFalse(payload.observed(cell));
			}
		}
	}

	@Test void invalidBoundsAndApiFailuresLeaveCellsUnknown() throws Exception {
		Generator generator = new Generator();
		TellusPrediction guess = new TellusPrediction(generator, -64, 320);
		Ground ground = new Ground(0, 0, 16, 1);
		guess.at(ground, 0, 220, 0);
		assertEquals(Route.UNSEEN, ground.kind[0]);
		guess.at(ground, 0, -165, 0);
		assertEquals(Route.UNSEEN, ground.kind[0]);
		guess.at(ground, 0, 219, 0);
		assertEquals(320, ground.height[0]);
		generator.fail = true;
		guess.at(ground, 1, 0, 0);
		int calls = generator.calls.get();
		guess.at(ground, 2, 0, 0);
		assertEquals(calls, generator.calls.get(), "Disable a failing predictor instead of logging per cell");
		assertEquals(Route.UNSEEN, ground.kind[1]);
		assertEquals(Route.UNSEEN, ground.kind[2]);
		assertNull(TellusPrediction.of(new Object(), -64, 320));
		assertFalse(TellusPrediction.supports(generator), "Only Tellus should use the bridge");
	}

	@Test void forTaskIsolatesTransientFailureFromCachedTemplate() throws Exception {
		Generator generator = new Generator();
		TellusPrediction template = new TellusPrediction(generator, -64, 320);
		var task1 = template.forTask();
		Ground g1 = new Ground(0, 0, 16, 1);
		generator.fail = true;
		task1.at(g1, 0, 1, 33);
		int calls = generator.calls.get();
		task1.at(g1, 1, 1, 33);
		assertEquals(calls, generator.calls.get(), "Failed task must short-circuit remaining cells");
		assertEquals(Route.UNSEEN, g1.kind[0]);

		generator.fail = false;
		var task2 = template.forTask();
		Ground g2 = new Ground(0, 0, 16, 1);
		task2.at(g2, 0, 1, 33);
		assertEquals(Route.OPEN, g2.kind[0]);
		assertEquals(102, g2.height[0]);
	}

	@Test void distantRouteCanUsePredictedTellusSnow() throws Exception {
		TellusPrediction guess = new TellusPrediction(new Generator(), -64, 320);
		Ground ground = new Ground(48, 48, 32, 2);
		ground.guess(guess);
		Route route = RouteFinder.find(ground, 71, 172, 49, 3, null, Route.Wish.to(2, 25, 49));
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
			TellusPrediction guess = new TellusPrediction(generator, -64, 320);
			Ground ground = new Ground(16, 16, 16, scale);
			ground.kind[0] = Route.TREE;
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
