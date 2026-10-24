package dev.ski.map;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.probe.MapBenchmark;
import dev.ski.route.AlpinePrediction;
import dev.ski.route.Route;
import dev.ski.route.TellusPrediction;
import dev.ski.terrain.TerrainSource;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Samples loaded chunks only, on their owning thread, in resumable slices: short ones, unless the map is {@linkplain Route#hurried open}. */
public final class MapSurvey {
	private final Route.Ground country;
	private final int[] order;
	private int published;

	public MapSurvey(MapAskPayload asked) {
		country = new Route.Ground(asked.x(), asked.z(), asked.half() * asked.scale(), asked.scale());
		order = chunkOrder(country, asked.x() >> 4, asked.z() >> 4);
	}

	public boolean look(Level level, long nanos) {
		return country.survey(level, System.nanoTime() + Route.slice(Math.max(0, Math.min(nanos, 2_000_000L))), order);
	}

	static int[] chunkOrder(Route.Ground country, int centreX, int centreZ) {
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
	public MapPayload map() {
		return MapPayload.of(country);
	}

	/** Imports existing LODs for missing or predicted atlas cells, entirely on a worker. */
	public static MapPayload cached(MapAskPayload asked, TerrainSource source, boolean[] existing,
			java.util.function.BooleanSupplier cancelled) {
		MapSurvey survey = new MapSurvey(asked);
		boolean[] observed = new boolean[survey.country.kind.length];
		for (int cell = 0; cell < observed.length; cell++) {
			if (existing[cell]) survey.country.kind[cell] = Route.OPEN;
		}
		boolean[] cached = survey.country.cached(source, cancelled);
		// Return only newly read LODs. Existing observations must never be copied with an artificial height.
		for (int cell = 0; cell < observed.length; cell++) if (!cached[cell]) survey.country.kind[cell] = Route.UNSEEN;
		return MapPayload.of(survey.country, observed, cached);
	}

	/** World-thread snapshots of newly completed chunks, ready to merge and display before the full scan ends. */
	public List<MapPayload> drain() {
		List<MapPayload> maps = new ArrayList<>();
		int across = ((country.fromX + country.side * country.scale - 1) >> 4) - (country.fromX >> 4) + 1;
		for (; published < country.surveyedChunks(); published++) {
			int chunk = order == null ? published : order[published];
			MapPayload map = MapPayload.ofChunk(country, (country.fromX >> 4) + chunk % across,
					(country.fromZ >> 4) + chunk / across);
			if (map != null) maps.add(map);
		}
		return maps;
	}

	public static CompletableFuture<MapPayload> make(ServerLevel level, MapAskPayload asked, Executor later) {
		return make(level, asked, later, ignored -> {}, () -> false);
	}

	public static CompletableFuture<MapPayload> make(ServerLevel level, MapAskPayload asked, Executor later,
			Consumer<MapPayload> publish, BooleanSupplier cancelled) {
		MapSurvey survey = new MapSurvey(asked);
		Route.Guess guess = Route.Guess.of(level);
		CompletableFuture<MapPayload> result = new CompletableFuture<>();
		new Runnable() {
			@Override
			public void run() {
				try {
					if (cancelled.getAsBoolean()) { result.cancel(false); return; }
					boolean done = survey.look(level, 1_500_000L);
					for (MapPayload patch : survey.drain()) publish.accept(patch);
					if (!done) {
						later.execute(this);
						return;
					}
					if (guess instanceof TellusPrediction || guess instanceof AlpinePrediction) {
						MapStream.predict(survey.country, guess, Util.backgroundExecutor(), later, publish, cancelled)
								.whenComplete((map, failure) -> {
									if (failure != null) result.completeExceptionally(failure);
									else result.complete(map);
								});
						return;
					}
					CompletableFuture.supplyAsync(() -> {
						boolean[] observed = new boolean[survey.country.kind.length];
						for (int cell = 0; cell < observed.length; cell++) {
							observed[cell] = survey.country.kind[cell] != Route.UNSEEN;
						}
						if (guess != null) {
							if (Boolean.getBoolean("ski.map.benchmark")) MapBenchmark.compare(survey.country, guess);
							guess.map(survey.country);
						}
						return MapPayload.of(survey.country, observed);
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
