package dev.ski.compat.alpine;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.serialization.Lifecycle;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.biome.MobSpawnSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

class AlpinePredictionTest {
	private static Holder<Biome> warm, cold, grove;

	@BeforeAll static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		Registry<Biome> biomes = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
		Registry.register(biomes, Biomes.PLAINS, biome(.8F));
		Registry.register(biomes, Biomes.SNOWY_PLAINS, biome(-.5F));
		Registry.register(biomes, Biomes.GROVE, biome(-.2F));
		biomes.freeze();
		warm = biomes.getHolderOrThrow(Biomes.PLAINS);
		cold = biomes.getHolderOrThrow(Biomes.SNOWY_PLAINS);
		grove = biomes.getHolderOrThrow(Biomes.GROVE);
	}

	private static Biome biome(float temperature) {
		return new Biome.BiomeBuilder().hasPrecipitation(true).temperature(temperature).downfall(.5F)
				.mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY)
				.specialEffects(new BiomeSpecialEffects.Builder().fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build()).build();
	}

	public record Surface(double height, int cover, double waterLevel, double forestFactor, int snowLayers, boolean snowfall) {}
	public record Column(int cover) {}
	public static class Terrain {
		Surface point = new Surface(500.25, 0, Double.NaN, 0, 0, false);
		final AtomicInteger calls = new AtomicInteger();
		boolean fail;
		public int version() { return 7; }
		public Surface surface(double x, double z, boolean detailed) {
			assertTrue(detailed);
			calls.incrementAndGet();
			if (fail) throw new IllegalStateException("Terrain unavailable");
			return point;
		}
		public Column column(int x, int z) { throw new AssertionError("Modern surface already owns cover and snow"); }
	}
	public record LegacySurface(double height, int cover, double waterLevel) {}
	public static class LegacyTerrain {
		final int version;
		LegacyTerrain(int version) { this.version = version; }
		public int version() { return version; }
		public LegacySurface surface(double x, double z, boolean detailed) {
			return new LegacySurface(x < 0 ? 60.5 : 700.25, 0, 63);
		}
		public Column column(int x, int z) { return new Column(4); }
	}

	private static AlpinePrediction prediction(Object model, Holder<Biome> biome, int sea) throws Exception {
		return new AlpinePrediction(model, new FixedBiomeSource(biome), null, sea, -1280, 1984);
	}
	private static Ground ground() { return new Ground(0, 0, 16, 1); }
	private static void expect(Ground ground, int cell, float height, byte kind, dev.ski.core.terrain.Surface surface) {
		assertEquals(height, ground.height[cell]);
		assertEquals(kind, ground.kind[cell]);
		assertEquals(surface.ordinal(), ground.surface[cell]);
	}

	@Test void newCoversAndThinSnowDoNotDisableTheMap() throws Exception {
		Terrain terrain = new Terrain();
		AlpinePrediction guess = prediction(terrain, cold, -1000);
		Ground ground = ground();
		for (int material = 0; material <= 17; material++) {
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 0, false);
			guess.at(ground, material, -17, 31);
			dev.ski.core.terrain.Surface expected = switch (material) {
				case 0, 14, 15 -> dev.ski.core.terrain.Surface.GRASS;
				case 1, 16 -> dev.ski.core.terrain.Surface.SNOW;
				case 2, 3, 17 -> dev.ski.core.terrain.Surface.ICE;
				default -> dev.ski.core.terrain.Surface.NONE;
			};
			expect(ground, material, 501, Route.OPEN, expected);
		}
		for (int material : new int[] {0, 4, 5, 6, 7, 8, 13, 14, 15}) {
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 3, true);
			guess.at(ground, 18 + material, 17, -31);
			expect(ground, 18 + material, 501, Route.OPEN, dev.ski.core.terrain.Surface.SNOW);
		}
		terrain.point = new Surface(500.25, 6, Double.NaN, 0, 16, true);
		guess.at(ground, 34, 0, 0);
		expect(ground, 34, 501, Route.OPEN, dev.ski.core.terrain.Surface.SNOW);
		terrain.point = new Surface(500.25, 7, Double.NaN, 0, 3, false);
		guess.at(ground, 35, 0, 0);
		expect(ground, 35, 501, Route.OPEN, dev.ski.core.terrain.Surface.NONE);
	}

	@Test void roadsAndTracksKeepPredictionAvailableAndRespectThinSnow() throws Exception {
		for (int material = 9; material <= 12; material++) {
			Terrain terrain = new Terrain();
			AlpinePrediction guess = prediction(terrain, cold, -1000);
			Ground ground = ground();
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 0, false);
			guess.at(ground, 0, 0, 0);
			expect(ground, 0, 501, Route.OPEN, dev.ski.core.terrain.Surface.NONE);
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 3, true);
			guess.at(ground, 1, 1, 0);
			expect(ground, 1, 501, Route.OPEN, dev.ski.core.terrain.Surface.SNOW);
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 3, false);
			guess.at(ground, 2, 2, 0);
			expect(ground, 2, 501, Route.OPEN, dev.ski.core.terrain.Surface.NONE);
			terrain.point = new Surface(500.25, 0, Double.NaN, 0, 0, false);
			guess.at(ground, 3, 3, 0);
			expect(ground, 3, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
			assertEquals(4, terrain.calls.get(), "Cover " + material + " must not disable subsequent cells");
		}
	}

	@Test void negativeGroundAndLocalWaterUseWorldSettingsAndSlopeSnowClimate() throws Exception {
		Terrain terrain = new Terrain();
		Ground ground = ground();
		AlpinePrediction guess = prediction(terrain, cold, -1000);
		terrain.point = new Surface(-400.25, 0, Double.NaN, 0, 0, false);
		guess.at(ground, 0, 0, 0);
		expect(ground, 0, -400, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
		terrain.point = new Surface(-1050.25, 0, -1000, 0, 0, false);
		guess.at(ground, 1, 0, 0);
		expect(ground, 1, -1000, Route.WET, dev.ski.core.terrain.Surface.NONE);
		terrain.point = new Surface(-400.25, 5, -352, 0, 0, false);
		guess.at(ground, 2, 0, 0);
		expect(ground, 2, -352, Route.WET, dev.ski.core.terrain.Surface.NONE);
		terrain.point = new Surface(500.25, 5, 520, 0, 0, true);
		prediction(terrain, warm, -1000).at(ground, 3, 0, 0);
		expect(ground, 3, 520, Route.OPEN, dev.ski.core.terrain.Surface.ICE);
		terrain.point = new Surface(500.25, 5, 2500, 0, 0, false);
		guess.at(ground, 4, 0, 0);
		assertEquals(Route.UNSEEN, ground.kind[4], "Water must also respect the dimension ceiling");
		terrain.point = new Surface(-1050.25, 5, -1000, 0, -1, false);
		guess.at(ground, 5, 0, 0);
		expect(ground, 5, -1000, Route.OPEN, dev.ski.core.terrain.Surface.ICE);
	}

	@Test void treeMaskKeepsOpenSlopesOpenAndSnowyGrovesWooded() throws Exception {
		Terrain terrain = new Terrain();
		AlpinePrediction guess = prediction(terrain, grove, -1000);
		Ground ground = ground();
		for (int cell = 0; cell < 4; cell++) {
			terrain.point = new Surface(500.25, cell < 2 ? 0 : 6, Double.NaN, cell % 2 == 0 ? .04 : .8, cell < 2 ? 0 : 16, true);
			guess.at(ground, cell, 0, 0);
			expect(ground, cell, 501, cell % 2 == 0 ? Route.OPEN : Route.WOODED,
					cell < 2 ? dev.ski.core.terrain.Surface.GRASS : dev.ski.core.terrain.Surface.SNOW);
		}
	}

	@Test void algorithmsFourThroughSevenStillWorkWithoutOptionalEcologyMethods() throws Exception {
		for (int version = 4; version <= 7; version++) {
			AlpinePrediction guess = prediction(new LegacyTerrain(version), cold, 63);
			Ground ground = ground();
			guess.at(ground, 0, -17, -31);
			expect(ground, 0, 63, Route.OPEN, dev.ski.core.terrain.Surface.ICE);
			guess.at(ground, 1, 17, 31);
			expect(ground, 1, 701, Route.OPEN, version == 4 ? dev.ski.core.terrain.Surface.SNOW : dev.ski.core.terrain.Surface.NONE);
		}
	}

	@Test void everyMissingMapCellUsesItsOwnColumnAndObservationsSurvive() throws Exception {
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			Terrain terrain = new Terrain() {
				@Override public Surface surface(double x, double z, boolean detailed) {
					super.surface(x, z, detailed);
					return new Surface(x == -17 && z == -19 ? 80.25 : 100 + x * .25 + z * .5, 6, Double.NaN, 0, 16, true);
				}
			};
			Ground ground = new Ground(-16, -16, 32, scale);
			ground.kind[0] = Route.TREE;
			ground.height[0] = 123.5F;
			prediction(terrain, warm, -1000).map(ground);
			assertEquals(ground.kind.length - 1, terrain.calls.get());
			assertEquals(123.5F, ground.height[0]);
			assertEquals(Route.TREE, ground.kind[0]);
			for (int cell = 1; cell < ground.kind.length; cell++) {
				int x = ground.fromX + cell % ground.side * scale + scale / 2;
				int z = ground.fromZ + cell / ground.side * scale + scale / 2;
				assertEquals(Math.ceil(x == -17 && z == -19 ? 80.25 : 100 + x * .25 + z * .5), ground.height[cell]);
			}
		}
	}

	@Test void failedAndInvalidModelsLeaveUnknownCellsWithoutRepeatedCalls() throws Exception {
		Terrain terrain = new Terrain();
		AlpinePrediction guess = prediction(terrain, warm, -1000);
		Ground ground = ground();
		for (double high : new double[] {-1281, 1985, Double.NaN, Double.POSITIVE_INFINITY}) {
			terrain.point = new Surface(high, 0, Double.NaN, 0, 0, false);
			guess.at(ground, 0, 0, 0);
			assertEquals(Route.UNSEEN, ground.kind[0]);
		}
		terrain.fail = true;
		guess.at(ground, 1, 0, 0);
		int calls = terrain.calls.get();
		guess.at(ground, 2, 0, 0);
		assertEquals(calls, terrain.calls.get());
		assertEquals(Route.UNSEEN, ground.kind[1]);
		assertEquals(Route.UNSEEN, ground.kind[2]);
		assertThrows(IllegalArgumentException.class, () -> prediction(new LegacyTerrain(3), warm, 63));
	}

	@Test void forTaskIsolatesTransientFailureFromCachedTemplate() throws Exception {
		Terrain terrain = new Terrain();
		AlpinePrediction template = prediction(terrain, warm, -1000);
		var task1 = template.forTask();
		Ground g1 = ground();
		terrain.fail = true;
		task1.at(g1, 0, 0, 0);
		int afterFailCalls = terrain.calls.get();
		task1.at(g1, 1, 0, 0);
		assertEquals(afterFailCalls, terrain.calls.get(), "Within one task, failure still short-circuits remaining cells");
		assertEquals(Route.UNSEEN, g1.kind[0]);
		assertEquals(Route.UNSEEN, g1.kind[1]);

		// Clearing the transient fault allows a fresh task from the same cached template to succeed.
		terrain.fail = false;
		var task2 = template.forTask();
		Ground g2 = ground();
		task2.at(g2, 0, 0, 0);
		expect(g2, 0, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
	}

	public record Mix(int cover, double share) {}
	public record FreerideSurface(double height, int cover, double waterLevel, int biome, double forestFactor,
			int snowLayers, boolean snowfall, Mix mix) {}
	public record Settings(boolean freeridePreview) {}
	public static class CliffSample {
		public boolean cliffRock;
		public byte shelfCover;
	}
	/** As Alpine's freeride model is seen through AlpineTerrain: every sample is recorded as x, z, detailed, footprint. */
	public static class Freeride {
		FreerideSurface point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 0, false, null);
		double river = Double.NaN, cliffHeight = 82.4;
		boolean freeride = true, seaCliff = false, cliffIsRock = true;
		byte cliffShelf = 0;
		final List<double[]> samples = new ArrayList<>(), rivers = new ArrayList<>();
		public int version() { return 7; }
		public Settings settings() { return new Settings(freeride); }
		public FreerideSurface surface(double x, double z, boolean detailed) {
			samples.add(new double[] {x, z, detailed ? 1 : 0, -1});
			return point;
		}
		public FreerideSurface surface(double x, double z, boolean detailed, double footprint) {
			samples.add(new double[] {x, z, detailed ? 1 : 0, footprint});
			return point;
		}
		public double riverAcross(double x0, double z0, double size, double minHalf) {
			rivers.add(new double[] {x0, z0, size, minHalf});
			return river;
		}
		public boolean seaCliff3DPoint(double x, double z) {
			return seaCliff;
		}
		public double seaCliff3DLodHeight(double x, double z, double baseH, CliffSample diag) {
			diag.cliffRock = cliffIsRock;
			diag.shelfCover = cliffShelf;
			return cliffIsRock ? cliffHeight : baseH;
		}
		public Column column(int x, int z) { throw new AssertionError("Freeride surface already owns its cover"); }
	}

	/** No biome source: freeride must never fall back to a biome lookup, which would evaluate the terrain twice. */
	private static AlpinePrediction freeride(Freeride terrain) throws Exception {
		return new AlpinePrediction(terrain, null, null, 63, -2032, 2031);
	}

	@Test void freerideCellsAreSampledForTheirWidthLikeAlpinesHorizon() throws Exception {
		for (int scale : new int[] {1, 2, 4, 32, 512}) {
			Freeride terrain = new Freeride();
			Ground ground = new Ground(0, 0, 4 * scale, scale);
			int x = ground.fromX + scale / 2, z = ground.fromZ + scale / 2;
			freeride(terrain).at(ground, 0, x, z);
			expect(ground, 0, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
			assertEquals(1, terrain.samples.size());
			double[] sample = terrain.samples.getFirst();
			assertArrayEquals(new double[] {x, z, scale <= 2 ? 1 : 0, scale == 1 ? -1 : scale}, sample, "Scale " + scale);
			if (scale == 1) assertTrue(terrain.rivers.isEmpty());
			else assertArrayEquals(new double[] {x - scale / 2.0, z - scale / 2.0, scale, scale / 16.0}, terrain.rivers.getFirst());
		}
	}

	@Test void freerideHabitatsDecideWoodsAndBareGroundWithoutBiomes() throws Exception {
		Freeride terrain = new Freeride();
		AlpinePrediction guess = freeride(terrain);
		Ground ground = new Ground(0, 0, 64, 4);
		int[][] cases = {
				// habitat, trees x100, kind, surface
				{20, 80, Route.WOODED, 1}, {22, 80, Route.WOODED, 1}, {2, 80, Route.WOODED, 1},
				{28, 80, Route.WOODED, 1}, {29, 80, Route.WOODED, 1}, {30, 80, Route.WOODED, 1},
				{36, 80, Route.WOODED, 1}, {37, 80, Route.WOODED, 1}, {38, 80, Route.WOODED, 1},
				{39, 80, Route.WOODED, 1}, {40, 80, Route.WOODED, 1}, {45, 80, Route.WOODED, 1},
				{52, 80, Route.WOODED, 1}, {53, 80, Route.WOODED, 1},
				{20, 10, Route.OPEN, 1}, {3, 80, Route.OPEN, 1}, {50, 0, Route.OPEN, 1},
				{58, 80, Route.OPEN, 1}, {59, 80, Route.OPEN, 1},
				{56, 0, Route.OPEN, 1}, {57, 0, Route.OPEN, 1},
				{1, 0, Route.OPEN, 0}, {17, 0, Route.OPEN, 0}, {19, 0, Route.OPEN, 0},
				{31, 0, Route.OPEN, 0}, {34, 0, Route.OPEN, 0}, {43, 0, Route.OPEN, 0}, {49, 0, Route.OPEN, 0},
		};
		for (int i = 0; i < cases.length; i++) {
			terrain.point = new FreerideSurface(500.25, 0, Double.NaN, cases[i][0], cases[i][1] / 100.0, 0, false, null);
			guess.at(ground, i, 0, 0);
			expect(ground, i, 501, (byte) cases[i][2], cases[i][3] == 1 ? dev.ski.core.terrain.Surface.GRASS : dev.ski.core.terrain.Surface.NONE);
		}
		int offset = cases.length;
		terrain.point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 0, false, new Mix(7, .6));
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.OPEN, dev.ski.core.terrain.Surface.NONE);
		terrain.point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 0, false, new Mix(7, .3));
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
		terrain.point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 3, true, new Mix(7, .9));
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.OPEN, dev.ski.core.terrain.Surface.SNOW);
		terrain.point = new FreerideSurface(500.25, 6, Double.NaN, 0, 0, 16, true, null);
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.OPEN, dev.ski.core.terrain.Surface.SNOW);
		terrain.point = new FreerideSurface(500.25, 2, Double.NaN, 5, 0, 0, true, null);
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.OPEN, dev.ski.core.terrain.Surface.ICE);
		terrain.point = new FreerideSurface(500.25, 13, Double.NaN, 3, 0, 0, false, null);
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.OPEN, dev.ski.core.terrain.Surface.NONE);
		terrain.point = new FreerideSurface(500.25, 14, Double.NaN, 36, 0.8, 0, false, null);
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.WOODED, dev.ski.core.terrain.Surface.GRASS);
		terrain.point = new FreerideSurface(500.25, 15, Double.NaN, 52, 0.8, 0, false, null);
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.WOODED, dev.ski.core.terrain.Surface.GRASS);
		terrain.point = new FreerideSurface(500.25, 14, Double.NaN, 22, 0.8, 0, true, new Mix(6, .6));
		guess.at(ground, offset, 0, 0);
		expect(ground, offset++, 501, Route.WOODED, dev.ski.core.terrain.Surface.SNOW);
		terrain.point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 0, true, new Mix(6, .4));
		guess.at(ground, offset, 0, 0);
		expect(ground, offset, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
	}

	@Test void freerideSeaCliffsKeepShelfCoverAndSubmergedSea() throws Exception {
		Freeride terrain = new Freeride();
		terrain.seaCliff = true;
		terrain.point = new FreerideSurface(60.25, 0, 63, 34, 0, 0, false, null);
		AlpinePrediction guess = freeride(terrain);
		Ground ground = ground();
		byte[] covers = {0, 1, 2, 3};
		dev.ski.core.terrain.Surface[] expected = {
				dev.ski.core.terrain.Surface.NONE,
				dev.ski.core.terrain.Surface.GRASS,
				dev.ski.core.terrain.Surface.GRASS,
				dev.ski.core.terrain.Surface.NONE
		};
		for (int i = 0; i < covers.length; i++) {
			terrain.cliffShelf = covers[i];
			guess.at(ground, i, 0, 0);
			expect(ground, i, 83, Route.OPEN, expected[i]);
		}
		terrain.cliffHeight = 58.0;
		guess.at(ground, 4, 0, 0);
		expect(ground, 4, 63, Route.WET, dev.ski.core.terrain.Surface.NONE);
		terrain.cliffIsRock = false;
		terrain.point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 0, false, null);
		guess.at(ground, 5, 0, 0);
		expect(ground, 5, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
	}

	@Test void freerideRiversNarrowerThanACellAndTheSeaStayVisible() throws Exception {
		Freeride terrain = new Freeride();
		AlpinePrediction guess = freeride(terrain);
		Ground ground = new Ground(0, 0, 256, 16);
		terrain.river = 480;
		guess.at(ground, 0, 0, 0);
		expect(ground, 0, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
		terrain.river = 500.5;
		guess.at(ground, 1, 0, 0);
		expect(ground, 1, 501, Route.WET, dev.ski.core.terrain.Surface.NONE);
		terrain.river = 503;
		terrain.point = new FreerideSurface(500.25, 0, Double.NaN, 3, 0, 0, true, null);
		guess.at(ground, 2, 0, 0);
		expect(ground, 2, 503, Route.OPEN, dev.ski.core.terrain.Surface.ICE);
		terrain.river = Double.NaN;
		terrain.point = new FreerideSurface(-300.25, 0, 63, 6, 0, 0, false, null);
		guess.at(ground, 3, 0, 0);
		expect(ground, 3, 63, Route.WET, dev.ski.core.terrain.Surface.NONE);
		int asked = terrain.rivers.size();
		terrain.point = new FreerideSurface(500.25, 0, 520, 15, 0, 0, false, null);
		guess.at(ground, 4, 0, 0);
		expect(ground, 4, 520, Route.WET, dev.ski.core.terrain.Surface.NONE);
		assertEquals(asked, terrain.rivers.size(), "Water already in the cell needs no river search");
	}

	@Test void freerideKeepsToTheBakedHorizonAndOtherAlpineWorldsToTheOldMapReach() throws Exception {
		assertEquals(AlpinePrediction.FREERIDE_REACH, freeride(new Freeride()).reach());
		Freeride classic = new Freeride();
		classic.freeride = false;
		AlpinePrediction guess = new AlpinePrediction(classic, new FixedBiomeSource(warm), null, 63, -2032, 2031);
		assertEquals(dev.ski.core.route.Guess.FAR, guess.reach());
		Ground ground = new Ground(0, 0, 64, 32);
		guess.at(ground, 0, 0, 0);
		assertArrayEquals(new double[] {0, 0, 1, -1}, classic.samples.getFirst(), "Other Alpine worlds keep their full-detail point sample");
		assertTrue(classic.rivers.isEmpty());
		assertEquals(dev.ski.core.route.Guess.FAR, prediction(new LegacyTerrain(6), warm, 63).reach());
	}

	/** Mirrors dev.nano.frizzzlesdream.api.DreamTerrainQuery for standalone unit tests without classpath collisions. */
	public interface MockQueryApi {
		int algorithmVersion();
		boolean isFreeride();
		void sampleSurface(double x, double z, boolean detailed, double footprint, MockSurfacePoint out);
		int columnCover(int x, int z);
		double riverAcross(double x0, double z0, double size, double minHalfWidth);
		boolean sampleSeaCliffLod(double x, double z, double baseHeight, MockCliffPoint out);
		boolean sampleMapTile(double startX, double startZ, double step, int width, int height,
				int minY, int maxY, int flags, float[] outHeight, byte[] outKind, byte[] outSurface, byte[] outPreview);
		int[] missingMapWindows(double minX, double minZ, double maxX, double maxZ);
		CompletableFuture<Void> prepareMapWindowAsync(int wx, int wz);
		boolean pushCachedSecondaryOnly();
		void popCachedSecondaryOnly(boolean previous);

		final class MockSurfacePoint {
			public double height;
			public int cover;
			public double waterLevel;
			public int biome;
			public double forestFactor;
			public int snowLayers;
			public boolean snowfall;
			public boolean hasMix;
			public int mixCover;
			public double mixShare;
			public MockSurfacePoint() {}
		}

		final class MockCliffPoint {
			public double height;
			public byte shelfCover;
			public MockCliffPoint() {}
		}
	}

	/** Intentionally private to mirror an obfuscated package-private implementation inside dev.nano.frizzzlesdream.p. */
	private static final class PrivateMockQuery implements MockQueryApi {
		final int version;
		final boolean freeride;
		double height = 500.25, waterLevel = Double.NaN, forestFactor = 0.0, mixShare = 0.0, river = Double.NaN, cliffHeight = 82.4;
		int cover = 0, biome = 3, snowLayers = 0, mixCover = 0;
		boolean snowfall = false, hasMix = false, cliffHit = false, handleBatch = true;
		byte cliffShelf = 1;
		final AtomicInteger batchCalls = new AtomicInteger();
		final AtomicBoolean cachedSecondary = new AtomicBoolean();
		final List<double[]> calls = new ArrayList<>();

		PrivateMockQuery(int version, boolean freeride) {
			this.version = version;
			this.freeride = freeride;
		}

		@Override public int algorithmVersion() { return version; }
		@Override public boolean isFreeride() { return freeride; }
		@Override public void sampleSurface(double x, double z, boolean detailed, double footprint, MockSurfacePoint out) {
			calls.add(new double[] {x, z, detailed ? 1 : 0, footprint});
			out.height = height;
			out.cover = cover;
			out.waterLevel = waterLevel;
			out.biome = biome;
			out.forestFactor = forestFactor;
			out.snowLayers = snowLayers;
			out.snowfall = snowfall;
			out.hasMix = hasMix;
			out.mixCover = mixCover;
			out.mixShare = mixShare;
		}
		@Override public int columnCover(int x, int z) { return 4; }
		@Override public double riverAcross(double x0, double z0, double size, double minHalfWidth) { return river; }
		@Override public boolean sampleSeaCliffLod(double x, double z, double baseHeight, MockCliffPoint out) {
			if (!cliffHit) return false;
			out.height = cliffHeight;
			out.shelfCover = cliffShelf;
			return true;
		}
		@Override public boolean sampleMapTile(double startX, double startZ, double step, int width, int height,
				int minY, int maxY, int flags, float[] outHeight, byte[] outKind, byte[] outSurface, byte[] outPreview) {
			batchCalls.incrementAndGet();
			if (!handleBatch) return false;
			for (int i = 0; i < width * height; i++) {
				outHeight[i] = 321.0F;
				outKind[i] = Route.OPEN;
				outSurface[i] = (byte) dev.ski.core.terrain.Surface.SNOW.ordinal();
				outPreview[i] = 0;
			}
			return true;
		}
		@Override public int[] missingMapWindows(double minX, double minZ, double maxX, double maxZ) { return new int[] {1, -2}; }
		@Override public CompletableFuture<Void> prepareMapWindowAsync(int wx, int wz) { return CompletableFuture.completedFuture(null); }
		@Override public boolean pushCachedSecondaryOnly() { return cachedSecondary.getAndSet(true); }
		@Override public void popCachedSecondaryOnly(boolean previous) { cachedSecondary.set(previous); }
	}

	@Test void queryApiBridgeWorksWithPrivateImplementationInClassicAndFreerideModes() throws Exception {
		// 1. Classic non-freeride (algorithm 5 glacial column fallback + algorithm 7 snow/water)
		PrivateMockQuery glacial = new PrivateMockQuery(5, false);
		glacial.height = 700.25;
		glacial.snowLayers = -1;
		AlpinePrediction glacialGuess = new AlpinePrediction(glacial, MockQueryApi.class, new FixedBiomeSource(cold), null, 63, -1280, 1984);
		Ground ground = ground();
		glacialGuess.at(ground, 0, 17, 31);
		expect(ground, 0, 701, Route.OPEN, dev.ski.core.terrain.Surface.NONE);

		// 2. Freeride mode: surface + mix + sea cliff + river + batch map tile + windows + cached-secondary fallback
		PrivateMockQuery freeride = new PrivateMockQuery(7, true);
		AlpinePrediction guess = new AlpinePrediction(freeride, MockQueryApi.class, null, null, 63, -2032, 2031);
		assertEquals(AlpinePrediction.FREERIDE_REACH, guess.reach());
		assertArrayEquals(new int[] {1, -2}, guess.missingWindows(-100, -100, 100, 100));
		assertDoesNotThrow(() -> guess.prepareWindowAsync(1, -2).get());

		freeride.biome = 22;
		freeride.forestFactor = 0.8;
		freeride.hasMix = true;
		freeride.mixCover = 6;
		freeride.mixShare = 0.6;
		Ground wide = new Ground(0, 0, 64, 4);
		guess.at(wide, 0, 2, 2);
		expect(wide, 0, 501, Route.WOODED, dev.ski.core.terrain.Surface.SNOW);
		assertArrayEquals(new double[] {2, 2, 0, 4}, freeride.calls.getFirst());

		freeride.cliffHit = true;
		freeride.cliffHeight = 82.4;
		freeride.cliffShelf = 1;
		guess.at(wide, 1, 6, 2);
		expect(wide, 1, 83, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);

		freeride.cliffHit = false;
		freeride.river = 505.0;
		freeride.snowfall = false;
		guess.at(wide, 2, 10, 2);
		expect(wide, 2, 505, Route.WET, dev.ski.core.terrain.Surface.NONE);

		Ground tile = new Ground(0, 0, 16, 4);
		assertTrue(guess.sampleTile(tile, 0, 0, 4, 4, true, null));
		assertEquals(1, freeride.batchCalls.get());
		expect(tile, 0, 321, Route.OPEN, dev.ski.core.terrain.Surface.SNOW);

		// Fallback path when sampleMapTile returns false must push/pop cachedSecondaryOnly cleanly.
		freeride.handleBatch = false;
		freeride.river = Double.NaN;
		freeride.hasMix = false;
		freeride.cover = 0;
		freeride.biome = 3;
		Ground tileFallback = new Ground(0, 0, 8, 4);
		assertTrue(guess.sampleTile(tileFallback, 0, 0, 2, 2, false, null));
		assertFalse(freeride.cachedSecondary.get(), "popCachedSecondaryOnly must restore thread state");
		expect(tileFallback, 0, 501, Route.OPEN, dev.ski.core.terrain.Surface.GRASS);
	}

	/** Mirrors DreamTerrainQuery v2 (API_VERSION = 2 with pre-classified mapKind/mapSurface on SurfacePoint). */
	public interface MockQueryApiV2 {
		int API_VERSION = 2;
		default int apiVersion() { return API_VERSION; }
		int algorithmVersion();
		boolean isFreeride();
		void sampleSurface(double x, double z, boolean detailed, double footprint, MockSurfacePointV2 out);
		int columnCover(int x, int z);
		double riverAcross(double x0, double z0, double size, double minHalfWidth);
		boolean sampleSeaCliffLod(double x, double z, double baseHeight, MockQueryApi.MockCliffPoint out);

		final class MockSurfacePointV2 {
			public double height;
			public int cover;
			public double waterLevel;
			public int biome;
			public double forestFactor;
			public int snowLayers;
			public boolean snowfall;
			public boolean hasMix;
			public int mixCover;
			public double mixShare;
			public byte mapKind = Route.UNSEEN;
			public byte mapSurface = (byte) dev.ski.core.terrain.Surface.NONE.ordinal();
			public MockSurfacePointV2() {}
		}
	}

	@Test void queryApiV2UsesPreClassifiedMapFieldsWithoutMagicNumbersAndAvoidsInstanceThreadLocals() throws Exception {
		// Verify no per-instance ThreadLocal fields remain on AlpinePrediction.
		for (Field f : AlpinePrediction.class.getDeclaredFields()) {
			if (ThreadLocal.class.isAssignableFrom(f.getType())) {
				assertTrue(Modifier.isStatic(f.getModifiers()),
						"AlpinePrediction must not keep per-instance ThreadLocal field: " + f.getName());
			}
		}

		final byte[] desiredKind = {Route.WOODED};
		final byte[] desiredSurface = {(byte) dev.ski.core.terrain.Surface.SNOW.ordinal()};
		final double[] desiredWater = {Double.NaN};
		final double[] desiredRiver = {Double.NaN};
		MockQueryApiV2 freerideV2 = new MockQueryApiV2() {
			@Override public int algorithmVersion() { return 7; }
			@Override public boolean isFreeride() { return true; }
			@Override public void sampleSurface(double x, double z, boolean detailed, double footprint, MockSurfacePointV2 out) {
				out.height = 412.3;
				// Intentionally bogus cover/biome magic numbers: v2 must NOT touch them when mapKind != UNSEEN.
				out.cover = 999;
				out.biome = 999;
				out.waterLevel = desiredWater[0];
				out.snowfall = false;
				out.forestFactor = 0.0;
				out.snowLayers = 0;
				out.hasMix = false;
				out.mapKind = desiredKind[0];
				out.mapSurface = desiredSurface[0];
			}
			@Override public int columnCover(int x, int z) { return 0; }
			@Override public double riverAcross(double x0, double z0, double size, double minHalfWidth) { return desiredRiver[0]; }
			@Override public boolean sampleSeaCliffLod(double x, double z, double baseHeight, MockQueryApi.MockCliffPoint out) { return false; }
		};

		AlpinePrediction guess = new AlpinePrediction(freerideV2, MockQueryApiV2.class, null, null, 63, -2032, 2031);
		Ground g = new Ground(0, 0, 64, 4);
		guess.at(g, 0, 2, 2);
		expect(g, 0, 413, Route.WOODED, dev.ski.core.terrain.Surface.SNOW);

		desiredKind[0] = Route.OPEN;
		desiredSurface[0] = (byte) dev.ski.core.terrain.Surface.ICE.ordinal();
		desiredWater[0] = 420.0;
		guess.at(g, 1, 6, 2);
		expect(g, 1, 420, Route.OPEN, dev.ski.core.terrain.Surface.ICE);

		// Narrow river across cell still overrides land classification.
		desiredWater[0] = Double.NaN;
		desiredKind[0] = Route.OPEN;
		desiredSurface[0] = (byte) dev.ski.core.terrain.Surface.GRASS.ordinal();
		desiredRiver[0] = 415.0;
		guess.at(g, 2, 10, 2);
		expect(g, 2, 415, Route.WET, dev.ski.core.terrain.Surface.NONE);

		// Classic non-freeride v2 also reads mapKind/mapSurface directly when present.
		desiredRiver[0] = Double.NaN;
		desiredKind[0] = Route.WOODED;
		desiredSurface[0] = (byte) dev.ski.core.terrain.Surface.GRASS.ordinal();
		MockQueryApiV2 classicV2 = new MockQueryApiV2() {
			@Override public int algorithmVersion() { return 7; }
			@Override public boolean isFreeride() { return false; }
			@Override public void sampleSurface(double x, double z, boolean detailed, double footprint, MockSurfacePointV2 out) {
				freerideV2.sampleSurface(x, z, detailed, footprint, out);
			}
			@Override public int columnCover(int x, int z) { return 0; }
			@Override public double riverAcross(double x0, double z0, double size, double minHalfWidth) { return Double.NaN; }
			@Override public boolean sampleSeaCliffLod(double x, double z, double baseHeight, MockQueryApi.MockCliffPoint out) { return false; }
		};
		AlpinePrediction classicGuess = new AlpinePrediction(classicV2, MockQueryApiV2.class, null, null, 63, -2032, 2031);
		Ground cg = ground();
		classicGuess.at(cg, 0, 0, 0);
		expect(cg, 0, 413, Route.WOODED, dev.ski.core.terrain.Surface.GRASS);
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.alpine.prediction.validation", matches = "true")
	void publishedAlpineModelPredictsBothPresetsAtNegativeAndPositiveCoordinates() throws Exception {
		final Class<?> modelType;
		try {
			modelType = Class.forName("dev.nano.frizzzlesdream.core.DreamTerrain");
		} catch (ClassNotFoundException protectedJar) {
			verifyProtectedReleaseQueryApi();
			return;
		}
		Class<?> settingsType = Class.forName("dev.nano.frizzzlesdream.core.TerrainSettings");
		var constructor = modelType.getConstructor(long.class, int.class, settingsType);
		var sample = modelType.getMethod("surface", double.class, double.class, boolean.class);
		var height = sample.getReturnType().getMethod("height");
		var cover = sample.getReturnType().getMethod("cover");
		var water = sample.getReturnType().getMethod("waterLevel");
		var snow = sample.getReturnType().getMethod("snowLayers");
		var snowfall = sample.getReturnType().getMethod("snowfall");
		Method queryMethod = AlpinePrediction.optionalMethod(modelType, "query");
		boolean scree = false, soil = false, negativeLand = false, wet = false, snowy = false;
		for (String preset : new String[] {"DEFAULT", "EXPANDED"}) {
			Object settings = settingsType.getField(preset).get(null);
			Object terrain = constructor.newInstance(8691716290065098958L, 7, settings);
			int sea = (int) settingsType.getMethod("seaLevel").invoke(settings);
			AlpinePrediction guess = prediction(terrain, warm, sea);
			AlpinePrediction queryGuess = queryMethod == null ? null : prediction(queryMethod.invoke(terrain), warm, sea);
			Ground ground = ground();
			Ground queryGround = ground();
			for (int z = -6144; z <= 6144; z += 256) for (int x = -6144; x <= 6144; x += 256) {
				Object point = sample.invoke(terrain, (double) x, (double) z, true);
				double high = Math.ceil((double) height.invoke(point));
				int material = (int) cover.invoke(point), layers = (int) snow.invoke(point);
				double localWater = (double) water.invoke(point);
				boolean cold = (boolean) snowfall.invoke(point);
				ground.kind[0] = Route.UNSEEN;
				guess.at(ground, 0, x, z);
				assertNotEquals(Route.UNSEEN, ground.kind[0], preset + " at " + x + "," + z);
				if (queryGuess != null) {
					queryGround.kind[0] = Route.UNSEEN;
					queryGuess.at(queryGround, 0, x, z);
					assertEquals(ground.height[0], queryGround.height[0], "Query height mismatch at " + x + "," + z);
					assertEquals(ground.kind[0], queryGround.kind[0], "Query kind mismatch at " + x + "," + z);
					assertEquals(ground.surface[0], queryGround.surface[0], "Query surface mismatch at " + x + "," + z);
				}
				boolean waterCell = localWater > high || high < sea;
				assertEquals(waterCell ? Math.max(Double.isFinite(localWater) ? localWater : sea, sea) : high, ground.height[0]);
				if (waterCell) {
					assertEquals(cold ? Route.OPEN : Route.WET, ground.kind[0]);
					wet |= !cold;
				} else {
					negativeLand |= high < 0;
					scree |= material == 7;
					soil |= material == 8;
					if (material == 6 && layers > 0) {
						assertEquals(dev.ski.core.terrain.Surface.SNOW.ordinal(), ground.surface[0]);
						snowy = true;
					}
					if (material == 0 && layers == 0) assertEquals(dev.ski.core.terrain.Surface.GRASS.ordinal(), ground.surface[0]);
					if ((material == 7 || material == 8) && layers == 0) assertEquals(dev.ski.core.terrain.Surface.NONE.ordinal(), ground.surface[0]);
				}
			}
		}
		// Rare soil scars need not intersect a 256-block grid in every Alpine release.
		// All cover codes, including soil, are exercised by newCoversAndThinSnowDoNotDisableTheMap.
		assertTrue(scree && negativeLand && wet && snowy, "Observed scree=" + scree + ", soil=" + soil + ", negativeLand=" + negativeLand + ", wet=" + wet + ", snowy=" + snowy);

		// Verify FreeridePreviewTerrain and SeaCliff3D integration.
		Object previewSettings = settingsType.getField("FREERIDE_PREVIEW").get(null);
		Class<?> layoutType = Class.forName("dev.nano.frizzzlesdream.core.MountainLayout");
		var withLayout = settingsType.getMethod("withMountainLayout", layoutType);
		Object previewTerrain = constructor.newInstance(8691716290065098958L, 7,
				withLayout.invoke(previewSettings, Enum.valueOf((Class) layoutType, "RANGES_V3")));
		int previewSea = (int) settingsType.getMethod("seaLevel").invoke(previewSettings);
		int previewMax = (int) settingsType.getMethod("maxHeight").invoke(previewSettings);
		AlpinePrediction previewGuess = new AlpinePrediction(previewTerrain, new FixedBiomeSource(warm), null, previewSea, -2032, previewMax);
		assertEquals(AlpinePrediction.FREERIDE_REACH, previewGuess.reach());
		if (queryMethod != null) {
			AlpinePrediction queryPreview = new AlpinePrediction(queryMethod.invoke(previewTerrain), new FixedBiomeSource(warm), null, previewSea, -2032, previewMax);
			assertEquals(AlpinePrediction.FREERIDE_REACH, queryPreview.reach());
		}
		// Invoking SeaCliff3D directly on AlpineTerrain avoids FreerideWorld's mod-logger dependency in the pure-model test jar.
		Class<?> cliffSampleType = Class.forName("dev.nano.frizzzlesdream.core.SeaCliff3D$SurfaceSample");
		Object cliffDiag = cliffSampleType.getConstructor().newInstance();
		assertDoesNotThrow(() -> {
			modelType.getMethod("seaCliff3DPoint", double.class, double.class).invoke(previewTerrain, 0.0, 0.0);
			modelType.getMethod("seaCliff3DLodHeight", double.class, double.class, double.class, cliffSampleType)
					.invoke(previewTerrain, 0.0, 0.0, 0.0, cliffDiag);
		});
	}

	/**
	 * Validates AlpinePrediction against a real protected/obfuscated Frizzzle's Dream release JAR
	 * where DreamTerrain is obfuscated into dev.nano.frizzzlesdream.p.* and only DreamTerrainQuery is public.
	 */
	private static void verifyProtectedReleaseQueryApi() throws Exception {
		Class<?> queryApi = Class.forName("dev.nano.frizzzlesdream.api.DreamTerrainQuery");
		Class<?> dreamAccess = Class.forName("dev.nano.frizzzlesdream.world.DreamAccess");
		assertEquals(queryApi, dreamAccess.getMethod("alpine$query").getReturnType());

		Class<?> obfTerrain = dreamAccess.getMethod("alpine$terrain").getReturnType();
		assertTrue(obfTerrain.getName().startsWith("dev.nano.frizzzlesdream.p."),
				"Expected DreamTerrain to remain obfuscated, got " + obfTerrain.getName());

		Constructor<?> ctor = null;
		for (Constructor<?> c : obfTerrain.getDeclaredConstructors()) {
			Class<?>[] p = c.getParameterTypes();
			if (p.length == 3 && p[0] == long.class && p[1] == int.class && !p[2].isPrimitive()) {
				ctor = c;
				break;
			}
		}
		assertNotNull(ctor, "Could not locate obfuscated DreamTerrain(long, int, TerrainSettings) constructor");
		ctor.setAccessible(true);
		Class<?> obfSettings = ctor.getParameterTypes()[2];

		Method toQuery = null;
		for (Method m : obfTerrain.getDeclaredMethods()) {
			if (m.getParameterCount() == 0 && m.getReturnType() == queryApi) {
				toQuery = m;
				break;
			}
		}
		assertNotNull(toQuery, "Could not locate obfuscated DreamTerrain.query() method");
		toQuery.setAccessible(true);

		boolean testedClassic = false, testedFreeride = false;
		for (Field f : obfSettings.getDeclaredFields()) {
			if (!Modifier.isStatic(f.getModifiers()) || f.getType() != obfSettings) continue;
			f.setAccessible(true);
			Object settings = f.get(null);
			if (settings == null) continue;
			Object terrain = ctor.newInstance(8691716290065098958L, 7, settings);
			Object query = toQuery.invoke(terrain);
			assertTrue(queryApi.isInstance(query));

			// Verify DreamTerrainQuery.forWorld(DreamAccess) returns the exact query object.
			Object host = Proxy.newProxyInstance(dreamAccess.getClassLoader(), new Class<?>[] {dreamAccess},
					(proxy, method, args) -> switch (method.getName()) {
						case "alpine$query" -> query;
						case "alpine$terrain" -> terrain;
						case "alpine$thinCrust" -> false;
						default -> null;
					});
			assertSame(query, queryApi.getMethod("forWorld", Object.class).invoke(null, host));

			boolean isFreeride = (boolean) queryApi.getMethod("isFreeride").invoke(query);
			if (!isFreeride && !testedClassic) {
				AlpinePrediction guess = new AlpinePrediction(query, new FixedBiomeSource(warm), null, 63, -1280, 1984);
				assertEquals(dev.ski.core.route.Guess.FAR, guess.reach());
				Ground g = ground();
				guess.at(g, 0, 0, 0);
				assertNotEquals(Route.UNSEEN, g.kind[0]);
				testedClassic = true;
			} else if (isFreeride && !testedFreeride) {
				AlpinePrediction guess = new AlpinePrediction(query, null, null, -1900, -2032, 2000);
				assertEquals(AlpinePrediction.FREERIDE_REACH, guess.reach());
				// Exercise macro batch tile sampling without needing to bake a full 8 km window.
				Ground tile = new Ground(0, 0, 256, 64);
				boolean[] preview = new boolean[tile.kind.length];
				assertTrue(guess.sampleTile(tile, 0, 0, tile.side, tile.side, true, preview));
				assertNotEquals(Route.UNSEEN, tile.kind[0], "Protected freeride macro tile must populate cells");
				// Exercise missingWindows check cleanly.
				assertNotNull(guess.missingWindows(-512, -512, 512, 512));
				testedFreeride = true;
			}
		}
		assertTrue(testedClassic && testedFreeride,
				"Expected both classic and freeride presets verified (classic=" + testedClassic + ", freeride=" + testedFreeride + ")");
	}
}
