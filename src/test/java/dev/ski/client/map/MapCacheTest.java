package dev.ski.client.map;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;

class MapCacheTest {
	@TempDir Path folder;

	private static MapPayload map(int x, int z, int scale, int side, int high, boolean observed) {
		short[] height = new short[side * side];
		byte[] land = new byte[side * side];
		Arrays.fill(height, (short) (high * 2));
		Arrays.fill(land, (byte) (observed ? 40 : 0));
		return new MapPayload(x, z, scale, side, height, land);
	}

	private static int cell(MapPayload map, int x, int z) {
		return Math.floorDiv(x - map.fromX(), map.scale()) + Math.floorDiv(z - map.fromZ(), map.scale()) * map.side();
	}

	@Test
	void migratesLegacyPredictionsWithoutLosingObservationsOrLods() throws Exception {
		for (int version : new int[] {1, 2, 3, 4, 5, 6, 7}) migrateLegacy(version);
	}

	@Test
	void previewCellsRenderImmediatelyAndUpgradeToExactWithoutBlockingCompletion() {
		MapAskPayload asked = MapAskPayload.aligned(0, 0, 16, 16);
		int side = 2 * asked.half() + 1;
		int fromX = asked.x() - asked.half() * 16 - 8, fromZ = asked.z() - asked.half() * 16 - 8;
		int cells = side * side;
		byte[] land = new byte[cells];
		short[] height = new short[cells];
		Arrays.fill(height, (short) 200);
		// Band 2 (2 * Surface.LAND = 10) marks macro preview.
		Arrays.fill(land, (byte) (0 | (10 << 3)));
		MapPayload preview = new MapPayload(fromX, fromZ, 16, side, height, land);
		assertTrue(preview.preview(0));
		assertFalse(preview.observed(0));

		MapCache cache = new MapCache(folder.resolve("preview"));
		assertTrue(cache.mergeAll(List.of(preview)));
		MapCache.Snapshot previewSnap = cache.compose(asked);
		assertFalse(previewSnap.complete(), "Preview cells allow exact upgrades");
		assertEquals(100F, previewSnap.map().height(0));
		assertNull(cache.missingTileMask(asked, 16));

		byte[] exactLand = new byte[cells];
		short[] exactHeight = new short[cells];
		Arrays.fill(exactHeight, (short) 300);
		MapPayload exact = new MapPayload(fromX, fromZ, 16, side, exactHeight, exactLand);
		assertFalse(exact.preview(0));
		assertTrue(cache.mergeAll(List.of(exact)));
		MapCache.Snapshot exactSnap = cache.compose(asked);
		assertTrue(exactSnap.complete());
		assertEquals(150F, exactSnap.map().height(0));
		byte[] maskAfterExact = cache.missingTileMask(asked, 16);
		assertNotNull(maskAfterExact);
		assertEquals(0, maskAfterExact.length);

		var dirty = cache.drainDirtyForSave();
		assertFalse(dirty.isEmpty());
		MapCache.writeBatch(dirty);
		assertTrue(new MapCache(folder.resolve("preview")).compose(asked).complete());
	}

