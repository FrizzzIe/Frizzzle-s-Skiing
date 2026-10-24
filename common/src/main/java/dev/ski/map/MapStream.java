package dev.ski.map;

import java.util.Comparator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.network.MapPayload;

/** One worker slice or immutable patch in flight, with the centre of the map sampled first. */
public final class MapStream {
	static final int TILE = 16;
	private MapStream() {}

	public static CompletableFuture<MapPayload> predict(Ground ground, Guess guess,
			Executor worker, Executor owner, Consumer<MapPayload> publish, BooleanSupplier cancelled) {
		CompletableFuture<MapPayload> result = new CompletableFuture<>();
		boolean[] observed = new boolean[ground.kind.length];
		for (int cell = 0; cell < observed.length; cell++) observed[cell] = ground.kind[cell] != Route.UNSEEN;
		int across = (ground.side + TILE - 1) / TILE;
		int[] order = IntStream.range(0, across * across).boxed().sorted(Comparator.comparingDouble(tile -> {
			double x = tile % across * TILE + Math.min(TILE, ground.side - tile % across * TILE) / 2.0 - ground.side / 2.0;
			double z = tile / across * TILE + Math.min(TILE, ground.side - tile / across * TILE) / 2.0 - ground.side / 2.0;
			return x * x + z * z;
		})).mapToInt(Integer::intValue).toArray();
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
}
