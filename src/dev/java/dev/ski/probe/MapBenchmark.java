package dev.ski.probe;

import java.util.Arrays;
import java.util.Locale;
import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;

/** Opt-in development measurement against the previous per-cell prediction, using the same world noise. */
public final class MapBenchmark {
	private MapBenchmark() {}

	public static void compare(Ground observed, Guess guess) {
		long[] before = new long[5], after = new long[5];
		Ground reference = null, preview = null;
		for (int run = -2; run < before.length; run++) {
			reference = copy(observed);
			preview = copy(observed);
			long start = System.nanoTime();
			reference.guess(guess);
			long middle = System.nanoTime();
			guess.map(preview);
			long end = System.nanoTime();
			if (run >= 0) {
				before[run] = middle - start;
				after[run] = end - middle;
			}
		}
		Arrays.sort(before);
		Arrays.sort(after);
		double[] errors = new double[observed.kind.length];
		double sum = 0;
		int count = 0, categories = 0, coverage = 0;
		for (int cell = 0; cell < observed.kind.length; cell++) {
			if (observed.kind[cell] != Route.UNSEEN) {
				if (observed.height[cell] != preview.height[cell] || observed.kind[cell] != preview.kind[cell]
						|| observed.surface[cell] != preview.surface[cell]) throw new IllegalStateException("Map prediction changed observed terrain");
				continue;
			}
			if ((reference.kind[cell] == Route.UNSEEN) != (preview.kind[cell] == Route.UNSEEN)) coverage++;
			if (reference.kind[cell] == Route.UNSEEN || preview.kind[cell] == Route.UNSEEN) continue;
			double error = Math.abs(reference.height[cell] - preview.height[cell]);
			errors[count++] = error;
			sum += error;
			if (reference.kind[cell] != preview.kind[cell] || reference.surface[cell] != preview.surface[cell]) categories++;
		}
		Arrays.sort(errors, 0, count);
		Ski.LOGGER.info(String.format(Locale.ROOT,
				"[probe] map prediction benchmark %dx%d: original %.2f ms, preview %.2f ms, %.2fx; %d compared, height mean %.3f / p95 %.3f / max %.3f blocks; %d category changes, %d coverage changes; observed cells unchanged",
				observed.side, observed.side, before[2] / 1e6, after[2] / 1e6, (double) before[2] / Math.max(1, after[2]), count,
				count == 0 ? 0 : sum / count, count == 0 ? 0 : errors[(count - 1) * 95 / 100], count == 0 ? 0 : errors[count - 1], categories, coverage));
	}

	private static Ground copy(Ground country) {
		int reach = country.side / 2 * country.scale;
		Ground copy = new Ground(country.fromX + reach + country.scale / 2,
				country.fromZ + reach + country.scale / 2, reach, country.scale);
		System.arraycopy(country.height, 0, copy.height, 0, country.height.length);
		System.arraycopy(country.kind, 0, copy.kind, 0, country.kind.length);
		System.arraycopy(country.surface, 0, copy.surface, 0, country.surface.length);
		return copy;
	}
}
