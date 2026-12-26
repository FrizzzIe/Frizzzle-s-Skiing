package dev.ski.map;

import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.network.MapPayload;
import org.jetbrains.annotations.Nullable;

/** One worker slice or immutable patch in flight, with the centre of the map sampled first. */
public final class MapStream {
	static final int TILE = 16;
	private static final int MAX_IN_FLIGHT = 8;
	private static final int WINDOW_STRIDE = 6144, WINDOW_SUPPORT = 3584;
	private static final int MAX_CONCURRENT_WINDOW_BAKES = 2;
	private static final ExecutorService MAP_WORKERS = Executors.newFixedThreadPool(
			Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)),
			new java.util.concurrent.ThreadFactory() {
				private final AtomicInteger next = new AtomicInteger(1);
				@Override
				public Thread newThread(Runnable task) {
					Thread t = new Thread(task, "Ski map predictor-" + next.getAndIncrement());
					t.setDaemon(true);
					t.setPriority(Thread.NORM_PRIORITY - 1);
					return t;
				}
			});

	private MapStream() {}

	public static int tileSize(int side) {
		return side <= 65 ? 16 : side <= 257 ? 32 : 64;
	}

	/** Legacy lockstep 16×16 predictor retained for deterministic slice tests. */
	public static CompletableFuture<MapPayload> predict(Ground ground, Guess guess,
			Executor worker, Executor owner, Consumer<MapPayload> publish, BooleanSupplier cancelled) {
		CompletableFuture<MapPayload> result = new CompletableFuture<>();
		boolean[] observed = new boolean[ground.kind.length];
		for (int cell = 0; cell < observed.length; cell++) observed[cell] = ground.kind[cell] != Route.UNSEEN;
		int across = (ground.side + TILE - 1) / TILE;
		int[] order = spiralOrder(ground.side, TILE, null);
		Runnable sampling = new Runnable() {
			int tile, cursor;
			@Override public void run() {
				if (cancelled.getAsBoolean()) { result.cancel(false); return; }
				try {
					if (tile == order.length) { result.complete(MapPayload.of(ground, observed)); return; }
					int x0 = order[tile] % across * TILE, z0 = order[tile] / across * TILE;
					int width = Math.min(TILE, ground.side - x0), height = Math.min(TILE, ground.side - z0);
					long deadline = System.nanoTime() + 4_000_000L;
					do {
						if (cancelled.getAsBoolean()) { result.cancel(false); return; }
						int x = x0 + cursor % width, z = z0 + cursor / width, cell = x + z * ground.side;
						guess.at(ground, cell, ground.fromX + x * ground.scale + ground.scale / 2,
								ground.fromZ + z * ground.scale + ground.scale / 2);
						cursor++;
					} while (cursor < width * height && System.nanoTime() < deadline);
					if (cursor < width * height) { worker.execute(this); return; }
					MapPayload patch = MapPayload.ofRegion(ground, observed, x0, z0, width, height);
					tile++;
					cursor = 0;
					// Wait for delivery on the owning thread before scheduling another tile.
					owner.execute(() -> {
						if (cancelled.getAsBoolean()) { result.cancel(false); return; }
						try { publish.accept(patch); worker.execute(this); }
						catch (RuntimeException failure) { result.completeExceptionally(failure); }
					});
				} catch (RuntimeException failure) { result.completeExceptionally(failure); }
			}
		};
		worker.execute(sampling);
		return result;
	}

	/**
	 * Bounded parallel server streaming:
	 * <ol>
	 *   <li><b>Stage 1 (instant)</b>: samples all requested tiles in parallel from the centre outward,
	 *       rendering hot windows and 64 m summaries exactly and unready/out-of-reach windows via instant
	 *       macro preview.</li>
	 *   <li><b>Stage 2 (background exact upgrade)</b>: asynchronously bakes cold windows within
	 *       {@link Guess#exactReach()} with bounded concurrency and re-streams only overlapping tiles as each completes.</li>
	 * </ol>
	 */
	public static CompletableFuture<MapPayload> stream(Ground ground, Guess guess, @Nullable byte[] missingMask,
			Executor owner, Consumer<MapPayload> publish, BooleanSupplier cancelled) {
		CompletableFuture<MapPayload> result = new CompletableFuture<>();
		boolean[] observed = new boolean[ground.kind.length];
		for (int cell = 0; cell < observed.length; cell++) observed[cell] = ground.kind[cell] != Route.UNSEEN;
		boolean[] preview = new boolean[ground.kind.length];
		int tile = tileSize(ground.side);
		int across = (ground.side + tile - 1) / tile;
		int[] order = spiralOrder(ground.side, tile, missingMask);
		if (order.length == 0) {
			result.complete(MapPayload.of(ground, observed));
			return result;
		}

		ConcurrentLinkedQueue<MapPayload> outQueue = new ConcurrentLinkedQueue<>();
		AtomicBoolean drainScheduled = new AtomicBoolean();
		Semaphore inFlight = new Semaphore(MAX_IN_FLIGHT);
		Runnable[] drainRef = new Runnable[1];
		drainRef[0] = () -> {
			drainScheduled.set(false);
			if (cancelled.getAsBoolean()) {
				while (outQueue.poll() != null) inFlight.release();
				result.cancel(false);
				return;
			}
			MapPayload patch;
			while ((patch = outQueue.poll()) != null) {
				inFlight.release();
				if (cancelled.getAsBoolean()) {
					while (outQueue.poll() != null) inFlight.release();
					result.cancel(false);
					return;
				}
				try {
					publish.accept(patch);
				} catch (RuntimeException failure) {
					result.completeExceptionally(failure);
					return;
				}
			}
			if (!outQueue.isEmpty() && drainScheduled.compareAndSet(false, true)) {
				owner.execute(drainRef[0]);
			}
		};

		Consumer<MapPayload> enqueuePatch = patch -> {
			boolean acquired = false;
			while (!cancelled.getAsBoolean() && !result.isDone()) {
				try {
					if (inFlight.tryAcquire(20, TimeUnit.MILLISECONDS)) {
						acquired = true;
						break;
					}
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					return;
				}
			}
			if (cancelled.getAsBoolean() || result.isDone()) {
				if (acquired) inFlight.release();
				return;
			}
			outQueue.add(patch);
			if (drainScheduled.compareAndSet(false, true)) {
				owner.execute(drainRef[0]);
			}
		};

		Runnable finishWhenDrained = () -> owner.execute(() -> {
			drainRef[0].run();
			if (!result.isDone() && !cancelled.getAsBoolean()) {
				result.complete(MapPayload.of(ground, observed));
			} else if (cancelled.getAsBoolean()) {
				result.cancel(false);
			}
		});

		AtomicInteger remaining1 = new AtomicInteger(order.length);
		for (int t : order) {
			MAP_WORKERS.execute(() -> {
				if (cancelled.getAsBoolean() || result.isDone()) {
					result.cancel(false);
					return;
				}
				try {
					int x0 = t % across * tile, z0 = t / across * tile;
					int width = Math.min(tile, ground.side - x0), height = Math.min(tile, ground.side - z0);
					sampleTileRegion(ground, guess, observed, preview, x0, z0, width, height, true);
					if (cancelled.getAsBoolean()) { result.cancel(false); return; }
					enqueuePatch.accept(MapPayload.ofRegion(ground, observed, preview, x0, z0, width, height));
					if (remaining1.decrementAndGet() == 0 && !cancelled.getAsBoolean() && !result.isDone()) {
						startStage2(ground, guess, observed, preview, order, tile, across, enqueuePatch, finishWhenDrained, result, cancelled);
					}
				} catch (Throwable failure) {
					result.completeExceptionally(failure);
				}
			});
		}
		return result;
	}

	private static void startStage2(Ground ground, Guess guess, boolean[] observed, boolean[] preview,
			int[] order, int tile, int across, Consumer<MapPayload> enqueuePatch, Runnable finishWhenDrained,
			CompletableFuture<MapPayload> result, BooleanSupplier cancelled) {
		int minX = ground.fromX, minZ = ground.fromZ;
		int maxX = ground.fromX + (ground.side - 1) * ground.scale;
		int maxZ = ground.fromZ + (ground.side - 1) * ground.scale;
		int[] missing = guess.missingWindows(minX, minZ, maxX, maxZ);
		int windowCount = missing.length / 2;
		if (windowCount == 0 || cancelled.getAsBoolean()) {
			finishWhenDrained.run();
			return;
		}
		Object[] tileLocks = new Object[across * across];
		for (int t : order) tileLocks[t] = new Object();
		AtomicInteger nextWindow = new AtomicInteger();
		AtomicInteger pendingWindows = new AtomicInteger(windowCount);
		Runnable[] launchNext = new Runnable[1];
		launchNext[0] = () -> {
			if (cancelled.getAsBoolean() || result.isDone()) {
				result.cancel(false);
				return;
			}
			int idx = nextWindow.getAndIncrement();
			if (idx >= windowCount) return;
			int wx = missing[idx * 2], wz = missing[idx * 2 + 1];
			guess.prepareWindowAsync(wx, wz).whenCompleteAsync((ignored, err) -> {
				if (cancelled.getAsBoolean() || result.isDone()) {
					result.cancel(false);
					return;
				}
				if (err == null) {
					long wMinX = (long) wx * WINDOW_STRIDE - WINDOW_SUPPORT, wMaxX = (long) wx * WINDOW_STRIDE + WINDOW_SUPPORT;
					long wMinZ = (long) wz * WINDOW_STRIDE - WINDOW_SUPPORT, wMaxZ = (long) wz * WINDOW_STRIDE + WINDOW_SUPPORT;
					for (int t : order) {
						if (cancelled.getAsBoolean() || result.isDone()) break;
						int x0 = t % across * tile, z0 = t / across * tile;
						int width = Math.min(tile, ground.side - x0), height = Math.min(tile, ground.side - z0);
						long tMinX = ground.fromX + (long) x0 * ground.scale;
						long tMaxX = ground.fromX + (long) (x0 + width - 1) * ground.scale + ground.scale;
						long tMinZ = ground.fromZ + (long) z0 * ground.scale;
						long tMaxZ = ground.fromZ + (long) (z0 + height - 1) * ground.scale + ground.scale;
						if (tMaxX < wMinX || tMinX > wMaxX || tMaxZ < wMinZ || tMinZ > wMaxZ) continue;
						MapPayload patch = null;
						synchronized (tileLocks[t]) {
							if (!cancelled.getAsBoolean() && !result.isDone()
									&& hasPreview(preview, x0, z0, width, height, ground.side)) {
								int upgraded = sampleTileRegion(ground, guess, observed, preview, x0, z0, width, height, false);
								if (upgraded > 0 && !cancelled.getAsBoolean()) {
									patch = MapPayload.ofRegion(ground, observed, preview, x0, z0, width, height);
								}
							}
						}
						if (patch != null && !cancelled.getAsBoolean()) {
							enqueuePatch.accept(patch);
						}
					}
				}
				if (pendingWindows.decrementAndGet() == 0) {
					finishWhenDrained.run();
				} else {
					launchNext[0].run();
				}
			}, MAP_WORKERS);
		};
		int initial = Math.min(MAX_CONCURRENT_WINDOW_BAKES, windowCount);
		for (int i = 0; i < initial; i++) launchNext[0].run();
	}

	private static boolean hasPreview(boolean[] preview, int x0, int z0, int width, int height, int stride) {
		for (int z = 0; z < height; z++) {
			int row = x0 + (z0 + z) * stride;
			for (int x = 0; x < width; x++) {
				if (preview[row + x]) return true;
			}
		}
		return false;
	}

	private static int sampleTileRegion(Ground ground, Guess guess, boolean[] observed, boolean[] preview,
			int x0, int z0, int width, int height, boolean allowMacro) {
		int prevCount = allowMacro ? 0 : countPreview(preview, x0, z0, width, height, ground.side);
		if (!guess.sampleTile(ground, x0, z0, width, height, allowMacro, preview)) {
			int half = ground.scale / 2;
			for (int z = 0; z < height; z++) {
				int wz = ground.fromZ + (z0 + z) * ground.scale + half;
				int row = x0 + (z0 + z) * ground.side;
				for (int x = 0; x < width; x++) {
					int cell = row + x;
					if (!observed[cell]) {
						guess.at(ground, cell, ground.fromX + (x0 + x) * ground.scale + half, wz);
						if (ground.kind[cell] != Route.UNSEEN) preview[cell] = false;
					}
				}
			}
		}
		if (allowMacro) return width * height;
		return Math.max(0, prevCount - countPreview(preview, x0, z0, width, height, ground.side));
	}

	private static int countPreview(boolean[] preview, int x0, int z0, int width, int height, int stride) {
		int n = 0;
		for (int z = 0; z < height; z++) {
			int row = x0 + (z0 + z) * stride;
			for (int x = 0; x < width; x++) if (preview[row + x]) n++;
		}
		return n;
	}

	private static int[] spiralOrder(int side, int tile, @Nullable byte[] missingMask) {
		int across = (side + tile - 1) / tile;
		IntStream stream = IntStream.range(0, across * across);
		if (missingMask != null) {
			stream = stream.filter(t -> {
				int byteIdx = t >> 3;
				return byteIdx < missingMask.length && (missingMask[byteIdx] & (1 << (t & 7))) != 0;
			});
		}
		return stream.boxed().sorted(Comparator.comparingDouble(t -> {
			double x = t % across * tile + Math.min(tile, side - t % across * tile) / 2.0 - side / 2.0;
			double z = t / across * tile + Math.min(tile, side - t / across * tile) / 2.0 - side / 2.0;
			return x * x + z * z;
		})).mapToInt(Integer::intValue).toArray();
	}
}