	private void migrateLegacy(int version) throws Exception {
		Path folder = this.folder.resolve("v" + version);
		MapCache cache = new MapCache(folder);
		cache.merge(map(0, 0, 1, 1, 123, true));
		cache.merge(map(16, 0, 1, 1, 101, false));
		MapPayload lod = map(32, 0, 1, 1, 145, false);
		lod.land()[0] |= (byte) 0x80;
		cache.merge(lod);
		cache.flush();
		try (var files = Files.list(folder)) {
			for (Path path : files.toList()) {
				byte[] bytes;
				try (var input = new GZIPInputStream(Files.newInputStream(path))) { bytes = input.readAllBytes(); }
				ByteBuffer.wrap(bytes).putInt(4, version); // All older versions have the same array layout.
				if (version < 5) {
					// Their pyramid stopped at 32 blocks to the cell: four levels fewer than now, so four less to every quality.
					int quality = 20 + MapCache.TILE * MapCache.TILE * 3;
					for (int at = quality; at < bytes.length; at++) if (bytes[at] > 0) bytes[at] -= 4;
				}
				try (var output = new GZIPOutputStream(Files.newOutputStream(path))) { output.write(bytes); }
			}
		}
		cache = new MapCache(folder);
		MapAskPayload asked = MapAskPayload.aligned(16, 0, 1, 32);
		MapCache.Snapshot restored = cache.compose(asked);
		assertFalse(restored.complete(), "Legacy prediction must not prevent a new server request");
		assertTrue(restored.map().observed(cell(restored.map(), 0, 0)));
		assertEquals(123, restored.map().height(cell(restored.map(), 0, 0)));
		assertFalse(restored.map().seen(cell(restored.map(), 16, 0)));
		assertTrue(restored.map().cached(cell(restored.map(), 32, 0)));
		assertEquals(145, restored.map().height(cell(restored.map(), 32, 0)));
		cache.merge(map(16, 0, 1, 1, 117, false));
		cache.flush();
		MapPayload upgraded = new MapCache(folder).compose(asked).map();
		assertEquals(117, upgraded.height(cell(upgraded, 16, 0)), "New direct predictions must survive another restart");
		assertTrue(upgraded.observed(cell(upgraded, 0, 0)));
		assertTrue(upgraded.cached(cell(upgraded, 32, 0)));
	}

	@Test
	void widestMapsPersistAndObservationsOutrankWidePredictions() {
		MapCache cache = new MapCache(folder);
		MapAskPayload wide = MapAskPayload.aligned(-70_000, 50_000, 512, 16);
		assertEquals(512, wide.scale());
		cache.merge(map(wide.x() - 16 * 512 - 256, wide.z() - 16 * 512 - 256, 512, 33, 900, false));
		// Fine observations climb the pyramid all the way and win over the wide guess where they are.
		cache.merge(map(wide.x() - 64, wide.z() - 64, 1, 129, 333, true));
		cache.flush();
		cache = new MapCache(folder);
		MapCache.Snapshot restored = cache.compose(wide);
		assertTrue(restored.complete());
		assertEquals(900, restored.map().height(0));
		assertEquals(333, restored.map().height(cell(restored.map(), wide.x(), wide.z())));
		assertTrue(restored.map().observed(cell(restored.map(), wide.x(), wide.z())));
		// A fine view falls back at most 32 times wider, never to a 512-block smear.
		MapCache.Snapshot fine = cache.compose(MapAskPayload.aligned(wide.x() + 4096, wide.z() + 4096, 1, 16));
		assertFalse(fine.map().seen(0));
	}

	@Test
	void incrementalPatchesDisplayAndPersistBeforeTheWholeMapIsReady() {
		MapAskPayload area = MapAskPayload.aligned(-19, -7, 1, 16);
		int fromX = area.x() - 16, fromZ = area.z() - 16;
		MapCache cache = new MapCache(folder);
		cache.merge(map(fromX, fromZ, 1, 1, 217, true));
		cache.merge(map(fromX, fromZ, 1, 16, 101, false));
		MapCache.Snapshot partial = cache.compose(area);
		assertFalse(partial.complete());
		assertEquals(101, partial.map().height(cell(partial.map(), fromX + 8, fromZ + 8)));
		assertEquals(217, partial.map().height(0));
		assertTrue(partial.map().observed(0));
		assertFalse(partial.map().seen(cell(partial.map(), fromX + 32, fromZ + 32)));
		cache.flush();
		cache = new MapCache(folder);
		assertFalse(cache.compose(area).complete());
		assertEquals(101, cache.compose(area).map().height(cell(partial.map(), fromX + 8, fromZ + 8)));
		for (int z = 0; z < 33; z += 16) for (int x = 0; x < 33; x += 16) {
			MapPayload patch = map(fromX + x, fromZ + z, 1, 16, 101, false);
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
		MapCache cache = new MapCache(folder);
		cache.merge(map(-128, -128, 1, 257, 123, true));
		cache.merge(map(1000, 1000, 1, 129, 88, true));
		cache.flush();
		cache = new MapCache(folder);
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			MapPayload restored = cache.compose(MapAskPayload.aligned(-64, -64, scale, 16)).map();
			int cell = cell(restored, -64, -64);
			assertTrue(restored.observed(cell), "scale " + scale);
			assertEquals(123, restored.height(cell));
		}
		MapPayload far = cache.compose(MapAskPayload.aligned(1060, 1060, 1, 16)).map();
		assertEquals(88, far.height(cell(far, 1060, 1060)));
	}

