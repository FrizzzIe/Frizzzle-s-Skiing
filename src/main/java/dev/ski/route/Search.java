package dev.ski.route;

import java.util.concurrent.CompletableFuture;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.route.RouteFinder;
import dev.ski.core.route.RouteGuidance;
import dev.ski.terrain.WorldGround;
import org.jetbrains.annotations.Nullable;

import net.minecraft.Util;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * The finding of a way down through the country near a skier, a little at a time, for a game that is being
 * played meanwhile. The country has to be looked at from the thread that the world belongs to, and is, for
 * a few thousandths of a second at a time; what is made of it then needs nothing of the world, and is
 * worked out elsewhere.
 */
public final class Search {
	private final Ground country;
	private final double x, y, z, speed;
	@Nullable
	private final Route plan;
	private final Wish wish;
	@Nullable
	private final RouteGuidance guidance;
	@Nullable
	private CompletableFuture<Route> found;

	/**
	 * @param reach how far around the place to look, which is no further than {@link Route#REACH}
	 * @param plan  the way that was planned from hereabouts, to be joined where it leaves what is looked at, or null
	 */
	public Search(double x, double y, double z, double speed, int reach, @Nullable Route plan, Wish wish) {
		this(x, y, z, speed, reach, plan, wish, null);
	}

	/**
	 * @param guidance optional corridor stickiness, rejoin target, and heading continuity hints
	 */
	public Search(double x, double y, double z, double speed, int reach, @Nullable Route plan, Wish wish, @Nullable RouteGuidance guidance) {
		this.country = new Ground(Mth.floor(x), Mth.floor(z), Math.min(reach, Route.REACH), 1);
		this.x = x;
		this.y = y;
		this.z = z;
		this.speed = speed;
		this.plan = plan;
		this.wish = wish;
		this.guidance = guidance;
	}

	/**
	 * Goes on with it, looking at the country for no longer than this many nanoseconds, or than it may be
	 * behind an open {@linkplain Planner#hurried map}, and says whether it is done.
	 */
	public boolean look(Level level, long nanos) {
		if (found == null) {
			if (!WorldGround.survey(country, level, System.nanoTime() + Planner.slice(Math.min(nanos, 1_000_000_000L)))) {
				return false;
			}
			found = CompletableFuture.supplyAsync(() -> RouteFinder.find(country, x, y, z, speed, plan, wish, guidance), Util.backgroundExecutor());
		}
		return found.isDone();
	}

	/** The way, once it is done, or null if there is none worth the name. */
	@Nullable
	public Route route() {
		return found != null && found.isDone() && !found.isCompletedExceptionally() ? found.join() : null;
	}
}
