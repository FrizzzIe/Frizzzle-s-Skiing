package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import dev.ski.SkiMapAskPayload;
import dev.ski.SkiMapPayload;

class SkiMapCacheTest {
	@TempDir Path folder;

	private static SkiMapPayload map(int x, int z, int scale, int side, int high, boolean observed) {
		short[] height = new short[side * side];
		byte[] land = new byte[side * side];
		Arrays.fill(height, (short) (high * 2));
		Arrays.fill(land, (byte) (observed ? 40 : 0));
		return new SkiMapPayload(x, z, scale, side, height, land);
	}

	private static int cell(SkiMapPayload map, int x, int z) {
		return Math.floorDiv(x - map.fromX(), map.scale()) + Math.floorDiv(z - map.fromZ(), map.scale()) * map.side();
	}

	@Test
	void keepsExploredGroundAcrossMovementZoomAndRestart() {
		SkiMapCache cache = new SkiMapCache(folder);
		cache.merge(map(-128, -128, 1, 257, 123, true));
		cache.merge(map(1000, 1000, 1, 129, 88, true));
		cache.flush();
		cache = new SkiMapCache(folder);
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			SkiMapPayload restored = cache.compose(SkiMapAskPayload.aligned(-64, -64, scale, 16)).map();
			int cell = cell(restored, -64, -64);
			assertTrue(restored.observed(cell), "scale " + scale);
			assertEquals(123, restored.height(cell));
		}
		SkiMapPayload far = cache.compose(SkiMapAskPayload.aligned(1060, 1060, 1, 16)).map();
		assertEquals(88, far.height(cell(far, 1060, 1060)));
	}

	@Test
	void unknownPredictedAndCoarserDataCannotEraseDetail() {
		SkiMapCache cache = new SkiMapCache(folder);
		cache.merge(map(-64, -64, 1, 129, 123, true));
		cache.merge(map(-64, -64, 1, 129, 200, false));
		SkiMapPayload unknown = map(-64, -64, 1, 129, 0, false);
		Arrays.fill(unknown.land(), (byte) 3);
		cache.merge(unknown);
		cache.merge(map(-128, -128, 8, 33, 180, true));
		for (int scale : new int[] {1, 8, 32}) {
			SkiMapPayload actual = cache.compose(SkiMapAskPayload.aligned(0, 0, scale, 16)).map();
			assertEquals(123, actual.height(cell(actual, 0, 0)));
		}
		// A new observation at the same resolution does update edited terrain.
		cache.merge(map(-64, -64, 1, 129, 124, true));
		SkiMapPayload changed = cache.compose(SkiMapAskPayload.aligned(0, 0, 1, 16)).map();
		assertEquals(124, changed.height(cell(changed, 0, 0)));
	}

	@Test
	void cachedCoverageSkipsFetchesButCoarsePreviewStillNeedsDetail() {
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapAskPayload request = SkiMapAskPayload.aligned(-40, 9, 1, 32);
		cache.merge(map(-128, -128, 8, 33, 100, false));
		SkiMapCache.Snapshot coarse = cache.compose(request);
		assertFalse(coarse.complete());
		assertTrue(coarse.map().seen(cell(coarse.map(), -40, 9)));
		cache.merge(map(-128, -128, 1, 257, 110, true));
		assertTrue(cache.compose(request).complete());
		long revision = cache.revision();
		cache.merge(map(-128, -128, 1, 257, 110, true));
		assertEquals(revision, cache.revision(), "Unchanged scans must not trigger another texture upload");
	}

	@Test
	void evictionPreservesTilesOnDiskAndCapsResidentMemory() {
		SkiMapCache cache = new SkiMapCache(folder, 2);
		for (int i = 0; i < 6; i++) {
			cache.merge(map(i * 2048, 0, 1, 33, 90 + i, true));
			assertTrue(cache.residentTiles() <= 2);
		}
		cache.flush();
		for (int i = 0; i < 6; i++) {
			SkiMapPayload restored = cache.compose(SkiMapAskPayload.aligned(i * 2048 + 16, 16, 1, 16)).map();
			assertEquals(90 + i, restored.height(cell(restored, i * 2048 + 16, 16)));
			assertTrue(cache.residentTiles() <= 2);
		}
	}

	@Test
	void separatesWorldsAndDimensions() {
		Path overworld = SkiMapCache.directory(folder, "server.example:25565", "minecraft:overworld");
		Path nether = SkiMapCache.directory(folder, "server.example:25565", "minecraft:the_nether");
		Path other = SkiMapCache.directory(folder, "different.example:25565", "minecraft:overworld");
		assertNotEquals(overworld, nether);
		assertNotEquals(overworld, other);
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(16, 16, 1, 16);
		SkiMapCache saved = new SkiMapCache(overworld);
		saved.merge(map(0, 0, 1, 33, 120, true));
		saved.flush();
		assertTrue(new SkiMapCache(overworld).compose(asked).complete());
		assertFalse(new SkiMapCache(nether).compose(asked).complete());
		assertFalse(new SkiMapCache(other).compose(asked).complete());
	}

	@Test
	void corruptTileIsIgnoredAndCanBeRebuilt() throws Exception {
		Files.writeString(folder.resolve("1_0_0.ski"), "broken tile");
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(16, 16, 1, 16);
		assertFalse(cache.compose(asked).complete());
		cache.merge(map(0, 0, 1, 33, 90, true));
		cache.flush();
		assertTrue(new SkiMapCache(folder).compose(asked).complete());
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.map.benchmark", matches = "true")
	void benchmarkCachedMapAndRaster() {
		SkiMapCache cache = new SkiMapCache(folder);
		cache.merge(map(-256, -256, 1, 513, 140, true));
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(0, 0, 1, 256);
		long[] compose = new long[11], raster = new long[11];
		for (int run = -5; run < compose.length; run++) {
			long before = System.nanoTime();
			SkiMapCache.Snapshot snapshot = cache.compose(asked);
			long middle = System.nanoTime();
			int[] pixels = SkiMapRaster.draw(snapshot.map());
			long after = System.nanoTime();
			assertTrue(snapshot.complete());
			assertEquals(513 * 513, pixels.length);
			if (run >= 0) {
				compose[run] = middle - before;
				raster[run] = after - middle;
			}
		}
		Arrays.sort(compose);
		Arrays.sort(raster);
		System.out.printf(Locale.ROOT, "MAP BENCH 513x513 cached compose %.3f ms, raster %.3f ms%n", compose[5] / 1e6, raster[5] / 1e6);
	}
}