	@Test
	void unknownPredictedAndCoarserDataCannotEraseDetail() {
		MapCache cache = new MapCache(folder);
		cache.merge(map(-64, -64, 1, 129, 123, true));
		cache.merge(map(-64, -64, 1, 129, 200, false));
		MapPayload unknown = map(-64, -64, 1, 129, 0, false);
		Arrays.fill(unknown.land(), (byte) 3);
		cache.merge(unknown);
		cache.merge(map(-128, -128, 8, 33, 180, true));
		for (int scale : new int[] {1, 8, 32}) {
			MapPayload actual = cache.compose(MapAskPayload.aligned(0, 0, scale, 16)).map();
			assertEquals(123, actual.height(cell(actual, 0, 0)));
		}
		// A new observation at the same resolution does update edited terrain.
		cache.merge(map(-64, -64, 1, 129, 124, true));
		MapPayload changed = cache.compose(MapAskPayload.aligned(0, 0, 1, 16)).map();
		assertEquals(124, changed.height(cell(changed, 0, 0)));
	}

	@Test
	void cachedCoverageSkipsFetchesButCoarsePreviewStillNeedsDetail() {
		MapCache cache = new MapCache(folder);
		MapAskPayload request = MapAskPayload.aligned(-40, 9, 1, 32);
		cache.merge(map(-128, -128, 8, 33, 100, false));
		MapCache.Snapshot coarse = cache.compose(request);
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
		MapCache cache = new MapCache(folder);
		MapPayload observed = map(-128, -128, 1, 257, 120, true);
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
		cache = new MapCache(folder);
		MapAskPayload asked = MapAskPayload.aligned(0, 0, 8, 16);
		MapPayload coarse = cache.compose(asked).map();
		MapPayload display = cache.compose(asked, 4).map();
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
		MapCache cache = new MapCache(folder);
		MapPayload observed = map(-256, -256, 1, 513, 0, true);
		for (int z = 0; z < observed.side(); z++) {
			for (int x = 0; x < observed.side(); x++) {
				observed.height()[x + z * observed.side()] = (short) (x + 2 * z - 300);
			}
		}
		cache.merge(observed);
		MapAskPayload asked = MapAskPayload.aligned(-43, -29, 8, 16);
		MapCache.Snapshot snapshot = cache.compose(asked, 4);
		assertTrue(snapshot.complete());
		MapPayload display = snapshot.map();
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
		MapCache cache = new MapCache(folder);
		MapAskPayload asked = MapAskPayload.aligned(-40, -9, 8, 16);
		MapPayload coarse = map(asked.x() - asked.half() * 8 - 4, asked.z() - asked.half() * 8 - 4, 8, 33, 110, false);
		cache.merge(coarse);
		MapCache.Snapshot display = cache.compose(asked, 4);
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
		MapCache cache = new MapCache(folder);
		cache.merge(map(-128, -128, 1, 257, 123, true));
		cache.merge(map(-256, -256, 8, 65, 200, false));
		MapPayload display = cache.compose(MapAskPayload.aligned(-40, -9, 8, 16), 4).map();
		int cell = cell(display, -40, -9);
		assertTrue(display.observed(cell));
		assertEquals(123, display.height(cell));
		assertThrows(IllegalArgumentException.class, () -> cache.compose(MapAskPayload.aligned(0, 0, 2, 16), 4));
		assertThrows(IllegalArgumentException.class, () -> cache.compose(MapAskPayload.aligned(0, 0, 8, 16), 3));
	}

