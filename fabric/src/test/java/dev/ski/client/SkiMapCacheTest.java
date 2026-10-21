package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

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
	void migratesLegacyPredictionsWithoutLosingObservationsOrLods() throws Exception {
		for (int version : new int[] {1, 2, 3}) migrateLegacy(version);
	}

	private void migrateLegacy(int version) throws Exception {
		Path folder = this.folder.resolve("v" + version);
		SkiMapCache cache = new SkiMapCache(folder);
		cache.merge(map(0, 0, 1, 1, 123, true));
		cache.merge(map(16, 0, 1, 1, 101, false));
		SkiMapPayload lod = map(32, 0, 1, 1, 145, false);
		lod.land()[0] |= (byte) 0x80;
		cache.merge(lod);
		cache.flush();
		try (var files = Files.list(folder)) {
			for (Path path : files.toList()) {
				byte[] bytes;
				try (var input = new GZIPInputStream(Files.newInputStream(path))) { bytes = input.readAllBytes(); }
				ByteBuffer.wrap(bytes).putInt(4, version); // All older versions have the same array layout.
				try (var output = new GZIPOutputStream(Files.newOutputStream(path))) { output.write(bytes); }
			}
		}
		cache = new SkiMapCache(folder);
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(16, 0, 1, 32);
		SkiMapCache.Snapshot restored = cache.compose(asked);
		assertFalse(restored.complete(), "Legacy prediction must not prevent a new server request");
		assertTrue(restored.map().observed(cell(restored.map(), 0, 0)));
		assertEquals(123, restored.map().height(cell(restored.map(), 0, 0)));
		assertFalse(restored.map().seen(cell(restored.map(), 16, 0)));
		assertTrue(restored.map().cached(cell(restored.map(), 32, 0)));
		assertEquals(145, restored.map().height(cell(restored.map(), 32, 0)));
		cache.merge(map(16, 0, 1, 1, 117, false));
		cache.flush();
		SkiMapPayload upgraded = new SkiMapCache(folder).compose(asked).map();
		assertEquals(117, upgraded.height(cell(upgraded, 16, 0)), "New direct predictions must survive another restart");
		assertTrue(upgraded.observed(cell(upgraded, 0, 0)));
		assertTrue(upgraded.cached(cell(upgraded, 32, 0)));
	}

	@Test
	void incrementalPatchesDisplayAndPersistBeforeTheWholeMapIsReady() {
		SkiMapAskPayload area = SkiMapAskPayload.aligned(-19, -7, 1, 16);
		int fromX = area.x() - 16, fromZ = area.z() - 16;
		SkiMapCache cache = new SkiMapCache(folder);
		cache.merge(map(fromX, fromZ, 1, 1, 217, true));
		cache.merge(map(fromX, fromZ, 1, 16, 101, false));
		SkiMapCache.Snapshot partial = cache.compose(area);
		assertFalse(partial.complete());
		assertEquals(101, partial.map().height(cell(partial.map(), fromX + 8, fromZ + 8)));
		assertEquals(217, partial.map().height(0));
		assertTrue(partial.map().observed(0));
		assertFalse(partial.map().seen(cell(partial.map(), fromX + 32, fromZ + 32)));
		cache.flush();
		cache = new SkiMapCache(folder);
		assertFalse(cache.compose(area).complete());
		assertEquals(101, cache.compose(area).map().height(cell(partial.map(), fromX + 8, fromZ + 8)));
		for (int z = 0; z < 33; z += 16) for (int x = 0; x < 33; x += 16) {
			SkiMapPayload patch = map(fromX + x, fromZ + z, 1, 16, 101, false);
			for (int cell = 0; cell < patch.land().length; cell++) {
				if (x + cell % 16 >= 33 || z + cell / 16 >= 33) patch.land()[cell] = 3;
			}
			cache.merge(patch);
		}
		assertTrue(cache.compose(area).complete());
		assertEquals(217, cache.compose(area).map().height(0));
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
	void denserDisplayRetainsNarrowObservedFeaturesAcrossZoomAndRestart() {
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapPayload observed = map(-128, -128, 1, 257, 120, true);
		Arrays.fill(observed.land(), (byte) 64); // Observed grass.
		for (int z = 0; z < observed.side(); z++) {
			for (int x = 0; x < 4; x++) {
				int cell = cell(observed, x, z - 128);
				observed.land()[cell] = 42; // A four-block-wide river, away from coarse sample centres.
				observed.height()[cell] = 160;
			}
		}
		cache.merge(observed);
		cache.flush();
		cache = new SkiMapCache(folder);
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(0, 0, 8, 16);
		SkiMapPayload coarse = cache.compose(asked).map();
		SkiMapPayload display = cache.compose(asked, 4).map();
		assertFalse(coarse.wet(cell(coarse, 1, 1)), "The old centre sample misses the river");
		assertTrue(display.observed(cell(display, 1, 1)));
		assertTrue(display.wet(cell(display, 1, 1)));
		assertEquals(80, display.height(cell(display, 1, 1)));
		assertEquals(coarse.fromX(), display.fromX());
		assertEquals(coarse.fromZ(), display.fromZ());
		assertEquals(coarse.side() * coarse.scale(), display.side() * display.scale());
	}

	@Test
	void denserDisplayKeepsWorldCoordinatesAndHeightsAtNegativePositions() {
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapPayload observed = map(-256, -256, 1, 513, 0, true);
		for (int z = 0; z < observed.side(); z++) {
			for (int x = 0; x < observed.side(); x++) {
				observed.height()[x + z * observed.side()] = (short) (x + 2 * z - 300);
			}
		}
		cache.merge(observed);
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(-43, -29, 8, 16);
		SkiMapCache.Snapshot snapshot = cache.compose(asked, 4);
		assertTrue(snapshot.complete());
		SkiMapPayload display = snapshot.map();
		for (int z = 0; z < display.side(); z++) {
			for (int x = 0; x < display.side(); x++) {
				int worldX = display.fromX() + x * display.scale() + display.scale() / 2;
				int worldZ = display.fromZ() + z * display.scale() + display.scale() / 2;
				int cell = x + z * display.side();
				assertTrue(display.observed(cell));
				assertEquals(observed.height()[cell(observed, worldX, worldZ)], display.height()[cell]);
			}
		}
	}

	@Test
	void coarseCoverageIsStillCompleteForADenserDisplay() {
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapAskPayload asked = SkiMapAskPayload.aligned(-40, -9, 8, 16);
		SkiMapPayload coarse = map(asked.x() - asked.half() * 8 - 4, asked.z() - asked.half() * 8 - 4, 8, 33, 110, false);
		cache.merge(coarse);
		SkiMapCache.Snapshot display = cache.compose(asked, 4);
		assertTrue(display.complete(), "More display detail must not repeat a completed server request");
		assertEquals(132, display.map().side());
		for (int cell = 0; cell < display.map().height().length; cell++) {
			assertTrue(display.map().seen(cell));
			assertFalse(display.map().observed(cell));
			assertEquals(110, display.map().height(cell));
		}
	}

	@Test
	void finerDisplayObservationsWinOverCoarsePredictions() {
		SkiMapCache cache = new SkiMapCache(folder);
		cache.merge(map(-128, -128, 1, 257, 123, true));
		cache.merge(map(-256, -256, 8, 65, 200, false));
		SkiMapPayload display = cache.compose(SkiMapAskPayload.aligned(-40, -9, 8, 16), 4).map();
		int cell = cell(display, -40, -9);
		assertTrue(display.observed(cell));
		assertEquals(123, display.height(cell));
		assertThrows(IllegalArgumentException.class, () -> cache.compose(SkiMapAskPayload.aligned(0, 0, 2, 16), 4));
		assertThrows(IllegalArgumentException.class, () -> cache.compose(SkiMapAskPayload.aligned(0, 0, 8, 16), 3));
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
