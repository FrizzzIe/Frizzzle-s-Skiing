package dev.ski.route;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import dev.ski.core.route.Route.Wish;
import dev.ski.core.route.RouteFinder;
import dev.ski.core.route.RouteGuidance;
import dev.ski.core.terrain.TerrainSource;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.terrain.WorldGround;
import org.jetbrains.annotations.Nullable;

import net.minecraft.Util;
import net.minecraft.world.level.Level;

/** A coarse client plan: live observations, saved LOD columns, then server terrain for remaining cells. */
public final class RemoteSearch {
	private final Ground country;
	private final double x, y, z, speed;
	private final Wish wish;
	@Nullable
	private final RouteGuidance guidance;
	private final TerrainSource source;
	private final AtomicBoolean cancelled = new AtomicBoolean();
	private CompletableFuture<?> sampled;
	private CompletableFuture<Route> found;
	private MapPayload fallback;
	private boolean[] saved;
	private boolean missing;
	private boolean closed;

	public RemoteSearch(double x, double y, double z, double speed, int reach, Wish wish, TerrainSource source) {
		this(x, y, z, speed, reach, wish, source, null);
	}

	public RemoteSearch(double x, double y, double z, double speed, int reach, Wish wish, TerrainSource source, @Nullable RouteGuidance guidance) {
		this.country = wish.there() ? Ground.between(x, z, wish.x(), wish.z()) : Ground.far(x, z, reach);
		this.x = x; this.y = y; this.z = z; this.speed = speed; this.wish = wish; this.source = source; this.guidance = guidance;
	}

	public MapAskPayload area() {
		return new MapAskPayload(country.fromX + country.side / 2 * country.scale + country.scale / 2,
				country.fromZ + country.side / 2 * country.scale + country.scale / 2, country.scale, country.side / 2);
	}

	public void fallback(MapPayload map) { if (area().matches(map)) fallback = map; }

	/** Waiting only affects the fallback; disk reading and live sampling proceed meanwhile. */
	public boolean look(Level level, long nanos, boolean waiting) {
		if (sampled == null) {
			if (!WorldGround.survey(country, level, System.nanoTime() + Planner.slice(Math.min(nanos, 1_500_000L)))) return false;
			sampled = CompletableFuture.runAsync(() -> {
				try (source) {
					saved = country.cached(source, cancelled::get);
					for (byte kind : country.kind) if (kind == Route.UNSEEN) { missing = true; break; }
				}
			}, Util.backgroundExecutor());
		}
		if (found == null && sampled.isDone() && (!waiting || !missing || fallback != null)) {
			MapPayload extra = fallback;
			found = sampled.handleAsync((ignored, failure) -> {
				if (cancelled.get()) return null;
				if (failure != null) Ski.LOGGER.warn("Saved route terrain could not be read", failure);
				if (extra != null) fill(country, extra, saved);
				return RouteFinder.find(country, x, y, z, speed, null, wish, guidance);
			}, Util.backgroundExecutor());
		}
		return found != null && found.isDone();
	}

	public Route route() { return found != null && found.isDone() && !found.isCompletedExceptionally() ? found.join() : null; }

	public void cancel() {
		cancelled.set(true);
		if (sampled == null && !closed) { source.close(); closed = true; }
	}

	/** Only missing columns use the server snapshot; saved and live terrain keep their precision. */
	static void fill(Ground country, MapPayload map, @Nullable boolean[] cached) {
		if (map.fromX() != country.fromX || map.fromZ() != country.fromZ || map.scale() != country.scale || map.side() != country.side) return;
		for (int cell = 0; cell < country.kind.length; cell++) {
			if (!map.seen(cell) || country.kind[cell] != Route.UNSEEN && !(cached != null && cached[cell] && map.observed(cell))) continue;
			country.height[cell] = map.height(cell);
			country.kind[cell] = map.kind(cell);
			country.surface[cell] = (byte) map.surface(cell).ordinal();
		}
	}
}