	@Test
	void coarserPyramidCellsNeverOverwriteFinerExactDataAtZoomBoundaries() {
		MapCache cache = new MapCache(folder.resolve("coarse_detail1"));
		cache.merge(map(0, 0, 1, 100, 100, false));
		cache.merge(map(0, 0, 1, 40, 300, true));
		cache.merge(map(-256, -256, 4, 129, 200, false));

		MapAskPayload asked = MapAskPayload.aligned(64, 64, 4, 32);
		MapPayload composed = cache.compose(asked).map();
		int c20 = cell(composed, 20, 20);
		assertEquals(300F, composed.height(c20));
		assertTrue(composed.observed(c20));

		int c50 = cell(composed, 50, 50);
		assertEquals(100F, composed.height(c50));
		assertFalse(composed.observed(c50));

		int c110 = cell(composed, 110, 64);
		assertEquals(200F, composed.height(c110));

		MapCache detailCache = new MapCache(folder.resolve("coarse_detail4"));
		detailCache.merge(map(0, 0, 1, 5, 300, true));
		detailCache.merge(map(0, 0, 2, 8, 250, false));
		detailCache.merge(map(-128, -128, 8, 33, 200, false));

		MapPayload display = detailCache.compose(MapAskPayload.aligned(0, 0, 8, 16), 4).map();
		int d6 = cell(display, 6, 6);
		assertEquals(250F, display.height(d6));
		assertFalse(display.observed(d6));

		int d2 = cell(display, 2, 2);
		assertEquals(300F, display.height(d2));
		assertTrue(display.observed(d2));
	}

	@Test
	void evictionQueuesDirtyTilesForDiskWriterWithoutSynchronousWritesAndSyncsPrunedSet() throws Exception {
		Path dir = folder.resolve("deferred_evict");
		MapCache cache = new MapCache(dir, 2);
		for (int i = 0; i < 4; i++) {
			cache.merge(map(i * 2048, 0, 1, 33, 90 + i, true));
			assertTrue(cache.residentTiles() <= 2);
		}
		// Eviction must NOT synchronously write .ski or .ski.tmp files on the atlas worker thread.
		assertFalse(Files.exists(dir), "Eviction must defer disk writes to drainDirtyForSave/DISK_WRITER");

		// Evicted dirty tiles remain readable before DISK_WRITER runs.
		MapPayload beforeWrite = cache.compose(MapAskPayload.aligned(16, 16, 1, 16)).map();
		assertEquals(90, beforeWrite.height(cell(beforeWrite, 16, 16)));

		List<MapCache.DirtyTile> batch = cache.drainDirtyForSave();
		assertTrue(batch.size() >= 4, "All evicted and resident dirty tiles must drain together");
		MapCache.SaveOutcome outcome = MapCache.writeBatchOutcome(batch, 2, 1024L * 1024L);
		cache.completeSave(outcome);
		assertTrue(Files.isDirectory(dir));
		assertTrue(cache.drainDirtyForSave().isEmpty(), "Draining again without edits produces no redundant writes");
	}

	@Test
	void inFlightEvictedTileRemainsReadableBeforeAndAfterDiskWriteCompletes() {
		Path dir = folder.resolve("inflight_evict");
		MapCache cache = new MapCache(dir, 2);
		for (int i = 0; i < 4; i++) {
			cache.merge(map(i * 2048, 0, 1, 33, 90 + i, true));
			assertTrue(cache.residentTiles() <= 2);
		}
		List<MapCache.DirtyTile> batch = cache.drainDirtyForSave();
		assertFalse(Files.exists(dir), "DISK_WRITER has not executed yet");

		// Reading tile 0 while it is in flight (before DISK_WRITER writes the file) must return explored terrain.
		MapPayload whileInFlight = cache.compose(MapAskPayload.aligned(16, 16, 1, 16)).map();
		assertEquals(90, whileInFlight.height(cell(whileInFlight, 16, 16)));
		assertTrue(whileInFlight.observed(cell(whileInFlight, 16, 16)));

		// Complete DISK_WRITER batch and notify WORKER.
		MapCache.SaveOutcome outcome = MapCache.writeBatchOutcome(batch);
		cache.completeSave(outcome);
		assertTrue(outcome.failed().isEmpty());

		// Evict tile 0 again from resident memory by reading tiles 2 & 3, then reload tile 0 from disk on the SAME MapCache.
		cache.compose(MapAskPayload.aligned(2 * 2048 + 16, 16, 1, 16));
		cache.compose(MapAskPayload.aligned(3 * 2048 + 16, 16, 1, 16));
		MapPayload fromDisk = cache.compose(MapAskPayload.aligned(16, 16, 1, 16)).map();
		assertEquals(90, fromDisk.height(cell(fromDisk, 16, 16)));
		assertTrue(fromDisk.observed(cell(fromDisk, 16, 16)));
	}

