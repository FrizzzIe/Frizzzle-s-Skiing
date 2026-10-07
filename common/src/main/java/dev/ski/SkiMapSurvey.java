package dev.ski;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Samples loaded chunks only, on their owning thread, in short resumable slices. */
public final class SkiMapSurvey {
	private final SkiRoute.Ground country;

	public SkiMapSurvey(SkiMapAskPayload asked) {
		country = new SkiRoute.Ground(asked.x(), asked.z(), asked.half() * asked.scale(), asked.scale());
	}

	public boolean look(Level level, long nanos) {
		return country.survey(level, System.nanoTime() + Math.max(0, Math.min(nanos, 2_000_000L)));
	}

	/** After look has finished, this conversion may run on a worker. */
	public SkiMapPayload map() {
		return SkiMapPayload.of(country);
	}

	static CompletableFuture<SkiMapPayload> make(ServerLevel level, SkiMapAskPayload asked, Executor later) {
		SkiMapSurvey survey = new SkiMapSurvey(asked);
		SkiRoute.Guess guess = SkiRoute.Guess.of(level);
		CompletableFuture<SkiMapPayload> result = new CompletableFuture<>();
		new Runnable() {
			@Override
			public void run() {
				try {
					if (!survey.look(level, 1_500_000L)) {
						later.execute(this);
						return;
					}
					CompletableFuture.supplyAsync(() -> {
						boolean[] observed = new boolean[survey.country.kind.length];
						for (int cell = 0; cell < observed.length; cell++) {
							observed[cell] = survey.country.kind[cell] != SkiRoute.UNSEEN;
						}
						if (guess != null) survey.country.guess(guess);
						return SkiMapPayload.of(survey.country, observed);
					}, Util.backgroundExecutor()).whenComplete((map, failure) -> {
						if (failure != null) result.completeExceptionally(failure);
						else result.complete(map);
					});
				} catch (RuntimeException failure) {
					result.completeExceptionally(failure);
				}
			}
		}.run();
		return result;
	}
}
