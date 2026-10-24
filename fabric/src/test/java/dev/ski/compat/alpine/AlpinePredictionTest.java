package dev.ski.compat.alpine;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.serialization.Lifecycle;
import dev.ski.route.Route;
import java.util.concurrent.atomic.AtomicInteger;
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
	private static Route.Ground ground() { return new Route.Ground(0, 0, 16, 1); }
	private static void expect(Route.Ground ground, int cell, float height, byte kind, dev.ski.terrain.Terrain.Surface surface) {
		assertEquals(height, ground.height[cell]);
		assertEquals(kind, ground.kind[cell]);
		assertEquals(surface.ordinal(), ground.surface[cell]);
	}

	@Test void newCoversAndThinSnowDoNotDisableTheMap() throws Exception {
		Terrain terrain = new Terrain();
		AlpinePrediction guess = prediction(terrain, cold, -1000);
		Route.Ground ground = ground();
		for (int material = 0; material <= 8; material++) {
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 0, false);
			guess.at(ground, material, -17, 31);
			dev.ski.terrain.Terrain.Surface expected = switch (material) {
				case 0 -> dev.ski.terrain.Terrain.Surface.GRASS;
				case 1 -> dev.ski.terrain.Terrain.Surface.SNOW;
				case 2, 3 -> dev.ski.terrain.Terrain.Surface.ICE;
				default -> dev.ski.terrain.Terrain.Surface.NONE;
			};
			expect(ground, material, 501, Route.OPEN, expected);
		}
		for (int material : new int[] {0, 4, 5, 6, 7, 8}) {
			terrain.point = new Surface(500.25, material, Double.NaN, 0, 3, true);
			guess.at(ground, 9 + material, 17, -31);
			expect(ground, 9 + material, 501, Route.OPEN, dev.ski.terrain.Terrain.Surface.SNOW);
		}
		terrain.point = new Surface(500.25, 6, Double.NaN, 0, 16, true);
		guess.at(ground, 20, 0, 0);
		expect(ground, 20, 501, Route.OPEN, dev.ski.terrain.Terrain.Surface.SNOW);
		terrain.point = new Surface(500.25, 7, Double.NaN, 0, 3, false);
		guess.at(ground, 21, 0, 0);
		expect(ground, 21, 501, Route.OPEN, dev.ski.terrain.Terrain.Surface.NONE);
	}

	@Test void negativeGroundAndLocalWaterUseWorldSettingsAndSlopeSnowClimate() throws Exception {
		Terrain terrain = new Terrain();
		Route.Ground ground = ground();
		AlpinePrediction guess = prediction(terrain, cold, -1000);
		terrain.point = new Surface(-400.25, 0, Double.NaN, 0, 0, false);
		guess.at(ground, 0, 0, 0);
		expect(ground, 0, -400, Route.OPEN, dev.ski.terrain.Terrain.Surface.GRASS);
		terrain.point = new Surface(-1050.25, 0, -1000, 0, 0, false);
		guess.at(ground, 1, 0, 0);
		expect(ground, 1, -1000, Route.WET, dev.ski.terrain.Terrain.Surface.NONE);
		terrain.point = new Surface(-400.25, 5, -352, 0, 0, false);
		guess.at(ground, 2, 0, 0);
		expect(ground, 2, -352, Route.WET, dev.ski.terrain.Terrain.Surface.NONE);
		terrain.point = new Surface(500.25, 5, 520, 0, 0, true);
		prediction(terrain, warm, -1000).at(ground, 3, 0, 0);
		expect(ground, 3, 520, Route.OPEN, dev.ski.terrain.Terrain.Surface.ICE);
		terrain.point = new Surface(500.25, 5, 2500, 0, 0, false);
		guess.at(ground, 4, 0, 0);
		assertEquals(Route.UNSEEN, ground.kind[4], "Water must also respect the dimension ceiling");
		terrain.point = new Surface(-1050.25, 5, -1000, 0, -1, false);
		guess.at(ground, 5, 0, 0);
		expect(ground, 5, -1000, Route.OPEN, dev.ski.terrain.Terrain.Surface.ICE);
	}

	@Test void treeMaskKeepsOpenSlopesOpenAndSnowyGrovesWooded() throws Exception {
		Terrain terrain = new Terrain();
		AlpinePrediction guess = prediction(terrain, grove, -1000);
		Route.Ground ground = ground();
		for (int cell = 0; cell < 4; cell++) {
			terrain.point = new Surface(500.25, cell < 2 ? 0 : 6, Double.NaN, cell % 2 == 0 ? .04 : .8, cell < 2 ? 0 : 16, true);
			guess.at(ground, cell, 0, 0);
			expect(ground, cell, 501, cell % 2 == 0 ? Route.OPEN : Route.WOODED,
					cell < 2 ? dev.ski.terrain.Terrain.Surface.GRASS : dev.ski.terrain.Terrain.Surface.SNOW);
		}
	}

	@Test void algorithmsFourThroughSevenStillWorkWithoutOptionalEcologyMethods() throws Exception {
		for (int version = 4; version <= 7; version++) {
			AlpinePrediction guess = prediction(new LegacyTerrain(version), cold, 63);
			Route.Ground ground = ground();
			guess.at(ground, 0, -17, -31);
			expect(ground, 0, 63, Route.OPEN, dev.ski.terrain.Terrain.Surface.ICE);
			guess.at(ground, 1, 17, 31);
			expect(ground, 1, 701, Route.OPEN, version == 4 ? dev.ski.terrain.Terrain.Surface.SNOW : dev.ski.terrain.Terrain.Surface.NONE);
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
			Route.Ground ground = new Route.Ground(-16, -16, 32, scale);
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
		Route.Ground ground = ground();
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

	@Test
	@EnabledIfSystemProperty(named = "ski.alpine.prediction.validation", matches = "true")
	void publishedAlpineModelPredictsBothPresetsAtNegativeAndPositiveCoordinates() throws Exception {
		Class<?> modelType = Class.forName("dev.nano.alpine.core.AlpineTerrain");
		Class<?> settingsType = Class.forName("dev.nano.alpine.core.TerrainSettings");
		var constructor = modelType.getConstructor(long.class, int.class, settingsType);
		var sample = modelType.getMethod("surface", double.class, double.class, boolean.class);
		var height = sample.getReturnType().getMethod("height");
		var cover = sample.getReturnType().getMethod("cover");
		var water = sample.getReturnType().getMethod("waterLevel");
		var snow = sample.getReturnType().getMethod("snowLayers");
		var snowfall = sample.getReturnType().getMethod("snowfall");
		boolean scree = false, soil = false, negativeLand = false, wet = false, snowy = false;
		for (String preset : new String[] {"DEFAULT", "EXPANDED"}) {
			Object settings = settingsType.getField(preset).get(null);
			Object terrain = constructor.newInstance(8691716290065098958L, 7, settings);
			int sea = (int) settingsType.getMethod("seaLevel").invoke(settings);
			AlpinePrediction guess = prediction(terrain, warm, sea);
			Route.Ground ground = ground();
			for (int z = -6144; z <= 6144; z += 256) for (int x = -6144; x <= 6144; x += 256) {
				Object point = sample.invoke(terrain, (double) x, (double) z, true);
				double high = Math.ceil((double) height.invoke(point));
				int material = (int) cover.invoke(point), layers = (int) snow.invoke(point);
				double localWater = (double) water.invoke(point);
				boolean cold = (boolean) snowfall.invoke(point);
				ground.kind[0] = Route.UNSEEN;
				guess.at(ground, 0, x, z);
				assertNotEquals(Route.UNSEEN, ground.kind[0], preset + " at " + x + "," + z);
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
						assertEquals(dev.ski.terrain.Terrain.Surface.SNOW.ordinal(), ground.surface[0]);
						snowy = true;
					}
					if (material == 0 && layers == 0) assertEquals(dev.ski.terrain.Terrain.Surface.GRASS.ordinal(), ground.surface[0]);
					if ((material == 7 || material == 8) && layers == 0) assertEquals(dev.ski.terrain.Terrain.Surface.NONE.ordinal(), ground.surface[0]);
				}
			}
		}
		// Rare soil scars need not intersect a 256-block grid in every Alpine release.
		// All cover codes, including soil, are exercised by newCoversAndThinSnowDoNotDisableTheMap.
		assertTrue(scree && negativeLand && wet && snowy, "Observed scree=" + scree + ", soil=" + soil + ", negativeLand=" + negativeLand + ", wet=" + wet + ", snowy=" + snowy);
	}
}