	@Test
	void inFlightSnapshotWinsOverStaleDiskFileBeforeWriteCompletes() {
		Path dir = folder.resolve("inflight_stale_disk");
		MapCache cache = new MapCache(dir, 2);
		// Persist an older version of tile 0 (height 90) to disk.
		cache.merge(map(0, 0, 1, 33, 90, false));
		cache.flush();

		// Merge a newer higher-quality observation (height 140) into tile 0, evict it, and drain for DISK_WRITER.
		cache.merge(map(0, 0, 1, 33, 140, true));
		cache.merge(map(2048, 0, 1, 33, 100, true));
		cache.merge(map(4096, 0, 1, 33, 101, true));
		List<MapCache.DirtyTile> batch = cache.drainDirtyForSave();

		// Before DISK_WRITER replaces the older disk file, tile() must serve the newer in-flight snapshot (140), not stale disk (90).
		MapPayload duringWrite = cache.compose(MapAskPayload.aligned(16, 16, 1, 16)).map();
		assertEquals(140, duringWrite.height(cell(duringWrite, 16, 16)));
		assertTrue(duringWrite.observed(cell(duringWrite, 16, 16)));

		cache.completeSave(MapCache.writeBatchOutcome(batch));
		// Evict again and confirm disk now holds 140 too.
		cache.compose(MapAskPayload.aligned(2048 + 16, 16, 1, 16));
		cache.compose(MapAskPayload.aligned(4096 + 16, 16, 1, 16));
		MapPayload afterWrite = cache.compose(MapAskPayload.aligned(16, 16, 1, 16)).map();
		assertEquals(140, afterWrite.height(cell(afterWrite, 16, 16)));
		assertTrue(afterWrite.observed(cell(afterWrite, 16, 16)));
	}

	@Test
	void failedDiskWriteRecoversDirtyTileForReadAndRetry() {
		Path dir = folder.resolve("failed_write");
		MapCache cache = new MapCache(dir, 2);
		for (int i = 0; i < 3; i++) {
			cache.merge(map(i * 2048, 0, 1, 33, 120 + i, true));
		}
		List<MapCache.DirtyTile> batch = cache.drainDirtyForSave();
		assertFalse(batch.isEmpty());

		// Simulate complete write failure for every tile in the batch.
		cache.completeSave(new MapCache.SaveOutcome(List.of(), batch, List.of()));

		// Evicted tile 0 must still be readable and re-queued for the next save attempt.
		MapPayload readBack = cache.compose(MapAskPayload.aligned(16, 16, 1, 16)).map();
		assertEquals(120, readBack.height(cell(readBack, 16, 16)));
		List<MapCache.DirtyTile> retry = cache.drainDirtyForSave();
		assertEquals(batch.size(), retry.size(), "All failed tiles must be re-drained for retry");
		cache.completeSave(MapCache.writeBatchOutcome(retry));
		assertTrue(new MapCache(dir).compose(MapAskPayload.aligned(16, 16, 1, 16)).map().observed(cell(readBack, 16, 16)));
	}

	@Test
	void evictionPreservesTilesOnDiskAndCapsResidentMemory() {
		MapCache cache = new MapCache(folder, 2);
		for (int i = 0; i < 6; i++) {
			cache.merge(map(i * 2048, 0, 1, 33, 90 + i, true));
			assertTrue(cache.residentTiles() <= 2);
		}
		cache.flush();
		for (int i = 0; i < 6; i++) {
			MapPayload restored = cache.compose(MapAskPayload.aligned(i * 2048 + 16, 16, 1, 16)).map();
			assertEquals(90 + i, restored.height(cell(restored, i * 2048 + 16, 16)));
			assertTrue(cache.residentTiles() <= 2);
		}
	}

