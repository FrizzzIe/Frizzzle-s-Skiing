package dev.ski.client.map;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.ski.Ski;
import dev.ski.client.ClientNetwork;
import dev.ski.client.compat.LodTerrain;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.guide.RouteGuide;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import dev.ski.core.route.RouteRecommender;
import dev.ski.core.route.RouteRecommender.Recommendation;
import dev.ski.core.terrain.TerrainSource;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.PlanTerrainAskPayload;
import dev.ski.network.PlanTerrainPayload;
import dev.ski.rider.RiderState;
import dev.ski.route.Planner;
import dev.ski.terrain.WorldGround;
import net.minecraft.Util;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * Coordinates automatic multi-direction ski route recommendations on the map screen.
 * Samples terrain once within {@link RouteRecommender#REACH} (2048 blocks) using live chunks,
 * local LODs, the client map cache, and an optional server terrain snapshot, then caches that
 * terrain so switching route modes recomputes immediately.
 */
public final class RouteSuggestions {
	/** Maximum ticks to wait for the server terrain snapshot before computing with local data. */
	private static final int SERVER_TIMEOUT = 240;
	/** Reuse cached terrain while the player stays within this distance of the sample origin. */
	private static final double CACHE_DISTANCE = 24;

	enum State {
		IDLE, LOADING, READY, EMPTY
	}

	private static final class Job {
		final int requestId;
		final Level level;
		final Ground country;
		final MapAskPayload area;
		final double originX, originY, originZ, speed;
		final Route.Mode mode;
		final float gentle;
		final int reach;
		final AtomicBoolean cancelled = new AtomicBoolean();
		@Nullable TerrainSource lodSource;
		boolean lodClosed;
		boolean serverWaiting;
		int waited;
		@Nullable MapPayload serverTerrain;
		@Nullable CompletableFuture<boolean[]> localPrepared;
		@Nullable CompletableFuture<List<Recommendation>> computing;

		Job(int requestId, Level level, Ground country, MapAskPayload area, double originX, double originY, double originZ,
				double speed, Route.Mode mode, float gentle, int reach, @Nullable TerrainSource lodSource, boolean serverWaiting) {
			this.requestId = requestId;
			this.level = level;
			this.country = country;
			this.area = area;
			this.originX = originX;
			this.originY = originY;
			this.originZ = originZ;
			this.speed = speed;
			this.mode = mode;
			this.gentle = gentle;
			this.reach = reach;
			this.lodSource = lodSource;
			this.serverWaiting = serverWaiting;
		}

		void cancel() {
			cancelled.set(true);
			if (localPrepared == null && lodSource != null && !lodClosed) {
				lodSource.close();
				lodClosed = true;
			}
		}
	}

	/** Negative request IDs keep recommendation terrain requests disjoint from RouteGuide's positive IDs. */
	private static int nextRequestId = 0;
	private static State state = State.IDLE;
	private static List<Recommendation> results = List.of();
	@Nullable private static Job activeJob;

	/** Reusable terrain snapshot so switching modes in the map screen recomputes without resampling. */
	@Nullable private static Level cachedLevel;
	@Nullable private static Ground cachedGround;
	private static double cachedX, cachedY, cachedZ;
	private static int cachedReach;
	@Nullable private static Route.Mode resultsMode;
	private static float resultsGentle;
	private static int resultsReach = RouteRecommender.REACH;

	private RouteSuggestions() {
	}

	static State state() {
		return state;
	}

	static List<Recommendation> results() {
		return results;
	}

	static boolean active() {
		return state != State.IDLE;
	}

	/** Starts or refreshes route recommendations around the player, obeying current mode, steepness and reach settings. */
	static void request(Player player, boolean forceResample) {
		Level level = player.level();
		Route.Mode mode = ClientConfig.routeMode;
		float gentle = ClientConfig.gentle;
		int reach = ClientConfig.recommendReach;
		RiderState rider = RiderState.of(player);
		double speed = rider.skiing ? rider.speed : 0;

		if (activeJob != null) {
			activeJob.cancel();
			activeJob = null;
		}

		boolean canReuse = !forceResample && cachedGround != null && cachedLevel == level && cachedReach == reach
				&& Math.hypot(player.getX() - cachedX, player.getZ() - cachedZ) <= CACHE_DISTANCE;

		state = State.LOADING;
		results = List.of();
		resultsMode = mode;
		resultsGentle = gentle;
		resultsReach = reach;

		if (canReuse) {
			Ground reuse = cachedGround;
			double ox = cachedX, oy = cachedY, oz = cachedZ;
			int reqId = --nextRequestId;
			if (reqId >= 0) reqId = nextRequestId = -1;
			Job job = new Job(reqId, level, reuse, areaOf(reuse), ox, oy, oz, speed, mode, gentle, reach, null, false);
			job.localPrepared = CompletableFuture.completedFuture(null);
			Route.Wish wish = Route.Wish.down(gentle).withMode(mode);
			job.computing = CompletableFuture.supplyAsync(() -> {
				if (job.cancelled.get()) return List.of();
				return RouteRecommender.recommend(reuse, ox, oy, oz, speed, wish, RouteRecommender.MAX_ROUTES, reach);
			}, Util.backgroundExecutor());
			activeJob = job;
			return;
		}

		Ground country = Ground.area(player.getX(), player.getZ(), reach, RouteRecommender.REACH_MOST);
		MapAskPayload area = areaOf(country);
		int reqId = --nextRequestId;
		if (reqId >= 0) reqId = nextRequestId = -1;
		boolean serverWaiting = ClientNetwork.send(new PlanTerrainAskPayload(reqId, area));
		TerrainSource lod = LodTerrain.open(level);
		activeJob = new Job(reqId, level, country, area, player.getX(), player.getY(), player.getZ(),
				speed, mode, gentle, reach, lod, serverWaiting);
	}

	/** Called when the player switches route mode or search reach while recommendations are visible or loading. */
	static void onSettingsChanged(Player player) {
		if (state == State.IDLE) {
			return;
		}
		if (resultsMode == ClientConfig.routeMode && resultsGentle == ClientConfig.gentle && resultsReach == ClientConfig.recommendReach) {
			return;
		}
		request(player, false);
	}

	/** Receives a server terrain snapshot if it belongs to the active recommendation job. */
	public static void terrain(PlanTerrainPayload payload) {
		Job job = activeJob;
		if (job != null && payload.request() == job.requestId && job.area.matches(payload.map())) {
			job.serverTerrain = payload.map();
			job.serverWaiting = false;
		}
	}

	/** Advances terrain sampling, waits for optional server completion, and collects computed recommendations. */
	static void tick(Player player) {
		if (cachedLevel != null && cachedLevel != player.level()) {
			clearAll();
			return;
		}
		if (activeJob == null && (state == State.READY || state == State.EMPTY)
				&& Math.hypot(player.getX() - cachedX, player.getZ() - cachedZ) > 96) {
			hide();
			return;
		}
		Job job = activeJob;
		if (job == null) {
			return;
		}
		if (job.level != player.level()) {
			clearAll();
			return;
		}
		if (job.localPrepared == null) {
			if (!WorldGround.survey(job.country, player.level(), System.nanoTime() + Planner.slice(2_000_000L))) {
				return;
			}
			CompletableFuture<@Nullable MapPayload> atlasFuture = MapHud.snapshot(job.area);
			TerrainSource source = job.lodSource;
			job.lodClosed = true;
			job.localPrepared = atlasFuture.thenApplyAsync(atlasMap -> {
				boolean[] cachedFlags = null;
				if (source != null) {
					try (source) {
						cachedFlags = job.country.cached(source, job.cancelled::get);
					} catch (RuntimeException failure) {
						Ski.LOGGER.warn("Saved LOD terrain could not be read for recommendations", failure);
					}
				}
				if (atlasMap != null) {
					fillMissing(job.country, atlasMap, cachedFlags);
				}
				return cachedFlags;
			}, Util.backgroundExecutor());
		}

		if (job.serverWaiting && ++job.waited > SERVER_TIMEOUT) {
			job.serverWaiting = false;
		}

		if (job.computing == null && job.localPrepared.isDone()) {
			if (job.serverWaiting && job.serverTerrain == null) {
				// Still waiting for server snapshot to fill distant / uncached cells.
				boolean anyUnseen = hasUnseen(job.country);
				if (anyUnseen) {
					return;
				}
				job.serverWaiting = false;
			}
			MapPayload serverMap = job.serverTerrain;
			Route.Wish wish = Route.Wish.down(job.gentle).withMode(job.mode);
			job.computing = job.localPrepared.handleAsync((cachedFlags, failure) -> {
				if (job.cancelled.get()) return List.of();
				if (failure != null) Ski.LOGGER.warn("Local recommendation terrain step failed", failure);
				if (serverMap != null) {
					fillFromServer(job.country, serverMap, cachedFlags);
				}
				return RouteRecommender.recommend(job.country, job.originX, job.originY, job.originZ, job.speed, wish, RouteRecommender.MAX_ROUTES, job.reach);
			}, Util.backgroundExecutor());
		}

		if (job.computing != null && job.computing.isDone()) {
			activeJob = null;
			if (job.cancelled.get()) {
				return;
			}
			List<Recommendation> found;
			try {
				found = job.computing.join();
			} catch (RuntimeException failure) {
				Ski.LOGGER.warn("Ski route recommendation failed", failure);
				found = List.of();
			}
			cachedLevel = job.level;
			cachedGround = job.country;
			cachedX = job.originX;
			cachedY = job.originY;
			cachedZ = job.originZ;
			cachedReach = job.reach;
			results = found;
			state = found.isEmpty() ? State.EMPTY : State.READY;
		}
	}

	/** Accepts one recommended route into RouteGuide and immediately hides all other suggestions. */
	static boolean accept(Player player, int index) {
		if (index < 0 || index >= results.size()) {
			return false;
		}
		Route chosen = results.get(index).route();
		RouteGuide.follow(player, chosen);
		hide();
		return true;
	}

	/** Hides current recommendations while keeping the sampled terrain cache warm for nearby re-requests. */
	static void hide() {
		if (activeJob != null) {
			activeJob.cancel();
			activeJob = null;
		}
		results = List.of();
		state = State.IDLE;
	}

	/** Clears both visible recommendations and cached terrain on disconnect or dimension change. */
	static void clearAll() {
		hide();
		cachedLevel = null;
		cachedGround = null;
		cachedReach = 0;
		resultsMode = null;
	}

	private static MapAskPayload areaOf(Ground country) {
		return new MapAskPayload(
				country.fromX + country.side / 2 * country.scale + country.scale / 2,
				country.fromZ + country.side / 2 * country.scale + country.scale / 2,
				country.scale,
				country.side / 2);
	}

	private static boolean hasUnseen(Ground country) {
		for (byte k : country.kind) {
			if (k == Route.UNSEEN) return true;
		}
		return false;
	}

	private static void fillMissing(Ground country, MapPayload map, @Nullable boolean[] cachedFlags) {
		if (map.fromX() != country.fromX || map.fromZ() != country.fromZ || map.scale() != country.scale || map.side() != country.side) {
			return;
		}
		for (int cell = 0; cell < country.kind.length; cell++) {
			if (!map.seen(cell) || country.kind[cell] != Route.UNSEEN) {
				continue;
			}
			country.height[cell] = map.height(cell);
			country.kind[cell] = map.kind(cell);
			country.surface[cell] = (byte) map.surface(cell).ordinal();
			if (cachedFlags != null) {
				cachedFlags[cell] = !map.observed(cell);
			}
		}
	}

	/** Server observations upgrade cached/predicted cells; live local chunks and precise LODs stay intact. */
	private static void fillFromServer(Ground country, MapPayload map, @Nullable boolean[] cachedFlags) {
		if (map.fromX() != country.fromX || map.fromZ() != country.fromZ || map.scale() != country.scale || map.side() != country.side) {
			return;
		}
		for (int cell = 0; cell < country.kind.length; cell++) {
			if (!map.seen(cell)) {
				continue;
			}
			boolean upgradeable = country.kind[cell] == Route.UNSEEN || (cachedFlags != null && cachedFlags[cell] && map.observed(cell));
			if (!upgradeable) {
				continue;
			}
			country.height[cell] = map.height(cell);
			country.kind[cell] = map.kind(cell);
			country.surface[cell] = (byte) map.surface(cell).ordinal();
		}
	}
}
