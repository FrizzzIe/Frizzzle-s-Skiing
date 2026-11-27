package dev.ski.map;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.probe.Probes;
import dev.ski.core.terrain.TerrainSource;
import dev.ski.route.Planner;
import dev.ski.terrain.Guesses;
import dev.ski.terrain.WorldGround;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/** Samples loaded chunks only, on their owning thread, in resumable slices: short ones, unless the map is {@linkplain Planner#hurried open}. */
public final class MapSurvey {
	private final Ground country;
	private final int[] order;
	private int published;

	public MapSurvey(MapAskPayload asked) {
		country = new Ground(asked.x(), asked.z(), asked.half() * asked.scale(), asked.scale());
		order = chunkOrder(country, asked.x() >> 4, asked.z() >> 4);
	}

	public boolean look(Level level, long nanos) {
		return WorldGround.survey(country, level, System.nanoTime() + Planner.slice(Math.max(0, Math.min(nanos, 2_000_000L))), order);
	}

	static int[] chunkOrder(Ground country, int centreX, int centreZ) {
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
		if (WorldGround.byCell(country)) {
			for (; published < country.surveyed; published++) {
				int x = country.fromX + published % country.side * country.scale + country.scale / 2;
				int z = country.fromZ + published / country.side * country.scale + country.scale / 2;
				// Only the cells of loaded chunks have been seen; the rest are skipped without a payload.
				if (country.kind[published] == Route.UNSEEN) continue;
				MapPayload map = MapPayload.ofChunk(country, x >> 4, z >> 4);
				if (map != null) maps.add(map);
			}
			return maps;
		}
		for (; published < country.surveyed; published++) {
			int chunk = order == null ? published : order[published];
			MapPayload map = MapPayload.ofChunk(country, (country.fromX >> 4) + chunk % across,
					(country.fromZ >> 4) + chunk / across);
			if (map != null) maps.add(map);
		}
		return maps;
	}

	public static CompletableFuture<MapPayload> make(ServerLevel level, MapAskPayload asked, Executor later, int aroundX, int aroundZ) {
		return make(level, asked, later, ignored -> {}, () -> false, aroundX, aroundZ);
	}

	public static CompletableFuture<MapPayload> make(ServerLevel level, MapAskPayload asked, Executor later,
			Consumer<MapPayload> publish, BooleanSupplier cancelled, int aroundX, int aroundZ) {
		return make(level, asked, null, later, publish, cancelled, aroundX, aroundZ);
	}

	/** Guesses are kept to their reach of the player who asked, at {@code aroundX}, {@code aroundZ}, not of the map's middle. */
	public static CompletableFuture<MapPayload> make(ServerLevel level, MapAskPayload asked, @Nullable byte[] missingMask,
			Executor later, Consumer<MapPayload> publish, BooleanSupplier cancelled, int aroundX, int aroundZ) {
		MapSurvey survey = new MapSurvey(asked);
		Guess near = Guesses.of(level), guess = near == null ? null : near.around(aroundX, aroundZ);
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
					if (guess != null && guess.exact()) {
						MapStream.stream(survey.country, guess, missingMask, later, publish, cancelled)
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
							Probes.get().guessed(survey.country, guess);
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