	@Test
	void separatesWorldsAndDimensions() {
		Path overworld = MapCache.directory(folder, "server.example:25565", "minecraft:overworld");
		Path nether = MapCache.directory(folder, "server.example:25565", "minecraft:the_nether");
		Path other = MapCache.directory(folder, "different.example:25565", "minecraft:overworld");
		assertNotEquals(overworld, nether);
		assertNotEquals(overworld, other);
		MapAskPayload asked = MapAskPayload.aligned(16, 16, 1, 16);
		MapCache saved = new MapCache(overworld);
		saved.merge(map(0, 0, 1, 33, 120, true));
		saved.flush();
		assertTrue(new MapCache(overworld).compose(asked).complete());
		assertFalse(new MapCache(nether).compose(asked).complete());
		assertFalse(new MapCache(other).compose(asked).complete());
	}

	@Test
	void corruptTileIsIgnoredAndCanBeRebuilt() throws Exception {
		Files.writeString(folder.resolve("1_0_0.ski"), "broken tile");
		MapCache cache = new MapCache(folder);
		MapAskPayload asked = MapAskPayload.aligned(16, 16, 1, 16);
		assertFalse(cache.compose(asked).complete());
		cache.merge(map(0, 0, 1, 33, 90, true));
		cache.flush();
		assertTrue(new MapCache(folder).compose(asked).complete());
	}

	@Test
	void diskCachePrunesOldestTilesWhenOverFileOrByteBudget() throws Exception {
		Path dir = folder.resolve("bounded");
		Files.createDirectories(dir);
		long baseTime = System.currentTimeMillis() - 60_000L;
		for (int i = 0; i < 6; i++) {
			Path file = dir.resolve("1_" + i + "_0.ski");
			Files.write(file, new byte[256]);
			Files.setLastModifiedTime(file, FileTime.fromMillis(baseTime + i * 1_000L));
		}
		Path staleTmp = dir.resolve("1_99_0.ski.tmp");
		Files.write(staleTmp, new byte[16]);
		Files.setLastModifiedTime(staleTmp, FileTime.fromMillis(System.currentTimeMillis() - 7_200_000L));

		List<String> removed = MapCache.pruneDirectory(dir, 3, 1024L * 1024L, java.util.Set.of("1_0_0.ski"));
		assertFalse(Files.exists(staleTmp), "stale .tmp files must be removed");
		assertEquals(3, removed.size());
		assertTrue(Files.exists(dir.resolve("1_0_0.ski")), "protected active tile must be kept");
		assertFalse(Files.exists(dir.resolve("1_1_0.ski")));
		assertFalse(Files.exists(dir.resolve("1_2_0.ski")));
		assertFalse(Files.exists(dir.resolve("1_3_0.ski")));
		assertTrue(Files.exists(dir.resolve("1_4_0.ski")));
		assertTrue(Files.exists(dir.resolve("1_5_0.ski")));

		List<String> byteRemoved = MapCache.pruneDirectory(dir, 10, 512L, java.util.Set.of());
		assertEquals(1, byteRemoved.size());
		assertFalse(Files.exists(dir.resolve("1_0_0.ski")));
		assertTrue(Files.exists(dir.resolve("1_4_0.ski")));
		assertTrue(Files.exists(dir.resolve("1_5_0.ski")));
	}

	@Test
	@EnabledIfSystemProperty(named = "ski.map.benchmark", matches = "true")
	void benchmarkCachedMapAndRaster() {
		MapCache cache = new MapCache(folder);
		cache.merge(map(-256, -256, 1, 513, 140, true));
		MapAskPayload asked = MapAskPayload.aligned(0, 0, 1, 256);
		long[] compose = new long[11], raster = new long[11];
		for (int run = -5; run < compose.length; run++) {
			long before = System.nanoTime();
			MapCache.Snapshot snapshot = cache.compose(asked);
			long middle = System.nanoTime();
			int[] pixels = MapRaster.draw(snapshot.map());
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
