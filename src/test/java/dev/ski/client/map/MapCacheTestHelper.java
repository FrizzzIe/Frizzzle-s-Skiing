package dev.ski.client.map;

import java.nio.file.Path;
import java.util.List;

import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;

/** Test-only bridge to benchmark package-private MapCache and MapRaster alongside Alpine map streaming. */
public final class MapCacheTestHelper {
	private MapCacheTestHelper() {}

	public static long[] benchmarkCacheAndRaster(Path dir, MapAskPayload asked, List<MapPayload> patches, int detail) {
		MapCache cache = new MapCache(dir);
		long t0 = System.nanoTime();
		cache.mergeAll(patches);
		long t1 = System.nanoTime();
		MapCache.Snapshot snap = cache.compose(asked, detail);
		long t2 = System.nanoTime();
		int[] pixels = MapRaster.draw(snap.map(), new MapRaster.Style(MapRaster.Mode.SURFACE, -2032, 2031, asked.scale()));
		long t3 = System.nanoTime();
		if (pixels.length == 0) throw new AssertionError();
		return new long[] {t1 - t0, t2 - t1, t3 - t2};
	}
}
