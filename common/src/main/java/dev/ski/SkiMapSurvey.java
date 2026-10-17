package dev.ski;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Samples loaded chunks only, on their owning thread, in resumable slices: short ones, unless the map is {@linkplain SkiRoute#hurried open}. */
public final class SkiMapSurvey {
	private final SkiRoute.Ground country;
	private final int[] order;
	private int published;

	public SkiMapSurvey(SkiMapAskPayload asked) {
		country = new SkiRoute.Ground(asked.x(), asked.z(), asked.half() * asked.scale(), asked.scale());
		order = chunkOrder(country, asked.x() >> 4, asked.z() >> 4);
	}

	public boolean look(Level level, long nanos) {
		return country.survey(level, System.nanoTime() + SkiRoute.slice(Math.max(0, Math.min(nanos, 2_000_000L))), order);
	}

	static int[] chunkOrder(SkiRoute.Ground country, int centreX, int centreZ) {
		// Fine maps cover only a few thousand chunks. Avoid building/sorting an enormous list for wide maps.
		if (country.scale > 2) return null;
		int firstX = country.fromX >> 4, firstZ = country.fromZ >> 4;
		int across = ((country.fromX + country.side * country.scale - 1) >> 4) - firstX + 1;
		int down = ((country.fromZ + country.side * country.scale - 1) >> 4) - firstZ + 1;
		return IntStream.range(0, across * down).boxed().sorted(Comparator.comparingInt(chunk ->
				Math.max(Math.abs(firstX + chunk % across - centreX), Math.abs(firstZ + chunk / across - centreZ))))
				.mapToInt(Integer::intValue).toArray();
	}

	/** After look has finished, this conversion may run on a worker. */
	public SkiMapPayload map() {
		return SkiMapPayload.of(country);
	}

	/** Imports existing LODs for missing or predicted atlas cells, entirely on a worker. */
	public static SkiMapPayload cached(SkiMapAskPayload asked, SkiTerrainSource source, boolean[] existing,
			java.util.function.BooleanSupplier cancelled) {
		SkiMapSurvey survey = new SkiMapSurvey(asked);
		boolean[] observed = new boolean[survey.country.kind.length];
		for (int cell = 0; cell < observed.length; cell++) {
			if (existing[cell]) survey.country.kind[cell] = SkiRoute.OPEN;
		}
		boolean[] cached = survey.country.cached(source, cancelled);
		// Return only newly read LODs. Existing observations must never be copied with an artificial height.
		for (int cell = 0; cell < observed.length; cell++) if (!cached[cell]) survey.country.kind[cell] = SkiRoute.UNSEEN;
		return SkiMapPayload.of(survey.country, observed, cached);
	}

	/** World-thread snapshots of newly completed chunks, ready to merge and display before the full scan ends. */
	public List<SkiMapPayload> drain() {
		List<SkiMapPayload> maps = new ArrayList<>();
		int across = ((country.fromX + country.side * country.scale - 1) >> 4) - (country.fromX >> 4) + 1;
		for (; published < country.surveyedChunks(); published++) {
			int chunk = order == null ? published : order[published];
			SkiMapPayload map = SkiMapPayload.ofChunk(country, (country.fromX >> 4) + chunk % across,
					(country.fromZ >> 4) + chunk / across);
			if (map != null) maps.add(map);
		}
		return maps;
	}

	static CompletableFuture<SkiMapPayload> make(ServerLevel level, SkiMapAskPayload asked, Executor later) {
		return make(level, asked, later, ignored -> {}, () -> false);
	}

	static CompletableFuture<SkiMapPayload> make(ServerLevel level, SkiMapAskPayload asked, Executor later,
			Consumer<SkiMapPayload> publish, BooleanSupplier cancelled) {
		SkiMapSurvey survey = new SkiMapSurvey(asked);
		SkiRoute.Guess guess = SkiRoute.Guess.of(level);
		CompletableFuture<SkiMapPayload> result = new CompletableFuture<>();
		new Runnable() {
			@Override
			public void run() {
				try {
					if (cancelled.getAsBoolean()) { result.cancel(false); return; }
					boolean done = survey.look(level, 1_500_000L);
					for (SkiMapPayload patch : survey.drain()) publish.accept(patch);
					if (!done) {
						later.execute(this);
						return;
					}
					if (guess instanceof SkiTellusPrediction || guess instanceof SkiAlpinePrediction) {
						SkiMapStream.predict(survey.country, guess, Util.backgroundExecutor(), later, publish, cancelled)
								.whenComplete((map, failure) -> {
									if (failure != null) result.completeExceptionally(failure);
									else result.complete(map);
								});
						return;
					}
					CompletableFuture.supplyAsync(() -> {
						boolean[] observed = new boolean[survey.country.kind.length];
						for (int cell = 0; cell < observed.length; cell++) {
							observed[cell] = survey.country.kind[cell] != SkiRoute.UNSEEN;
						}
						if (guess != null) {
							if (Boolean.getBoolean("ski.map.benchmark")) SkiMapBenchmark.compare(survey.country, guess);
							guess.map(survey.country);
						}
						return SkiMapPayload.of(survey.country, observed);
					}, Util.backgroundExecutor()).whenComplete((map, failure) -> {
						if (failure != null) result.completeExceptionally(failure);
						else later.execute(() -> {
							if (cancelled.getAsBoolean()) { result.cancel(false); return; }
							try { publish.accept(map); result.complete(map); }
							catch (RuntimeException thrown) { result.completeExceptionally(thrown); }
						});
					});
				} catch (RuntimeException failure) {
					result.completeExceptionally(failure);
				}
			}
		}.run();
		return result;
	}
}
