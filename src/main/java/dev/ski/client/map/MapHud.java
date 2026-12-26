package dev.ski.client.map;

import dev.ski.client.ClientNetwork;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.ski.core.route.Route;
import dev.ski.map.MapStream;
import dev.ski.route.Planner;
import org.jetbrains.annotations.Nullable;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;

import dev.ski.Ski;
import dev.ski.client.RiderClient;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.guide.RouteGuide;
import dev.ski.client.compat.LodTerrain;
import dev.ski.map.MapSurvey;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPartPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.MapStreamAskPayload;
import dev.ski.rider.RiderState;
import net.minecraft.client.KeyMapping;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.joml.Matrix4f;

/**
 * The map that a skier has of the country: a small one of what is around them in the corner of the screen,
 * and one to look over and pick out a place to go to on, for which see {@link MapScreen}. It shows what a
 * way is found by, how high the ground is and what is on it, and is made by the server, which has more of the
 * country than is near the player and can tell what the rest will be; or, where there is no server that
 * would, out of what the client has before it.
 */
public final class MapHud {
	/** Opens the map. */
	public static final KeyMapping MAP = new KeyMapping("key.ski.map", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, RiderClient.KEYS);

	/** The diameter of the circular small map on the screen, how far it is from the edges, how far down it is put to be out of the way of what else is in that corner, and how much of the screen there is to a block on it. */
	private static final int SMALL = 96, MARGIN = 9, BELOW = 52;
	private static final double SMALL_ZOOM = 0.5;
	private static final int CIRCLE_SEGMENTS = 64;
	/**
	 * What a skier has kept of the speed of the way down is shown as a bar that fills, centred under the small
	 * map or in its place if there is none: how wide and high it is, its colour, and the least of it that is shown.
	 */
	private static final int KEPT_UNDER = 6, KEPT_HIGH = 4, KEPT_WIDTH = SMALL - 16, KEPT = 0xFF8FD4FF, KEPT_CHARGE = 0xFFC8F2FF, KEPT_CARRY = 0xFFFFE5A0, KEPT_GLINT = 0xFFFFFFFF, KEPT_TRACK = 0xFF1A2128;
	private static final float KEPT_LEAST = 0.01F;
	/** The cells that the small map is made in, in blocks, and how many of them there are from its middle to its side. */
	private static final int NEAR_SCALE = 2, NEAR_HALF = 96;
	/** Another is had when the player has gone this far from the middle of it, in blocks; and after this many ticks, or this many where it is only of what the client had before it. */
	private static final int MOVED = 80, STALE = 1200, STALE_SEEN = 100;
	/** How many ticks there are at the least from asking for a map to asking for another, and after how many one that has not come is given up. */
	private static final int AGAIN = 10, GIVEN_UP = 100;
	/** A cold Tellus data tile can need network I/O; progress renews this inactivity timeout. */
	private static final int STREAM_GIVEN_UP = 1200;
	/** Minimum interval between progressive raster redraws while server patches arrive in bursts. */
	private static final long STREAM_REDRAW_INTERVAL_NS = 120_000_000L;

	private static final int UNSEEN = MapRaster.UNSEEN;
	/** The colours of UI frames, what is behind the map, and what goes around routes and markers on it. */
	static final int FRAME = 0xC0101418, BEHIND = 0xFF000000 | UNSEEN, AROUND = 0xCC0C121B, AROUND_LIGHT = 0xECF0F7FF;
	private static final int BEZEL = 0xEC131922, BEZEL_OUTER = 0x00131922, BEZEL_RIM = 0x90CFE4FA;
	private static final int SHADOW_INNER = 0x56070B11, SHADOW_OUTER = 0x00070B11;
	private static final int VIGNETTE_INNER = 0x000A0F16, VIGNETTE_EDGE = 0x520A0F16;
	private static final int COMPASS_TICK = 0xB8DCEBFF, COMPASS_N = 0xFFEAF3FF;
	private static final int PIN_HALO = 0x780B1018, PIN_BORDER = 0xF5FFFFFF, PIN_TOP = 0xFFFF584C, PIN_BOTTOM = 0xFFD4202B;
	private static final int PIN_HOLE_RIM = 0x526E0C14, PIN_HOLE = 0xFFFFFFFF, PIN_GLINT = 0x48FFFFFF;
	private static final int SELF = 0xFFFFFFFF, SELF_SHADE = 0xFFE4EEF8, SELF_OUTLINE = 0xD80A0E14;
	/** There is this much of the screen to a stretch of the way as it is drawn, and it is this wide. */
	private static final double STRETCH = 3;
	private static final float WIDE_WAY = 1, WIDE_AROUND = 1.8F;
	private static final double PULSE_PERIOD_NS = 1_800_000_000.0;


