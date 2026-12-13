package dev.ski.compat.alpine;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

import com.mojang.serialization.Lifecycle;
import dev.ski.client.map.MapCacheTestHelper;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.map.MapStream;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import net.minecraft.SharedConstants;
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
import org.junit.jupiter.api.io.TempDir;

/** Offline benchmark comparing Alpine Freeride map generation before and after optimization. */
class AlpineMapBenchmarkTest {
	private static final long SEED = 8691716290065098958L;
	private static FixedBiomeSource biomes;
	@TempDir Path tempDir;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		Registry<Biome> reg = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
		Registry.register(reg, Biomes.PLAINS, new Biome.BiomeBuilder().hasPrecipitation(true).temperature(0.8F).downfall(0.5F)
				.mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY)
				.specialEffects(new BiomeSpecialEffects.Builder().fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build()).build());
		reg.freeze();
		biomes = new FixedBiomeSource(reg.getHolderOrThrow(Biomes.PLAINS));
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.alpine.map.benchmark", matches = "true")
	void benchmarkHotAndColdAlpineMaps() throws Exception {
		Class<?> regionType = Class.forName("dev.nano.frizzzlesdream.core.FreerideRegion");
		Method getDir = regionType.getDeclaredMethod("cacheDirectory");
		Method setDir = regionType.getDeclaredMethod("cacheDirectory", Path.class);
		getDir.setAccessible(true);
		setDir.setAccessible(true);
		Path previousDir = (Path) getDir.invoke(null);

		Class<?> worldType = Class.forName("dev.nano.frizzzlesdream.core.FreerideWorld");
		Method forget = worldType.getDeclaredMethod("forget");
		forget.setAccessible(true);

		Path alpineCache = tempDir.resolve("alpine-cache");
		try {
			setDir.invoke(null, alpineCache);
			forget.invoke(null);

			Class<?> modelType = Class.forName("dev.nano.frizzzlesdream.core.DreamTerrain");
			Class<?> settingsType = Class.forName("dev.nano.frizzzlesdream.core.TerrainSettings");
			Object settings = settingsType.getField("FREERIDE_PREVIEW").get(null);
			Object terrain = modelType.getConstructor(long.class, int.class, settingsType).newInstance(SEED, 7, settings);
			int sea = (int) settingsType.getMethod("seaLevel").invoke(settings);
			int maxH = (int) settingsType.getMethod("maxHeight").invoke(settings);
			AlpinePrediction prediction = new AlpinePrediction(terrain, biomes, null, sea, -2032, maxH);

			// Warm up window (0, 0) cleanly so hot timings at scale 1, 2, 4 exclude initial window bake.
			Method surface = modelType.getMethod("surface", double.class, double.class, boolean.class, double.class);
			long warmStart = System.nanoTime();
			surface.invoke(terrain, 0.0, 0.0, false, 4.0);
			System.out.printf(Locale.ROOT, "ALPINE BENCH warmup window (0,0): %.1f ms%n", (System.nanoTime() - warmStart) / 1e6);
			System.out.flush();

			// 1. Hot 513x513 benchmarks at scale = 1, 2, 4 (all inside window (0, 0) inner core +-2560)
			for (int scale : new int[] {1, 2, 4}) {
				runScaleBench("HOT", prediction, 0, 0, scale, MapAskPayload.HALF_MOST, 0);
			}

			// 2. Cold vs hot at scale = 16 (129x129 = +-1024m inside window (4,4) at 24576,24576) and scale = 64 (65x65 = +-2048m)
			for (int[] cfg : new int[][] {{16, 64}, {64, 32}}) {
				int scale = cfg[0], half = cfg[1];
				Path coldSub = tempDir.resolve("alpine-cold-" + scale);
				setDir.invoke(null, coldSub);
				forget.invoke(null);
				runScaleBench("COLD", prediction, 24576, 24576, scale, half, 1);
				runScaleBench("HOT2", prediction, 24576, 24576, scale, half, 2);
			}
		} finally {
			setDir.invoke(null, previousDir);
			forget.invoke(null);
		}
	}

	private void runScaleBench(String tag, AlpinePrediction prediction, int centerX, int centerZ, int scale, int half, int cacheSlot) {
		MapAskPayload asked = MapAskPayload.aligned(centerX, centerZ, scale, half);
		Ground ground = new Ground(asked.x(), asked.z(), asked.half() * asked.scale(), asked.scale());
		Guess guess = prediction.around(centerX, centerZ);
		List<MapPayload> patches = new ArrayList<>();
		Queue<Runnable> ownerQueue = new ConcurrentLinkedQueue<>();
		AtomicLong firstPatchNs = new AtomicLong(-1), stage1Ns = new AtomicLong(-1);
		int tile = MapStream.tileSize(ground.side);
		int across = (ground.side + tile - 1) / tile;
		int stage1Target = across * across;
		long t0 = System.nanoTime();
		Executor owner = ownerQueue::add;
		var future = MapStream.stream(ground, guess, null, owner, patch -> {
			long now = System.nanoTime() - t0;
			if (firstPatchNs.get() < 0) firstPatchNs.set(now);
			patches.add(patch);
			if (patches.size() == stage1Target && stage1Ns.get() < 0) stage1Ns.set(now);
		}, () -> false);

		while (!future.isDone()) {
			Runnable task;
			while ((task = ownerQueue.poll()) != null) task.run();
			Thread.onSpinWait();
		}
		Runnable tail;
		while ((tail = ownerQueue.poll()) != null) tail.run();
		future.join();
		long streamNs = System.nanoTime() - t0;

		Path cacheDir1 = tempDir.resolve("ski-cache-" + tag + "-" + scale + "-" + cacheSlot + "-d1");
		long[] d1 = MapCacheTestHelper.benchmarkCacheAndRaster(cacheDir1, asked, patches, 1);
		long[] d4 = scale >= 4 ? MapCacheTestHelper.benchmarkCacheAndRaster(tempDir.resolve("ski-cache-" + tag + "-" + scale + "-" + cacheSlot + "-d4"), asked, patches, 4) : new long[3];
		System.out.printf(Locale.ROOT,
				"ALPINE BENCH [%s] scale=%d patches=%d firstPatch=%.1f ms stage1=%.1f ms stream=%.1f ms | merge=%.1f ms compose(d1)=%.1f ms raster(d1)=%.1f ms | compose(d4)=%.1f ms raster(d4)=%.1f ms%n",
				tag, scale, patches.size(),
				firstPatchNs.get() < 0 ? -1.0 : firstPatchNs.get() / 1e6,
				stage1Ns.get() < 0 ? -1.0 : stage1Ns.get() / 1e6,
				streamNs / 1e6,
				d1[0] / 1e6, d1[1] / 1e6, d1[2] / 1e6,
				d4[1] / 1e6, d4[2] / 1e6);
		System.out.flush();
	}
}
