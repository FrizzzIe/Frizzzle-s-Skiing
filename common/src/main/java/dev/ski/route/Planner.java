package dev.ski.route;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.route.RouteFinder;
import dev.ski.terrain.Guesses;
import dev.ski.terrain.WorldGround;

import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;

/**
 * Ways planned in a world: the country looked at from the thread that the world belongs to, a little at a
 * time, and what is guessed of it and the way through it worked out elsewhere.
 */
public final class Planner {
	/** For how long at a time, in nanoseconds, a server looks at the country for a plan. */
	private static final long SLICE = 3_000_000;
	/**
	 * Whether whoever plays here has the map open to look over, and would sooner have it drawn than have the
	 * game run smoothly behind it: the country is looked at then for {@link #HURRIED} at a time, however little
	 * was asked for. It is the game that is played here that says so, to itself and to a server that it runs;
	 * one that runs for others is never told, and keeps to what it was asked.
	 */
	public static volatile boolean hurried;
	/**
	 * For how long at a time, in nanoseconds, the country is looked at behind an open map: most of a tick,
	 * and not all of one, or ticks would fall behind each other and the map itself could not be closed.
	 */
	private static final long HURRIED = 30_000_000;

	private Planner() {
	}

	/**
	 * Plans a way down from a place for as far as is asked, for a skier who is there going at some speed: to
	 * be called by the server, from the thread that the world belongs to. What of the country is there is
	 * looked at from that thread, a little at a time; the rest of it is guessed at, and the way found, elsewhere.
	 *
	 * @param reach how far around the place the way may go, if it is not to go anywhere in particular
	 * @param later runs what it is given on the thread that the world belongs to, some time after this
	 * @return what will be the way, or null if there is none worth the name
	 */
	public static CompletableFuture<Route> plan(ServerLevel level, double x, double y, double z, double speed, int reach, Wish wish, Executor later) {
		Ground country = wish.there() ? Ground.between(x, z, wish.x(), wish.z()) : Ground.far(x, z, reach);
		return made(level, country, later).thenApplyAsync(made -> RouteFinder.find(made, x, y, z, speed, null, wish), Util.backgroundExecutor()).exceptionally(thrown -> {
			Ski.LOGGER.error("No way could be planned", thrown);
			return null;
		});
	}

	/** For how long, in nanoseconds, the country is looked at when it is asked to be for this long. */
	public static long slice(long nanos) {
		return hurried ? Math.max(nanos, HURRIED) : nanos;
	}

	/**
	 * Makes out a country as a server can: what of it is there is looked at from the thread that the world
	 * belongs to, which this is to be called from, a little at a time; and the rest of it is guessed at elsewhere.
	 *
	 * @param later runs what it is given on the thread that the world belongs to, some time after this
	 * @return what will be the country, when all that can be told of it has been
	 */
	static CompletableFuture<Ground> made(ServerLevel level, Ground country, Executor later) {
		Guess guess = Guesses.of(level);
		CompletableFuture<Ground> made = new CompletableFuture<>();
		new Runnable() {
			@Override
			public void run() {
				if (!WorldGround.survey(country, level, System.nanoTime() + slice(SLICE))) {
					later.execute(this);
					return;
				}
				CompletableFuture.runAsync(() -> {
					if (guess != null) {
						country.guess(guess);
					}
				}, Util.backgroundExecutor()).whenComplete((nothing, thrown) -> {
					if (thrown != null) {
						made.completeExceptionally(thrown);
					} else {
						made.complete(country);
					}
				});
			}
		}.run();
		return made;
	}
}