	/** The map of what is near the player, and the one that is looked over. */
	static final Sheet NEAR = new Sheet("near"), WIDE = new Sheet("wide");
	/** The one that the server has been asked for and has not sent, what was asked of it, and for how many ticks. */
	@Nullable
	private static Sheet waiting, maskChecking;
	@Nullable
	private static MapAskPayload pending, maskArea;
	private static int waited;
	private static int nextRequest, streaming;
	/** How many ticks ago a map was last asked for, and whether the last was made by the server. */
	private static int sinceAsked = AGAIN;
	private static boolean served = true, streamUnsupported;
	/** The world that the maps are of. */
	@Nullable
	private static Level level;
	/** Atlas merging and shading run on WORKER; GZIP disk serialization runs off WORKER on DISK_WRITER. */
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Ski map atlas");
		thread.setDaemon(true);
		return thread;
	});
	private static final ExecutorService DISK_WRITER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Ski map writer");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY + 1);
		return thread;
	});
	private static Session session;
	private static CompletableFuture<?> saving = CompletableFuture.completedFuture(null);
	private static MapSurvey survey;
	private static MapAskPayload surveyed;
	private static int sinceSurvey = 40;

	private static final class Session {
		final CompletableFuture<MapCache> cache;
		final ConcurrentLinkedQueue<MapPayload> incoming = new ConcurrentLinkedQueue<>();
		final AtomicBoolean mergeScheduled = new AtomicBoolean();
		CompletableFuture<?> storing = CompletableFuture.completedFuture(null);
		CompletableFuture<?> diskSaving = CompletableFuture.completedFuture(null);
		volatile long revision;
		volatile boolean active = true;
		private int sinceFlush;

		Session(Path directory) {
			cache = CompletableFuture.supplyAsync(() -> new MapCache(directory), WORKER);
		}

		void store(List<MapPayload> maps) {
			if (maps.isEmpty()) return;
			incoming.addAll(maps);
			if (mergeScheduled.compareAndSet(false, true)) {
				storing = storing.thenCombineAsync(cache, (ignored, atlas) -> {
					drainQueued(atlas);
					return null;
				}, WORKER).exceptionally(failure -> {
					Ski.LOGGER.warn("A Ski map could not be cached", failure);
					return null;
				});
			}
		}

		private List<MapPayload> drainIncoming() {
			List<MapPayload> batch = new ArrayList<>();
			MapPayload next;
			while ((next = incoming.poll()) != null) batch.add(next);
			return batch;
		}

		private void drainQueued(MapCache atlas) {
			for (;;) {
				mergeScheduled.set(false);
				List<MapPayload> batch = drainIncoming();
				if (!batch.isEmpty() && atlas.mergeAll(batch)) revision = atlas.revision();
				if (incoming.isEmpty() || !mergeScheduled.compareAndSet(false, true)) break;
			}
		}

		private CompletableFuture<Void> saveBatch(MapCache atlas, List<MapCache.DirtyTile> dirty) {
			if (dirty == null || dirty.isEmpty()) return CompletableFuture.completedFuture(null);
			return CompletableFuture.supplyAsync(() -> MapCache.writeBatchOutcome(dirty), DISK_WRITER)
					.handleAsync((outcome, err) -> {
						if (err != null) {
							Ski.LOGGER.warn("A Ski map could not be saved", err);
							atlas.abortSave(dirty);
						} else {
							atlas.completeSave(outcome);
						}
						return (Void) null;
					}, WORKER);
		}

		void tickSave() {
			if (++sinceFlush >= 40 && storing.isDone() && diskSaving.isDone()) {
				sinceFlush = 0;
				diskSaving = storing.thenCombineAsync(cache, (ignored, atlas) -> {
					drainQueued(atlas);
					return java.util.Map.entry(atlas, atlas.drainDirtyForSave());
				}, WORKER).thenCompose(pair -> saveBatch(pair.getKey(), pair.getValue()))
						.exceptionally(failure -> {
							Ski.LOGGER.warn("A Ski map could not be saved", failure);
							return null;
						});
			}
		}

		CompletableFuture<?> flush() {
			CompletableFuture<java.util.Map.Entry<MapCache, List<MapCache.DirtyTile>>> drained = storing.thenCombineAsync(cache, (ignored, atlas) -> {
				drainQueued(atlas);
				return java.util.Map.entry(atlas, atlas.drainDirtyForSave());
			}, WORKER);
			storing = drained;
			CompletableFuture<?> prevDisk = diskSaving;
			diskSaving = CompletableFuture.allOf(prevDisk, drained).thenCompose(v -> {
				var pair = drained.join();
				return saveBatch(pair.getKey(), pair.getValue());
			}).exceptionally(failure -> {
				Ski.LOGGER.warn("A Ski map could not be saved", failure);
				return null;
			});
			return diskSaving;
		}
	}

	private record Prepared(MapAskPayload asked, int detail, MapCache.Snapshot snapshot, NativeImage image,
			MapRaster.Style style, List<MapRaster.ContourLabel> labels, @Nullable MapTerrain3D.BuiltMesh mesh) implements AutoCloseable {
		@Override
		public void close() {
			image.close();
			if (mesh != null) mesh.close();
		}
	}

	private MapHud() {
	}

	/** A map as it was had, and as it is drawn. */
	static final class Sheet {
		private final ResourceLocation id;
		@Nullable
		private MapPayload map;
		/** What is wanted in place of it, and what was asked for that it is. */
		@Nullable
		private MapAskPayload wanted, had, settledArea;
		private int age;
		private long lastPaintNs;
		private DynamicTexture texture;
		private CompletableFuture<Prepared> painting;
		private long revision = -1;
		private boolean complete;
		private int detail = 1;
		private boolean linearFilter = true;
		private MapRaster.Mode mode = MapRaster.Mode.SURFACE;
		private MapRaster.Style style;
		private List<MapRaster.ContourLabel> labels = List.of();

		private MapAskPayload lodArea;
		private int sinceLod = 100;
		private CompletableFuture<?> importing;
		private AtomicBoolean importCancelled;

		void mode(MapRaster.Mode mode) { this.mode = mode; }
		@Nullable MapPayload map() { return map; }
		ResourceLocation textureId() { return id; }
		long revision() { return revision; }
		void linearFilter(boolean linear) {
			if (this.linearFilter != linear) {
				this.linearFilter = linear;
				if (texture != null) {
					texture.setFilter(linear, false);
				}
			}
		}
		@Nullable MapRaster.Style style() { return style; }
		List<MapRaster.ContourLabel> labels() { return labels; }
		int contourInterval() { return style == null ? 8 : MapRaster.interval(style.contourScale()); }

		private Sheet(String name) {
			id = Ski.id("map/" + name);
		}

		/** What it is of, if there is anything of it yet. */
		@Nullable
		MapAskPayload had() {
			return had;
		}

		@Nullable
		MapAskPayload wanted() {
			return wanted;
		}

		/** How many ticks ago it was had. */
		int age() {
			return age;
		}

		/** Another is to be had in place of it, as soon as may be, or none if nothing is said. */
		void want(@Nullable MapAskPayload asked) {
			if (asked != null && (complete && asked.equals(had) || asked.equals(settledArea))) {
				wanted = null;
				age = 0;
			} else {
				wanted = asked;
			}
		}

		private void update(Session session, boolean visible, double zoom, boolean activeStream, boolean build3D) {
			sinceLod++;
			MapAskPayload target = wanted != null ? wanted : had;
			int wantedDetail = target == null ? 1 : MapDetail.choose(target.scale(), zoom, Minecraft.getInstance().getWindow().getGuiScale());
			int minH = level.getMinBuildHeight(), maxH = level.getMaxBuildHeight();
			int sea = level.getSeaLevel();
			int elevLow = sea > minH && sea < maxH
					? Math.max(minH, sea - Math.max(16, (maxH - sea) / 16))
					: minH;
			MapRaster.Style wantedStyle = new MapRaster.Style(mode, elevLow, maxH, target == null ? 1 : target.scale());
			if (painting != null && painting.isDone()) {
				Prepared ready = null;
				try {
					ready = painting.join();
				} catch (RuntimeException failure) {
					Ski.LOGGER.warn("A Ski map could not be drawn", failure);
				}
				painting = null;
				if (ready != null) {
					boolean acceptable = visible && target != null && ready.detail == wantedDetail && ready.style.equals(wantedStyle)
							&& (ready.asked.equals(target) || (!build3D && (had == null || isCloser(ready.asked, had, target))));
					if (!acceptable) {
						ready.close();
					} else {
						map = ready.snapshot.map();
						had = ready.asked;
						revision = ready.snapshot.revision();
						complete = ready.snapshot.complete();
						lastPaintNs = System.nanoTime();
						detail = ready.detail;
						style = ready.style;
						labels = ready.labels;
						if (ready.snapshot.complete() && had.equals(wanted)) {
							wanted = null;
							settledArea = had;
						}
						var textures = Minecraft.getInstance().getTextureManager();
						if (texture == null || texture.getPixels() == null || texture.getPixels().getWidth() != map.side()
								|| textures.getTexture(id, null) != texture) {
							texture = new DynamicTexture(ready.image);
							textures.register(id, texture);
						} else {
							texture.setPixels(ready.image);
							texture.upload();
						}
						// DynamicTexture.upload resets filtering, so apply this after both creation and reuse.
						texture.setFilter(linearFilter, false);
						if (ready.mesh != null) {
							MapTerrain3D.uploadPrepared(ready.mesh);
						}
					}
				}
			}
			if (importCancelled != null && (!visible || !java.util.Objects.equals(target, lodArea))) importCancelled.set(true);
			if (visible && target != null && (importing == null || importing.isDone()) && (!target.equals(lodArea) || sinceLod >= 100)) {
				var source = LodTerrain.open(level);
				lodArea = target;
				sinceLod = 0;
				if (source != null) {
					AtomicBoolean cancelled = importCancelled = new AtomicBoolean();
					// Read LOD databases independently of atlas I/O and painting: cached terrain appears immediately.
					importing = session.cache.thenApplyAsync(atlas -> atlas.recorded(target), WORKER)
							.thenApplyAsync(existing -> {
								try (source) { return MapSurvey.cached(target, source, existing, () -> cancelled.get() || !session.active); }
							}, Util.backgroundExecutor()).whenComplete((map, err) -> {
								if (err != null) {
									Ski.LOGGER.warn("LOD map import failed", err);
								} else if (session.active && !cancelled.get() && map != null) {
									session.store(List.of(map));
								}
							});
				}
			}
			boolean needsDraw = visible && target != null && painting == null
					&& (!target.equals(had) || detail != wantedDetail || revision != session.revision || !wantedStyle.equals(style));
			if (needsDraw) {
				boolean sameView = target.equals(had) && detail == wantedDetail && wantedStyle.equals(style);
				if (sameView && activeStream && lastPaintNs != 0 && System.nanoTime() - lastPaintNs < STREAM_REDRAW_INTERVAL_NS) {
					return;
				}
				// At most one job per sheet. A drag changes only target; outdated results are discarded above.
				painting = session.cache.thenApplyAsync(atlas -> {
					MapCache.Snapshot snapshot = atlas.compose(target, wantedDetail);
					List<MapRaster.ContourLabel> labels = wantedStyle.mode() == MapRaster.Mode.ELEVATION ? MapRaster.labels(snapshot.map(), wantedStyle.contourScale()) : List.of();
					NativeImage image = drawn(snapshot.map(), wantedStyle);
					MapTerrain3D.BuiltMesh mesh = null;
					try {
						if (build3D) {
							mesh = MapTerrain3D.buildMesh(snapshot.map());
						}
						return new Prepared(target, wantedDetail, snapshot, image, wantedStyle, labels, mesh);
					} catch (Throwable failure) {
						image.close();
						if (mesh != null) mesh.close();
						throw failure;
					}
				}, WORKER);
			}
		}

		private void clear() {
			if (importCancelled != null) importCancelled.set(true);
			importing = null;
			importCancelled = null;
			if (texture != null) {
				Minecraft.getInstance().getTextureManager().release(id);
			}
			texture = null;
			if (painting != null) painting.whenComplete((ready, err) -> {
				if (ready != null) ready.close();
			});
			painting = null;
			revision = -1;
			lastPaintNs = 0;
			complete = false;
			linearFilter = true;
			lodArea = null;
			sinceLod = 100;
			map = null;
			style = null;
			labels = List.of();
			wanted = null;
			had = null;
			settledArea = null;
		}

		/** How high the ground is at a place, or NaN where the map does not say. */
		float height(double x, double z) {
			if (map == null) {
				return Float.NaN;
			}
			int cellX = Math.floorDiv(Mth.floor(x) - map.fromX(), map.scale()), cellZ = Math.floorDiv(Mth.floor(z) - map.fromZ(), map.scale());
			return cellX < 0 || cellZ < 0 || cellX >= map.side() || cellZ >= map.side() || !map.seen(cellX + cellZ * map.side()) ? Float.NaN : map.height(cellX + cellZ * map.side());
		}
	}

	/** Called each tick for the player of this client. */
	public static void tick(Player player) {
		Minecraft minecraft = Minecraft.getInstance();
		if (level != player.level()) {
			disconnect();
			level = player.level();
			var server = minecraft.getSingleplayerServer();
			String world = server != null ? "local:" + server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize() + ":" + server.getWorldData().worldGenOptions().seed()
					: minecraft.getCurrentServer() != null ? "server:" + minecraft.getCurrentServer().ip
							: "connection:" + minecraft.getConnection().getConnection().getRemoteAddress();
			session = new Session(MapCache.directory(minecraft.gameDirectory.toPath().resolve("ski/maps"), world, level.dimension().location().toString()));
		}
		while (MAP.consumeClick()) {
			if (minecraft.screen == null) {
				minecraft.setScreen(new MapScreen());
			}
		}
		// With the map open there is nothing behind it to be kept smooth, and the country is looked at as fast as it can be.
		Planner.hurried = minecraft.screen instanceof MapScreen;
		collect(player);
		NEAR.age++;
		WIDE.age++;
		if (wanted(player) && NEAR.wanted != null && Math.max(Math.abs(player.getBlockX() - NEAR.wanted.x()),
				Math.abs(player.getBlockZ() - NEAR.wanted.z())) > MOVED) {
			NEAR.want(MapAskPayload.aligned(player.getBlockX(), player.getBlockZ(), NEAR_SCALE, NEAR_HALF));
		}
		if (wanted(player) && NEAR.wanted == null && (NEAR.had == null || NEAR.age > (served ? STALE : STALE_SEEN)
				|| Math.max(Math.abs(player.getBlockX() - NEAR.had.x()), Math.abs(player.getBlockZ() - NEAR.had.z())) > MOVED)) {
			if (NEAR.age > (served ? STALE : STALE_SEEN)) NEAR.settledArea = null;
			NEAR.want(MapAskPayload.aligned(player.getBlockX(), player.getBlockZ(), NEAR_SCALE, NEAR_HALF));
		}
		NEAR.update(session, wanted(player), SMALL_ZOOM, waiting == NEAR && streaming != 0, false);
		MapScreen mapScreen = minecraft.screen instanceof MapScreen screen ? screen : null;
		WIDE.update(session, mapScreen != null, mapScreen != null ? mapScreen.zoom() : 1, waiting == WIDE && streaming != 0, mapScreen != null && mapScreen.wants3D());
		session.tickSave();
		sinceAsked++;
		if (waiting != null && (++waited > (streaming != 0 ? STREAM_GIVEN_UP : GIVEN_UP)
				|| waiting.wanted != null && !pending.equals(waiting.wanted)
				|| waiting == WIDE && !(minecraft.screen instanceof MapScreen)
				|| waiting == NEAR && (!wanted(player) || minecraft.screen instanceof MapScreen && WIDE.wanted != null))) cancelRequest();
		// One at a time, and the one that is being looked at first.
		Sheet sheet = minecraft.screen instanceof MapScreen && WIDE.wanted != null ? WIDE : wanted(player) && NEAR.wanted != null ? NEAR : null;
		int minAskInterval = streamUnsupported ? AGAIN : MapStreamAskPayload.STREAM_AGAIN;
		if (waiting != null || maskChecking != null || sinceAsked < minAskInterval || sheet == null) {
			return;
		}
		MapAskPayload asked = sheet.wanted;
		if (asked == null) return;
		if (asked.equals(sheet.settledArea)) {
			sheet.wanted = null;
			return;
		}
		Session activeSession = session;
		maskChecking = sheet;
		maskArea = asked;
		int tileSize = MapStream.tileSize(2 * asked.half() + 1);
		activeSession.cache.thenApplyAsync(atlas -> atlas.missingTileMask(asked, tileSize), WORKER)
				.whenComplete((mask, failure) -> minecraft.execute(() -> {
					if (maskChecking == sheet && java.util.Objects.equals(maskArea, asked)) {
						maskChecking = null;
						maskArea = null;
					}
					if (session != activeSession || !activeSession.active || waiting != null || !asked.equals(sheet.wanted)) return;
					if (mask != null && mask.length == 0) {
						sheet.settledArea = asked;
						sheet.wanted = null;
						sheet.age = 0;
						return;
					}
					int request = nextRequest = nextRequest == Integer.MAX_VALUE ? 1 : nextRequest + 1;
					streaming = ClientNetwork.send(new MapStreamAskPayload(request, asked, mask)) ? request : 0;
					if (streaming == 0) streamUnsupported = true;
					boolean canLegacyAsk = sinceAsked >= AGAIN;
					served = streaming != 0 || (canLegacyAsk && ClientNetwork.send(asked));
					sinceAsked = 0;
					if (served) {
						waiting = sheet;
						pending = asked;
						waited = 0;
					} else if (streaming == 0 && canLegacyAsk) {
						// The local recorder is already filling the atlas in small slices. Do not scan a whole map here.
						sheet.wanted = null;
						sheet.age = 0;
					}
				}));
	}

	private static void collect(Player player) {
		if (!ClientConfig.minimap && !(Minecraft.getInstance().screen instanceof MapScreen)) return;
		sinceSurvey++;
		if (survey == null && session.storing.isDone() && (surveyed == null || sinceSurvey >= 40
				|| Math.max(Math.abs(player.getBlockX() - surveyed.x()), Math.abs(player.getBlockZ() - surveyed.z())) >= 32)) {
			surveyed = MapAskPayload.aligned(player.getBlockX(), player.getBlockZ(), 1, 160);
			survey = new MapSurvey(surveyed);
		}
		if (survey != null) {
			boolean done = survey.look(player.level(), 1_500_000L);
			List<MapPayload> maps = survey.drain();
			if (!maps.isEmpty()) session.store(maps);
			if (done) {
				survey = null;
				sinceSurvey = 0;
			}
		}
	}

	static ExecutorService worker() {
		return WORKER;
	}

	/** Called on disconnect and before changing dimensions. Queued disk writes keep their original scope. */
	public static void disconnect() {
		RouteSuggestions.clearAll();
		cancelRequest();
		NEAR.clear();
		WIDE.clear();
		MapTerrain3D.clear();
		Planner.hurried = false;
		if (session != null) { session.active = false; saving = session.flush(); }
		session = null;
		level = null;
		survey = null;
		surveyed = null;
		waiting = null;
		maskChecking = null;
		maskArea = null;
		pending = null;
		sinceAsked = AGAIN;
		sinceSurvey = 40;
		streamUnsupported = false;
	}

	/** Only game shutdown waits for disk I/O; ordinary disconnects and dimension changes remain asynchronous. */
	public static void saveBeforeExit() {
		disconnect();
		try {
			saving.get(3, TimeUnit.SECONDS);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		} catch (Exception failure) {
			Ski.LOGGER.warn("The last Ski map write did not finish before shutdown", failure);
		}
	}

	/** Whether the last map was made by the server, and not out of what the client had before it. */
	static boolean served() {
		return served;
	}

	/** Had from the server: the map that it was asked for. */
	public static void had(MapPayload map) {
		Sheet sheet = waiting;
		if (session == null || sheet == null || streaming != 0 || pending == null || !pending.matches(map)) {
			return;
		}
		waiting = null;
		if (pending.equals(sheet.wanted)) sheet.wanted = null;
		pending = null;
		sheet.age = 0;
		session.store(List.of(map));
	}

	/** Each patch updates the atlas immediately; only the terminal packet finishes the request. */
	public static void part(MapPartPayload part) {
		if (session == null || waiting == null || !part.matches(streaming, pending)) return;
		waited = 0;
		if (part.patch() != null) {
			session.store(List.of(part.patch()));
			return;
		}
		if (pending.equals(waiting.wanted)) {
			waiting.settledArea = pending;
			waiting.wanted = null;
		}
		waiting.age = 0;
		waiting = null;
		pending = null;
		streaming = 0;
	}

	private static void cancelRequest() {
		if (streaming != 0) ClientNetwork.send(new MapStreamAskPayload(streaming, null));
		streaming = 0;
		waiting = null;
		maskChecking = null;
		maskArea = null;
		pending = null;
	}

	/** Whether the player is one to have a map of what is around them kept up. */
	private static boolean wanted(Player player) {
		return ClientConfig.minimap && (RiderState.able(player) || RouteGuide.going());
	}

	private static NativeImage drawn(MapPayload map, MapRaster.Style style) {
		int[] pixels = MapRaster.draw(map, style);
		NativeImage image = new NativeImage(map.side(), map.side(), false);
		for (int z = 0; z < map.side(); z++) {
			for (int x = 0; x < map.side(); x++) image.setPixelRGBA(x, z, pixels[x + z * map.side()]);
		}
		return image;
	}

	/**
	 * Draws a map in a part of the screen, with a place in the middle of that and so much of the screen to a
	 * block; nothing, if there is nothing of it yet.
	 */
	static void draw(GuiGraphics graphics, Sheet sheet, int left, int top, int width, int height, double x, double z, double zoom) {
		MapPayload map = sheet.map;
		if (map == null) {
			return;
		}
		graphics.enableScissor(left, top, left + width, top + height);
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(left + width / 2.0 + (map.fromX() - x) * zoom, top + height / 2.0 + (map.fromZ() - z) * zoom, 0);
		pose.scale((float) (map.scale() * zoom), (float) (map.scale() * zoom), 1);
		graphics.blit(sheet.id, 0, 0, 0, 0, map.side(), map.side(), map.side(), map.side());
		pose.popPose();
		graphics.disableScissor();
	}

	private static boolean isCloser(MapAskPayload candidate, MapAskPayload current, MapAskPayload target) {
		int candDist = Math.max(Math.abs(candidate.x() - target.x()), Math.abs(candidate.z() - target.z()));
		int currDist = Math.max(Math.abs(current.x() - target.x()), Math.abs(current.z() - target.z()));
		return candDist < currDist;
	}

	/** Whether {@code map} completely covers the square bounding the minimap circle around {@code (x, z)}. */
	static boolean coversCircle(@Nullable MapPayload map, double x, double z, double worldRadius) {
		if (map == null || worldRadius <= 0) {
			return false;
		}
		double span = (double) map.side() * map.scale();
		return x - worldRadius >= map.fromX() && x + worldRadius <= map.fromX() + span
				&& z - worldRadius >= map.fromZ() && z + worldRadius <= map.fromZ() + span;
	}

	/**
	 * Clips a regular {@code segments}-gon circle against an axis-aligned rectangle using Sutherland-Hodgman.
	 * Returns interleaved {@code [x0, y0, x1, y1, ...]} in the original clockwise (+Y-down) winding order,
	 * or an empty array when the shapes do not overlap.
	 */
	static float[] clipCircleToRect(double cx, double cy, double radius, int segments, double minX, double minY, double maxX, double maxY) {
		if (radius <= 0 || minX >= maxX || minY >= maxY
				|| cx + radius <= minX || cx - radius >= maxX
				|| cy + radius <= minY || cy - radius >= maxY) {
			return new float[0];
		}
		int count = Math.max(8, (segments + 1) & ~1);
		double step = 2.0 * Math.PI / count;
		if (cx - radius >= minX && cx + radius <= maxX && cy - radius >= minY && cy + radius <= maxY) {
			float[] full = new float[count * 2];
			for (int i = 0; i < count; i++) {
				double a = i * step;
				full[i * 2] = (float) (cx + Math.cos(a) * radius);
				full[i * 2 + 1] = (float) (cy + Math.sin(a) * radius);
			}
			return full;
		}
		double[] poly = new double[count * 2];
		for (int i = 0; i < count; i++) {
			double a = i * step;
			poly[i * 2] = cx + Math.cos(a) * radius;
			poly[i * 2 + 1] = cy + Math.sin(a) * radius;
		}
		double[] scratch = new double[(count + 4) * 2];
		int n = count;
		for (int edge = 0; edge < 4 && n >= 3; edge++) {
			int out = 0;
			for (int i = 0; i < n; i++) {
				int prev = i == 0 ? n - 1 : i - 1;
				double ax = poly[prev * 2], ay = poly[prev * 2 + 1];
				double bx = poly[i * 2], by = poly[i * 2 + 1];
				boolean aIn = insideRectEdge(edge, ax, ay, minX, minY, maxX, maxY);
				boolean bIn = insideRectEdge(edge, bx, by, minX, minY, maxX, maxY);
				if (bIn) {
					if (!aIn) {
						out = emitRectIntersection(edge, ax, ay, bx, by, minX, minY, maxX, maxY, scratch, out);
					}
					scratch[out * 2] = bx;
					scratch[out * 2 + 1] = by;
					out++;
				} else if (aIn) {
					out = emitRectIntersection(edge, ax, ay, bx, by, minX, minY, maxX, maxY, scratch, out);
				}
			}
			double[] swap = poly;
			poly = scratch;
			scratch = swap;
			if (scratch.length < (out + 4) * 2) {
				scratch = new double[(out + 4) * 2];
			}
			n = out;
		}
		if (n < 3) {
			return new float[0];
		}
		float[] result = new float[n * 2];
		for (int i = 0; i < n * 2; i++) {
			result[i] = (float) poly[i];
		}
		return result;
	}

	private static boolean insideRectEdge(int edge, double x, double y, double minX, double minY, double maxX, double maxY) {
		return switch (edge) {
			case 0 -> x >= minX;
			case 1 -> x <= maxX;
			case 2 -> y >= minY;
			default -> y <= maxY;
		};
	}

	private static int emitRectIntersection(int edge, double ax, double ay, double bx, double by,
			double minX, double minY, double maxX, double maxY, double[] out, int count) {
		double ix, iy;
		switch (edge) {
			case 0 -> {
				double t = (minX - ax) / (bx - ax);
				ix = minX;
				iy = ay + t * (by - ay);
			}
			case 1 -> {
				double t = (maxX - ax) / (bx - ax);
				ix = maxX;
				iy = ay + t * (by - ay);
			}
			case 2 -> {
				double t = (minY - ay) / (by - ay);
				ix = ax + t * (bx - ax);
				iy = minY;
			}
			default -> {
				double t = (maxY - ay) / (by - ay);
				ix = ax + t * (bx - ax);
				iy = maxY;
			}
		}
		out[count * 2] = ix;
		out[count * 2 + 1] = iy;
		return count + 1;
	}

	/**
	 * Draws the circular minimap's outer drop shadow and dark backdrop directly via {@link BufferUploader} in the
	 * same immediate pass as {@link #drawCircle}, so HUD-batching mods (e.g. ImmediatelyFast) can never defer the
	 * backdrop on top of the terrain texture.
	 */
	private static void drawDirectMinimapBackdrop(GuiGraphics graphics, double cx, double cy, double radius) {
		Matrix4f matrix = graphics.pose().last().pose();
		RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.disableCull();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.setShader(GameRenderer::getPositionColorShader);
		RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
		try {
			BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
			double step = 2.0 * Math.PI / CIRCLE_SEGMENTS;
			double shadowIn = radius + 1.4, shadowOut = radius + 4.8;
			for (int i = 0; i < CIRCLE_SEGMENTS; i++) {
				double a0 = i * step, a1 = (i + 1) * step;
				double c0 = Math.cos(a0), s0 = Math.sin(a0);
				double c1 = Math.cos(a1), s1 = Math.sin(a1);
				builder.addVertex(matrix, (float) (cx + c1 * shadowOut), (float) (cy + s1 * shadowOut), 0).setColor(SHADOW_OUTER);
				builder.addVertex(matrix, (float) (cx + c0 * shadowOut), (float) (cy + s0 * shadowOut), 0).setColor(SHADOW_OUTER);
				builder.addVertex(matrix, (float) (cx + c0 * shadowIn), (float) (cy + s0 * shadowIn), 0).setColor(SHADOW_INNER);
				builder.addVertex(matrix, (float) (cx + c1 * shadowIn), (float) (cy + s1 * shadowIn), 0).setColor(SHADOW_INNER);
			}
			float fcx = (float) cx, fcy = (float) cy;
			for (int i = 0; i < CIRCLE_SEGMENTS; i += 2) {
				double a0 = i * step, a1 = (i + 1) * step, a2 = (i + 2) * step;
				float x0 = (float) (cx + Math.cos(a0) * radius), y0 = (float) (cy + Math.sin(a0) * radius);
				float x1 = (float) (cx + Math.cos(a1) * radius), y1 = (float) (cy + Math.sin(a1) * radius);
				float x2 = (float) (cx + Math.cos(a2) * radius), y2 = (float) (cy + Math.sin(a2) * radius);
				builder.addVertex(matrix, fcx, fcy, 0).setColor(BEHIND);
				builder.addVertex(matrix, x2, y2, 0).setColor(BEHIND);
				builder.addVertex(matrix, x1, y1, 0).setColor(BEHIND);
				builder.addVertex(matrix, x0, y0, 0).setColor(BEHIND);
			}
			MeshData mesh = builder.build();
			if (mesh != null) {
				BufferUploader.drawWithShader(mesh);
			}
		} finally {
			RenderSystem.depthMask(true);
			RenderSystem.enableCull();
		}
	}

	/**
	 * Draws a map inside a smooth circle centred at {@code (cx, cy)} with radius {@code radius}, analytically
	 * clipped to the loaded map sheet's UV rectangle so no {@code glScissor} state is required and UVs never wrap.
	 */
	private static void drawCircle(GuiGraphics graphics, Sheet sheet, double cx, double cy, double radius, double x, double z, double zoom) {
		MapPayload map = sheet.map;
		if (map == null || sheet.texture == null || sheet.texture.getPixels() == null || radius <= 0) {
			return;
		}
		double mapLeft = cx + (map.fromX() - x) * zoom;
		double mapTop = cy + (map.fromZ() - z) * zoom;
		double mapSpan = map.side() * map.scale() * zoom;
		if (mapSpan <= 0) {
			return;
		}
		float[] poly = clipCircleToRect(cx, cy, radius, CIRCLE_SEGMENTS, mapLeft, mapTop, mapLeft + mapSpan, mapTop + mapSpan);
		int count = poly.length / 2;
		if (count < 3) {
			return;
		}
		double sumX = 0, sumY = 0;
		for (int i = 0; i < count; i++) {
			sumX += poly[i * 2];
			sumY += poly[i * 2 + 1];
		}
		float px = (float) (sumX / count);
		float py = (float) (sumY / count);
		float pu = Mth.clamp((float) ((px - mapLeft) / mapSpan), 0F, 1F);
		float pv = Mth.clamp((float) ((py - mapTop) / mapSpan), 0F, 1F);

		var textures = Minecraft.getInstance().getTextureManager();
		if (textures.getTexture(sheet.id, null) != sheet.texture) {
			textures.register(sheet.id, sheet.texture);
		}
		RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.disableCull();
		RenderSystem.disableBlend();
		RenderSystem.setShaderTexture(0, sheet.id);
		RenderSystem.setShader(GameRenderer::getPositionTexShader);
		RenderSystem.setShaderColor(1F, 1F, 1F, 1F);
		try {
			Matrix4f matrix = graphics.pose().last().pose();
			BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
			for (int i = 0; i < count; i += 2) {
				int i1 = (i + 1) % count;
				int i2 = i + 2 < count ? i + 2 : 0;
				float x0 = poly[i * 2], y0 = poly[i * 2 + 1];
				float x1 = poly[i1 * 2], y1 = poly[i1 * 2 + 1];
				float x2 = poly[i2 * 2], y2 = poly[i2 * 2 + 1];
				float u0 = Mth.clamp((float) ((x0 - mapLeft) / mapSpan), 0F, 1F);
				float v0 = Mth.clamp((float) ((y0 - mapTop) / mapSpan), 0F, 1F);
				float u1 = Mth.clamp((float) ((x1 - mapLeft) / mapSpan), 0F, 1F);
				float v1 = Mth.clamp((float) ((y1 - mapTop) / mapSpan), 0F, 1F);
				float u2 = Mth.clamp((float) ((x2 - mapLeft) / mapSpan), 0F, 1F);
				float v2 = Mth.clamp((float) ((y2 - mapTop) / mapSpan), 0F, 1F);
				builder.addVertex(matrix, px, py, 0).setUv(pu, pv);
				builder.addVertex(matrix, x2, y2, 0).setUv(u2, v2);
				builder.addVertex(matrix, x1, y1, 0).setUv(u1, v1);
				builder.addVertex(matrix, x0, y0, 0).setUv(u0, v0);
			}
			MeshData mesh = builder.build();
			if (mesh != null) {
				BufferUploader.drawWithShader(mesh);
			}
		} finally {
			RenderSystem.depthMask(true);
			RenderSystem.enableCull();
			RenderSystem.enableBlend();
			RenderSystem.defaultBlendFunc();
		}
	}

	/** Filled smooth circle drawn in a single {@link RenderType#gui()} batch using convex kite quads. */
	static void fillCircle(GuiGraphics graphics, double cx, double cy, double radius, int colour, int segments) {
		fillEllipse(graphics, cx, cy, radius, radius, colour, colour, segments);
	}

	/** Filled smooth ellipse with radial centre-to-edge colour interpolation. */
	private static void fillEllipse(GuiGraphics graphics, double cx, double cy, double rx, double ry, int innerColour, int outerColour, int segments) {
		int even = Math.max(4, (segments + 1) & ~1);
		Matrix4f matrix = graphics.pose().last().pose();
		VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
		double step = 2.0 * Math.PI / even;
		float fcx = (float) cx, fcy = (float) cy;
		for (int i = 0; i < even; i += 2) {
			double a0 = i * step, a1 = (i + 1) * step, a2 = (i + 2) * step;
			float x0 = (float) (cx + Math.cos(a0) * rx), y0 = (float) (cy + Math.sin(a0) * ry);
			float x1 = (float) (cx + Math.cos(a1) * rx), y1 = (float) (cy + Math.sin(a1) * ry);
			float x2 = (float) (cx + Math.cos(a2) * rx), y2 = (float) (cy + Math.sin(a2) * ry);
			vertices.addVertex(matrix, fcx, fcy, 0).setColor(innerColour);
			vertices.addVertex(matrix, x2, y2, 0).setColor(outerColour);
			vertices.addVertex(matrix, x1, y1, 0).setColor(outerColour);
			vertices.addVertex(matrix, x0, y0, 0).setColor(outerColour);
		}
	}

	/** Smooth annulus/ring with separate inner and outer colours (supports anti-aliased alpha feathers). */
	static void drawRing(GuiGraphics graphics, double cx, double cy, double innerR, double outerR, int innerColour, int outerColour, int segments) {
		int count = Math.max(8, segments);
		Matrix4f matrix = graphics.pose().last().pose();
		VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
		double step = 2.0 * Math.PI / count;
		for (int i = 0; i < count; i++) {
			double a0 = i * step, a1 = (i + 1) * step;
			double c0 = Math.cos(a0), s0 = Math.sin(a0);
			double c1 = Math.cos(a1), s1 = Math.sin(a1);
			vertices.addVertex(matrix, (float) (cx + c1 * outerR), (float) (cy + s1 * outerR), 0).setColor(outerColour);
			vertices.addVertex(matrix, (float) (cx + c0 * outerR), (float) (cy + s0 * outerR), 0).setColor(outerColour);
			vertices.addVertex(matrix, (float) (cx + c0 * innerR), (float) (cy + s0 * innerR), 0).setColor(innerColour);
			vertices.addVertex(matrix, (float) (cx + c1 * innerR), (float) (cy + s1 * innerR), 0).setColor(innerColour);
		}
	}

	/**
	 * Clips segment {@code (ax, ay) -> (bx, by)} against the closed disc {@code (cx, cy, radius)}.
	 * Writes {@code [x0, y0, x1, y1]} into {@code out} and returns {@code true} if a positive-length portion lies inside.
	 */
	static boolean clipSegmentToCircle(double ax, double ay, double bx, double by, double cx, double cy, double radius, double[] out) {
		if (radius <= 0) {
			return false;
		}
		double dx = bx - ax, dy = by - ay;
		double fx = ax - cx, fy = ay - cy;
		double a = dx * dx + dy * dy;
		double rSq = radius * radius;
		if (a < 1.0E-9) {
			return false;
		}
		double b = fx * dx + fy * dy;
		double c = fx * fx + fy * fy - rSq;
		double disc = b * b - a * c;
		if (disc <= 0) {
			return false;
		}
		double root = Math.sqrt(disc);
		double t0 = Math.max(0.0, (-b - root) / a);
		double t1 = Math.min(1.0, (-b + root) / a);
		if (t1 - t0 <= 1.0E-6) {
			return false;
		}
		out[0] = ax + dx * t0;
		out[1] = ay + dy * t0;
		out[2] = ax + dx * t1;
		out[3] = ay + dy * t1;
		return true;
	}

	/**
	 * Clamps {@code (px, py)} radially onto the disc {@code (cx, cy, radius)}.
	 * Writes the resulting coordinates into {@code out[0..1]} and returns {@code true} if the point was outside.
	 */
	static boolean clampToCircle(double px, double py, double cx, double cy, double radius, double[] out) {
		double dx = px - cx, dy = py - cy;
		double dist = Math.hypot(dx, dy);
		if (dist <= radius) {
			out[0] = px;
			out[1] = py;
			return false;
		}
		double scale = radius / dist;
		out[0] = cx + dx * scale;
		out[1] = cy + dy * scale;
		return true;
	}

	/** Reads a non-blocking snapshot of the cached atlas for route recommendation fallback. */
	static CompletableFuture<@Nullable MapPayload> snapshot(MapAskPayload area) {
		Session active = session;
		if (active == null || !active.active) {
			return CompletableFuture.completedFuture(null);
		}
		return active.cache.thenApplyAsync(atlas -> atlas.compose(area, 1).map(), WORKER)
				.exceptionally(failure -> {
					Ski.LOGGER.warn("Could not read cached map terrain for route suggestions", failure);
					return null;
				});
	}

	/** A line from one place on the screen to another, so wide to each side. */
	static void line(GuiGraphics graphics, double fromX, double fromY, double toX, double toY, float wide, int colour) {
		float len = (float) Math.hypot(toX - fromX, toY - fromY);
		if (len < 1.0E-4F) {
			return;
		}
		float cap = wide * 0.45F;
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(fromX, fromY, 0);
		pose.mulPose(Axis.ZP.rotation((float) Mth.atan2(toY - fromY, toX - fromX)));
		quad(graphics, -cap, -wide, len + cap, wide, colour);
		pose.popPose();
	}

	/** GuiGraphics.fill flushes every quad outside a managed draw. Keep a whole overlay in one batch. */
	private static void quad(GuiGraphics graphics, float left, float top, float right, float bottom, int colour) {
		var matrix = graphics.pose().last().pose();
		VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
		vertices.addVertex(matrix, right, bottom, 0).setColor(colour);
		vertices.addVertex(matrix, right, top, 0).setColor(colour);
		vertices.addVertex(matrix, left, top, 0).setColor(colour);
		vertices.addVertex(matrix, left, bottom, 0).setColor(colour);
	}

	static int solid(float[] colour) {
		return 0xFF000000 | (int) (colour[0] * 255) << 16 | (int) (colour[1] * 255) << 8 | (int) (colour[2] * 255);
	}

	/** High-contrast route casing: frost-white around black-diamond runs, dark alpine slate around brighter colours. */
	static int casing(float[] colour) {
		return colour[0] + colour[1] + colour[2] < 0.65F ? AROUND_LIGHT : AROUND;
	}

	/**
	 * Draws on a rectangular map what is left of the active route, in its slope difficulty colours, and the
	 * destination pin at the target position.
	 */
	static void way(GuiGraphics graphics, int left, int top, int width, int height, double x, double z, double zoom, boolean edged) {
		double middleX = left + width / 2.0, middleY = top + height / 2.0;
		graphics.enableScissor(left, top, left + width, top + height);
		Route route = RouteGuide.route();
		if (route != null) {
			int by = Math.max(1, (int) Math.round(STRETCH / zoom)), from = Math.min(RouteGuide.at(), route.size - 1);
			// What goes around it first, and then the way over all of that.
			for (int pass = 0; pass < 2; pass++) {
				for (int i = from; i < route.size - 1; i += by) {
					int to = Math.min(route.size - 1, i + by);
					double fromX = middleX + (route.x[i] - x) * zoom, fromY = middleY + (route.z[i] - z) * zoom;
					double toX = middleX + (route.x[to] - x) * zoom, toY = middleY + (route.z[to] - z) * zoom;
					if (Math.max(fromX, toX) < left || Math.min(fromX, toX) > left + width || Math.max(fromY, toY) < top || Math.min(fromY, toY) > top + height) {
						continue;
					}
					float[] routeColour = RouteGuide.colour(route, to);
					line(graphics, fromX, fromY, toX, toY, pass == 0 ? WIDE_AROUND : WIDE_WAY, pass == 0 ? casing(routeColour) : solid(routeColour));
				}
			}
		}
		graphics.flush();
		if (RouteGuide.bound()) {
			double flagX = middleX + (RouteGuide.thereX() - x) * zoom, flagY = middleY + (RouteGuide.thereZ() - z) * zoom;
			if (edged) {
				flagX = Mth.clamp(flagX, left + 8, left + width - 8);
				flagY = Mth.clamp(flagY, top + 18, top + height - 4);
			}
			drawDestinationMarker(graphics, flagX, flagY, 1.0F);
		}
		graphics.disableScissor();
	}

	/** Draws the active route clipped analytically to the circular minimap disc. */
	private static void wayCircle(GuiGraphics graphics, double cx, double cy, double clipRadius, double x, double z, double zoom) {
		Route route = RouteGuide.route();
		if (route == null) {
			return;
		}
		int by = Math.max(1, (int) Math.round(STRETCH / zoom)), from = Math.min(RouteGuide.at(), route.size - 1);
		double[] seg = new double[4];
		for (int pass = 0; pass < 2; pass++) {
			float width = pass == 0 ? WIDE_AROUND : WIDE_WAY;
			for (int i = from; i < route.size - 1; i += by) {
				int to = Math.min(route.size - 1, i + by);
				double fromX = cx + (route.x[i] - x) * zoom, fromY = cy + (route.z[i] - z) * zoom;
				double toX = cx + (route.x[to] - x) * zoom, toY = cy + (route.z[to] - z) * zoom;
				if (!clipSegmentToCircle(fromX, fromY, toX, toY, cx, cy, clipRadius, seg)) {
					continue;
				}
				float[] routeColour = RouteGuide.colour(route, to);
				line(graphics, seg[0], seg[1], seg[2], seg[3], width, pass == 0 ? casing(routeColour) : solid(routeColour));
			}
		}
	}

	/** Backward-compatible entry point forwarding to the redesigned destination pin. */
	static void drawFlag(GuiGraphics graphics, int poleX, int poleY) {
		drawDestinationMarker(graphics, poleX, poleY, 1.0F);
	}

	/**
	 * Draws a smooth vector teardrop location pin with ground shadow, exact anchor dot, and a subtle pulsing
	 * beacon ring pointing directly at {@code (x, y)}.
	 */
	static void drawDestinationMarker(GuiGraphics graphics, double x, double y, float scale) {
		double s = scale;
		// Animated radar pulse expanding outward from the ground anchor.
		double phase = (System.nanoTime() % (long) PULSE_PERIOD_NS) / PULSE_PERIOD_NS;
		double eased = 1.0 - (1.0 - phase) * (1.0 - phase);
		double pulseR = (2.2 + 8.5 * eased) * s;
		int pulseAlpha = Mth.clamp((int) Math.round(168.0 * (1.0 - phase) * (1.0 - phase)), 0, 255);
		if (pulseAlpha > 2) {
			int pulseCol = (pulseAlpha << 24) | 0xFF5A4E;
			int pulseFade = 0x00FF5A4E;
			drawRing(graphics, x, y, Math.max(0.4, pulseR - 1.5 * s), pulseR, pulseFade, pulseCol, 28);
			drawRing(graphics, x, y, pulseR, pulseR + 0.9 * s, pulseCol, pulseFade, 28);
		}

		// Soft elliptical ground contact shadow and crisp anchor dot at the exact block location.
		fillEllipse(graphics, x, y + 0.4 * s, 4.6 * s, 1.8 * s, 0x6E05080D, 0x0005080D, 20);
		fillCircle(graphics, x, y, 1.75 * s, 0xC0101418, 16);
		fillCircle(graphics, x, y, 1.05 * s, 0xFFFFFFFF, 14);

		// Three strictly parallel-offset teardrops (sin 30 deg = 0.5) for uniform outline thickness everywhere.
		double headY = y - 11.2 * s;
		fillTeardrop(graphics, x, y + 1.8 * s, headY, 6.5 * s, PIN_HALO, PIN_HALO, 28);
		fillTeardrop(graphics, x, y, headY, 5.6 * s, PIN_BORDER, PIN_BORDER, 28);
		fillTeardrop(graphics, x, y - 2.1 * s, headY, 4.55 * s, PIN_TOP, PIN_BOTTOM, 28);

		// Inner white aperture with subtle recessed edge and upper-left specular highlight.
		fillCircle(graphics, x, headY, 2.35 * s, PIN_HOLE_RIM, 20);
		fillCircle(graphics, x, headY, 1.9 * s, PIN_HOLE, 20);
		fillEllipse(graphics, x - 1.75 * s, headY - 2.0 * s, 1.25 * s, 0.72 * s, PIN_GLINT, 0x00FFFFFF, 14);
		graphics.flush();
	}

	/**
	 * Draws a compact outward-pointing directional marker pinned to the circular minimap rim when the
	 * destination lies outside the visible circle.
	 */
	private static void drawDestinationRimMarker(GuiGraphics graphics, double cx, double cy, double rimRadius, double angle) {
		double mx = cx + Math.cos(angle) * rimRadius;
		double my = cy + Math.sin(angle) * rimRadius;

		double phase = (System.nanoTime() % (long) PULSE_PERIOD_NS) / PULSE_PERIOD_NS;
		double eased = 1.0 - (1.0 - phase) * (1.0 - phase);
		int pulseAlpha = Mth.clamp((int) Math.round(145.0 * (1.0 - phase) * (1.0 - phase)), 0, 255);
		if (pulseAlpha > 2) {
			drawRing(graphics, mx, my, 2.0 + 3.2 * eased, 3.2 + 4.4 * eased, (pulseAlpha << 24) | 0xFF5A4E, 0x00FF5A4E, 20);
		}

		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(mx, my, 0);
		// Local +X points outward toward the destination.
		pose.mulPose(Axis.ZP.rotation((float) angle));
		drawRimPointer(graphics, 1.48F, PIN_HALO);
		drawRimPointer(graphics, 1.22F, PIN_BORDER);
		drawRimPointer(graphics, 0.94F, PIN_TOP);
		fillCircle(graphics, -0.5, 0, 1.25, PIN_HOLE, 14);
		pose.popPose();
		graphics.flush();
	}

	private static void drawRimPointer(GuiGraphics graphics, float scale, int colour) {
		Matrix4f matrix = graphics.pose().last().pose();
		VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
		float tipX = 4.6F * scale;
		float sideX = -1.2F * scale, sideY = 3.2F * scale;
		float backX = -3.4F * scale;
		// Strictly convex kite pointing along +X, front-facing winding in +Y-down GUI space.
		vertices.addVertex(matrix, tipX, 0F, 0F).setColor(colour);
		vertices.addVertex(matrix, sideX, -sideY, 0F).setColor(colour);
		vertices.addVertex(matrix, backX, 0F, 0F).setColor(colour);
		vertices.addVertex(matrix, sideX, sideY, 0F).setColor(colour);
	}

	/**
	 * Fills a C1-continuous teardrop whose circular head sits at {@code (x, headY)} with radius {@code radius}
	 * and whose tangent flanks meet cleanly at {@code (x, tipY)}.
	 */
	private static void fillTeardrop(GuiGraphics graphics, double x, double tipY, double headY, double radius, int topColour, int bottomColour, int arcSegments) {
		double headOffset = tipY - headY;
		if (radius <= 0 || headOffset <= radius) {
			fillCircle(graphics, x, headY, radius, topColour, arcSegments);
			return;
		}
		int even = Math.max(8, (arcSegments + 1) & ~1);
		double alpha = Math.asin(radius / headOffset);
		double thetaStart = Math.PI * 0.5 + alpha;
		double thetaEnd = Math.PI * 2.5 - alpha;
		double step = (thetaEnd - thetaStart) / even;
		double topY = headY - radius;
		double spanY = Math.max(1.0E-4, tipY - topY);

		Matrix4f matrix = graphics.pose().last().pose();
		VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
		float hx = (float) x, hy = (float) headY;
		int centerCol = blend(topColour, bottomColour, (float) ((headY - topY) / spanY));

		// Smooth circular upper lobe from left tangent through top to right tangent.
		for (int i = 0; i < even; i += 2) {
			double a0 = thetaStart + i * step, a1 = thetaStart + (i + 1) * step, a2 = thetaStart + (i + 2) * step;
			float x0 = (float) (x + Math.cos(a0) * radius), y0 = (float) (headY + Math.sin(a0) * radius);
			float x1 = (float) (x + Math.cos(a1) * radius), y1 = (float) (headY + Math.sin(a1) * radius);
			float x2 = (float) (x + Math.cos(a2) * radius), y2 = (float) (headY + Math.sin(a2) * radius);
			int c0 = blend(topColour, bottomColour, (float) ((y0 - topY) / spanY));
			int c1 = blend(topColour, bottomColour, (float) ((y1 - topY) / spanY));
			int c2 = blend(topColour, bottomColour, (float) ((y2 - topY) / spanY));
			vertices.addVertex(matrix, hx, hy, 0).setColor(centerCol);
			vertices.addVertex(matrix, x2, y2, 0).setColor(c2);
			vertices.addVertex(matrix, x1, y1, 0).setColor(c1);
			vertices.addVertex(matrix, x0, y0, 0).setColor(c0);
		}

		// Lower tangent cone quad from head centre -> left tangent -> tip -> right tangent.
		float lx = (float) (x + Math.cos(thetaStart) * radius), ly = (float) (headY + Math.sin(thetaStart) * radius);
		float rx = (float) (x + Math.cos(thetaEnd) * radius), ry = (float) (headY + Math.sin(thetaEnd) * radius);
		int tangCol = blend(topColour, bottomColour, (float) ((ly - topY) / spanY));
		vertices.addVertex(matrix, hx, hy, 0).setColor(centerCol);
		vertices.addVertex(matrix, lx, ly, 0).setColor(tangCol);
		vertices.addVertex(matrix, hx, (float) tipY, 0).setColor(bottomColour);
		vertices.addVertex(matrix, rx, ry, 0).setColor(tangCol);
	}

	/** Draws the player at a place on the screen, as a crisp directional chevron pointing the way they face. */
	static void self(GuiGraphics graphics, double x, double y, float yaw) {
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(x, y, 0);
		pose.mulPose(Axis.ZP.rotationDegrees(yaw + 180));
		drawChevron(graphics, 1.28F, 0F, 0.35F, SELF_OUTLINE, SELF_OUTLINE);
		drawChevron(graphics, 1.0F, 0F, 0F, SELF, SELF_SHADE);
		pose.popPose();
		graphics.flush();
	}

	private static void drawChevron(GuiGraphics graphics, float scale, float offX, float offY, int leftColour, int rightColour) {
		Matrix4f matrix = graphics.pose().last().pose();
		VertexConsumer vertices = graphics.bufferSource().getBuffer(RenderType.gui());
		float tipX = offX, tipY = offY - 5.1F * scale;
		float leftX = offX - 3.9F * scale, rightX = offX + 3.9F * scale, wingY = offY + 3.5F * scale;
		float notchX = offX, notchY = offY + 1.5F * scale;
		// Left wing (front-facing in +Y-down GUI space).
		vertices.addVertex(matrix, tipX, tipY, 0).setColor(leftColour);
		vertices.addVertex(matrix, leftX, wingY, 0).setColor(leftColour);
		vertices.addVertex(matrix, notchX, notchY, 0).setColor(leftColour);
		vertices.addVertex(matrix, tipX, tipY, 0).setColor(leftColour);
		// Right wing.
		vertices.addVertex(matrix, tipX, tipY, 0).setColor(rightColour);
		vertices.addVertex(matrix, notchX, notchY, 0).setColor(rightColour);
		vertices.addVertex(matrix, rightX, wingY, 0).setColor(rightColour);
		vertices.addVertex(matrix, tipX, tipY, 0).setColor(rightColour);
	}

	/** Draws the circular minimap bezel, cardinal ticks, and North badge on top of the circular terrain. */
	private static void drawMinimapFrame(GuiGraphics graphics, Font font, double cx, double cy, double radius) {
		// Subtle glass inner vignette and crisp dark-slate bezel with frost metallic rim.
		drawRing(graphics, cx, cy, radius - 4.5, radius, VIGNETTE_INNER, VIGNETTE_EDGE, CIRCLE_SEGMENTS);
		drawRing(graphics, cx, cy, radius - 0.6, radius + 2.0, BEZEL, BEZEL, CIRCLE_SEGMENTS);
		drawRing(graphics, cx, cy, radius + 2.0, radius + 2.9, BEZEL, BEZEL_OUTER, CIRCLE_SEGMENTS);
		drawRing(graphics, cx, cy, radius - 0.45, radius + 0.45, BEZEL_RIM, BEZEL_RIM, CIRCLE_SEGMENTS);

		// Subtle cardinal ticks at East, South, West.
		line(graphics, cx + radius - 3.6, cy, cx + radius - 0.8, cy, 0.55F, COMPASS_TICK);
		line(graphics, cx, cy + radius - 3.6, cx, cy + radius - 0.8, 0.55F, COMPASS_TICK);
		line(graphics, cx - radius + 0.8, cy, cx - radius + 3.6, cy, 0.55F, COMPASS_TICK);

		// Compact North badge at the top of the bezel.
		double nx = cx, ny = cy - radius - 0.4;
		fillCircle(graphics, nx, ny, 5.2, BEZEL, 24);
		drawRing(graphics, nx, ny, 4.5, 5.3, BEZEL_RIM, BEZEL_RIM, 24);
		graphics.flush();

		float nScale = 0.65F;
		int nw = font.width("N");
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(nx - (nw - 1) * 0.5 * nScale, ny - 3.5 * nScale, 0);
		pose.scale(nScale, nScale, 1F);
		graphics.drawString(font, "N", 0, 0, COMPASS_N, false);
		pose.popPose();
	}

	/** Draws the circular small map in the corner of the screen, for a player who is one to have it, and what a skier has kept. */
	public static void hud(GuiGraphics graphics, float partialTick) {
		Minecraft minecraft = Minecraft.getInstance();
		Player player = minecraft.player;
		if (player == null || minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen() || minecraft.screen instanceof MapScreen) {
			return;
		}
		int left = graphics.guiWidth() - SMALL - MARGIN, top = MARGIN + (player.getActiveEffects().isEmpty() ? 0 : BELOW);
		boolean showMap = wanted(player);
		if (showMap) {
			double x = Mth.lerp(partialTick, player.xo, player.getX()), z = Mth.lerp(partialTick, player.zo, player.getZ());
			double radius = SMALL / 2.0;
			double cx = left + radius, cy = top + radius;

			// Soft outer drop shadow, circular backdrop, and circular terrain in one immediate pass so HUD batching
			// mods can never draw the backdrop on top of the terrain. Fall back to WIDE if NEAR does not cover the disc.
			graphics.flush();
			drawDirectMinimapBackdrop(graphics, cx, cy, radius);
			if (!coversCircle(NEAR.map, x, z, radius / SMALL_ZOOM)) {
				drawCircle(graphics, WIDE, cx, cy, radius, x, z, SMALL_ZOOM);
			}
			drawCircle(graphics, NEAR, cx, cy, radius, x, z, SMALL_ZOOM);
			wayCircle(graphics, cx, cy, radius - 1.2, x, z, SMALL_ZOOM);
			graphics.flush();
			self(graphics, cx, cy, player.getViewYRot(partialTick));
			drawMinimapFrame(graphics, minecraft.font, cx, cy, radius);

			// Destination pin inside the circle, or directional rim beacon when off-map.
			if (RouteGuide.bound()) {
				double flagX = cx + (RouteGuide.thereX() - x) * SMALL_ZOOM;
				double flagY = cy + (RouteGuide.thereZ() - z) * SMALL_ZOOM;
				double[] clamped = new double[2];
				if (clampToCircle(flagX, flagY, cx, cy, radius - 3.5, clamped)) {
					drawDestinationRimMarker(graphics, cx, cy, radius + 0.8, Math.atan2(flagY - cy, flagX - cx));
				} else {
					drawDestinationMarker(graphics, flagX, flagY, 0.76F);
				}
			}
			top += SMALL + KEPT_UNDER;
		}
		RiderState state = RiderState.of(player);
		float kept = state.shown.stored(partialTick);
		if (kept >= KEPT_LEAST) {
			float charge = state.shown.charging(partialTick), carry = state.shown.carrying(partialTick);
			int barWidth = showMap ? KEPT_WIDTH : SMALL;
			int barLeft = showMap ? left + (SMALL - barWidth) / 2 : left;
			int fill = Math.max(1, Math.round(barWidth * Math.min(1, kept)));
			int colour = blend(blend(KEPT, KEPT_CHARGE, charge), KEPT_CARRY, carry);
			graphics.fill(barLeft - 1, top - 1, barLeft + barWidth + 1, top + KEPT_HIGH + 1, BEZEL);
			graphics.fill(barLeft, top, barLeft + barWidth, top + KEPT_HIGH, KEPT_TRACK);
			graphics.fill(barLeft, top, barLeft + fill, top + KEPT_HIGH, colour);
			if (carry > 0.1F) {
				int sheen = ((int) (Mth.clamp(carry, 0, 1) * 160) << 24) | (KEPT_GLINT & 0x00FFFFFF);
				graphics.fill(barLeft, top, barLeft + fill, top + 1, sheen);
			}
			if (charge > 0.1F) {
				int tip = Math.min(fill, 2);
				int glint = ((int) (Mth.clamp(charge, 0, 1) * 220) << 24) | (KEPT_GLINT & 0x00FFFFFF);
				graphics.fill(barLeft + fill - tip, top, barLeft + fill, top + KEPT_HIGH, glint);
			}
		}
	}

	private static int blend(int from, int to, float amount) {
		float t = Mth.clamp(amount, 0, 1);
		if (t <= 0) return from;
		if (t >= 1) return to;
		int a = Math.round(Mth.lerp(t, (from >>> 24) & 0xFF, (to >>> 24) & 0xFF));
		int r = Math.round(Mth.lerp(t, (from >>> 16) & 0xFF, (to >>> 16) & 0xFF));
		int g = Math.round(Mth.lerp(t, (from >>> 8) & 0xFF, (to >>> 8) & 0xFF));
		int b = Math.round(Mth.lerp(t, from & 0xFF, to & 0xFF));
		return (a << 24) | (r << 16) | (g << 8) | b;
	}
}
