package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.Arrays;

import dev.ski.SkiMapAskPayload;
import dev.ski.SkiMapPayload;
import dev.ski.SkiTerrain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SkiLodMapCacheTest {
	@TempDir Path folder;
	private static SkiMapPayload map(int high, int flags) {
		short[] heights = new short[33 * 33];
		byte[] land = new byte[heights.length];
		Arrays.fill(heights, (short) (high * 2));
		Arrays.fill(land, (byte) (flags | SkiTerrain.Surface.ICE.ordinal() << 3));
		return new SkiMapPayload(-16, -16, 1, 33, heights, land);
	}
	@Test void savedLodsBeatPredictionsButNotLiveObservationsAndSurviveRestart() {
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapAskPayload area = new SkiMapAskPayload(0, 0, 1, 16);
		cache.merge(map(100, 0));
		cache.merge(map(200, 0x80));
		cache.merge(map(300, 0));
		cache.flush();
		cache = new SkiMapCache(folder);
		SkiMapPayload restored = cache.compose(area).map();
		assertEquals(200, restored.height(544));
		assertTrue(restored.cached(544));
		assertFalse(restored.observed(544));
		assertEquals(SkiTerrain.Surface.ICE, restored.surface(544));
		cache.merge(map(400, SkiTerrain.Surface.values().length << 3));
		cache.merge(map(500, 0x80));
		assertEquals(400, cache.compose(area).map().height(544));
		assertTrue(cache.compose(area).map().observed(544));
	}

	@Test void coarseDisplayFallbackDoesNotSuppressFinerImports() {
		SkiMapCache cache = new SkiMapCache(folder);
		SkiMapPayload coarse = map(200, 0x80);
		cache.merge(new SkiMapPayload(-32, -32, 2, 33, coarse.height(), coarse.land()));
		SkiMapAskPayload area = new SkiMapAskPayload(0, 0, 1, 16);
		assertTrue(cache.compose(area).map().cached(544));
		assertFalse(cache.recorded(area)[544], "Display fallback has only two-block precision");
		cache.merge(map(201, 0x80));
		assertTrue(cache.recorded(area)[544]);
		assertEquals(201, cache.compose(area).map().height(544));
	}
}
