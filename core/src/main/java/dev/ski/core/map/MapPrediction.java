package dev.ski.core.map;

import java.util.stream.IntStream;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;

/** Map-only previews of unexplored ground. Actual observations and route planning retain their resolution. */
public final class MapPrediction {
	private static final int PREVIEW_SCALE = 4;

	@FunctionalInterface
	public interface Sampler {
		void at(Ground country, int cell, int x, int z);
	}

	private MapPrediction() {}

	public static void fill(Ground country, Sampler sampler) {
		boolean missing = false;
		for (byte kind : country.kind) {
			if (kind == Route.UNSEEN) {
				missing = true;
				break;
			}
		}
		if (!missing) return;
		if (country.scale >= PREVIEW_SCALE) {
			predict(country, sampler);
			return;
		}
		// Include a halo so interpolation never clamps at a fine map's edge.
		int firstX = Math.floorDiv(country.fromX + country.scale / 2 - PREVIEW_SCALE / 2, PREVIEW_SCALE) * PREVIEW_SCALE + PREVIEW_SCALE / 2 - PREVIEW_SCALE;
		int firstZ = Math.floorDiv(country.fromZ + country.scale / 2 - PREVIEW_SCALE / 2, PREVIEW_SCALE) * PREVIEW_SCALE + PREVIEW_SCALE / 2 - PREVIEW_SCALE;
		int half = (int) Math.ceil((country.side * country.scale + 3.0 * PREVIEW_SCALE) / (2 * PREVIEW_SCALE));
		Ground preview = new Ground(firstX + half * PREVIEW_SCALE, firstZ + half * PREVIEW_SCALE, half * PREVIEW_SCALE, PREVIEW_SCALE);
		predict(preview, sampler);
		IntStream.range(0, country.side).parallel().forEach(z -> {
			for (int x = 0; x < country.side; x++) {
				int cell = x + z * country.side;
				if (country.kind[cell] != Route.UNSEEN) continue;
				int worldX = country.fromX + x * country.scale + country.scale / 2;
				int worldZ = country.fromZ + z * country.scale + country.scale / 2;
				int source = preview.at(worldX, worldZ);
				// Refine coastlines, surface/biome boundaries and unavailable previews at their original resolution.
				if (!homogeneous(preview, worldX, worldZ)) {
					sampler.at(country, cell, worldX, worldZ);
					continue;
				}
				country.height[cell] = preview.level(worldX, worldZ);
				country.kind[cell] = preview.kind[source];
				country.surface[cell] = preview.surface[source];
			}
		});
	}

	private static void predict(Ground country, Sampler sampler) {
		IntStream.range(0, country.side).parallel().forEach(z -> {
			for (int x = 0; x < country.side; x++) {
				int cell = x + z * country.side;
				if (country.kind[cell] == Route.UNSEEN) sampler.at(country, cell,
						country.fromX + x * country.scale + country.scale / 2, country.fromZ + z * country.scale + country.scale / 2);
			}
		});
	}

	private static boolean homogeneous(Ground country, int x, int z) {
		int cx = Math.floorDiv(x - country.fromX - country.scale / 2, country.scale);
		int cz = Math.floorDiv(z - country.fromZ - country.scale / 2, country.scale);
		int cell = cx + cz * country.side, east = cell + 1, south = cell + country.side, southeast = south + 1;
		return country.kind[cell] != Route.UNSEEN && country.kind[cell] == country.kind[east]
				&& country.kind[cell] == country.kind[south] && country.kind[cell] == country.kind[southeast]
				&& country.surface[cell] == country.surface[east] && country.surface[cell] == country.surface[south]
				&& country.surface[cell] == country.surface[southeast];
	}
}
