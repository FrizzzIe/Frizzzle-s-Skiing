package dev.ski.map;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.core.terrain.Surface;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPartPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.MapStreamAskPayload;
import dev.ski.compat.tellus.TellusPrediction;
import dev.ski.compat.tellus.TellusPredictionTest;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MapStreamTest {
	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	@Test void publishesCentreBeforeFullMapAndWaitsForDeliveryBeforeSchedulingMore() {
		Ground ground = new Ground(-19, -7, 32, 1);
		AtomicInteger calls = new AtomicInteger();
		Guess guess = constant(calls);
		Queue<Runnable> worker = new ArrayDeque<>(), owner = new ArrayDeque<>();
		List<MapPayload> parts = new ArrayList<>();
		var result = MapStream.predict(ground, guess, worker::add, owner::add, parts::add, () -> false);
		assertEquals(0, calls.get(), "Caller must not sample on the world thread");
		while (owner.isEmpty()) worker.remove().run();
		assertFalse(result.isDone());
		assertEquals(256, calls.get());
		assertTrue(worker.isEmpty(), "No next tile may be queued before delivery");
		owner.remove().run();
		assertEquals(1, parts.size());
		assertEquals(ground.fromX + 32, parts.getFirst().fromX());
		assertEquals(ground.fromZ + 32, parts.getFirst().fromZ());
		assertEquals(1, worker.size());
		assertTrue(calls.get() < ground.kind.length, "First patch must precede the remaining samples");
		pump(worker, owner);
		assertEquals(ground.kind.length, calls.get());
		assertTrue(result.isDone());
	}

	@Test void everyFineCellSurvivesStreamingIncludingEdgesNegativeCoordinatesAndObservations() throws Exception {
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			MapAskPayload area = MapAskPayload.aligned(-19, -7, scale, 16);
			Ground ground = new Ground(area.x(), area.z(), area.half() * scale, scale);
			ground.kind[0] = Route.TREE;
			ground.height[0] = 217.5F;
			ground.surface[0] = (byte) Surface.ICE.ordinal();
			var generator = new TellusPredictionTest.Gullies();
			var guess = new TellusPrediction(generator, -64, 320);
			Queue<Runnable> worker = new ArrayDeque<>(), owner = new ArrayDeque<>();
			List<MapPayload> parts = new ArrayList<>();
			var result = MapStream.predict(ground, guess, worker::add, owner::add, parts::add, () -> false);
			pump(worker, owner);
			MapPayload full = result.join();
			assertEquals(ground.kind.length - 1, generator.calls.get());
			boolean[] visited = new boolean[ground.kind.length];
			for (MapPayload part : parts) {
				assertTrue(area.contains(part));
				assertTrue(part.side() <= MapStream.TILE);
				for (int cell = 0; cell < part.land().length; cell++) {
					if (!part.seen(cell)) continue;
					int x = part.fromX() + cell % part.side() * scale + scale / 2;
					int z = part.fromZ() + cell / part.side() * scale + scale / 2;
					int source = ground.at(x, z);
					assertFalse(visited[source]);
					visited[source] = true;
					assertEquals(full.height()[source], part.height()[cell]);
					assertEquals(full.land()[source], part.land()[cell]);
					assertEquals(source == 0, part.observed(cell));
					assertEquals(source == 0 ? 217.5F : x == 17 && z == 19 ? 81 : 101, part.height(cell));
				}
			}
			for (boolean seen : visited) assertTrue(seen);
		}
	}

	@Test void cancellationStopsWithinTileAndDiscardsQueuedPatch() {
		for (boolean duringSample : new boolean[] {false, true}) {
			var ground = new Ground(0, 0, 32, 1);
			AtomicBoolean cancelled = new AtomicBoolean();
			AtomicInteger calls = new AtomicInteger();
			var delegate = constant(calls);
			var guess = new Guess() {
				@Override public void at(Ground country, int cell, int x, int z) {
					delegate.at(country, cell, x, z);
					if (duringSample && calls.get() == 7) cancelled.set(true);
				}
			};
			Queue<Runnable> worker = new ArrayDeque<>(), owner = new ArrayDeque<>();
			List<MapPayload> parts = new ArrayList<>();
			var result = MapStream.predict(ground, guess, worker::add, owner::add, parts::add, cancelled::get);
			if (duringSample) pump(worker, owner);
			else {
				while (owner.isEmpty()) worker.remove().run();
				cancelled.set(true);
				pump(worker, owner);
			}
			assertTrue(result.isCancelled());
			assertEquals(duringSample ? 7 : 256, calls.get());
			assertTrue(parts.isEmpty());
			assertTrue(worker.isEmpty());
		}
	}

	@Test void codecRoundTripsProgressCompletionAndCancellationAndRejectsStaleOrOutOfAreaPatches() {
		MapAskPayload area = MapAskPayload.aligned(-19, -7, 2, 16);
		Ground ground = new Ground(area.x(), area.z(), 32, 2);
		ground.kind[0] = Route.OPEN;
		ground.height[0] = 100.5F;
		MapPayload patch = MapPayload.ofRegion(ground, new boolean[ground.kind.length], 0, 0, 16, 16);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			for (var request : new MapStreamAskPayload[] {new MapStreamAskPayload(9, area), new MapStreamAskPayload(9, null)}) {
				MapStreamAskPayload.CODEC.encode(buffer, request);
				assertEquals(request, MapStreamAskPayload.CODEC.decode(buffer));
			}
			for (var part : new MapPartPayload[] {new MapPartPayload(9, patch), new MapPartPayload(9, null)}) {
				MapPartPayload.CODEC.encode(buffer, part);
				var decoded = MapPartPayload.CODEC.decode(buffer);
				assertTrue(decoded.matches(9, area));
				assertFalse(decoded.matches(10, area));
				assertFalse(decoded.matches(9, null));
				if (part.patch() != null) {
					assertArrayEquals(part.patch().height(), decoded.patch().height());
					assertArrayEquals(part.patch().land(), decoded.patch().land());
				}
			}
			var outside = new MapPayload(patch.fromX() - 2, patch.fromZ(), 2, patch.side(), patch.height(), patch.land());
			assertFalse(new MapPartPayload(9, outside).matches(9, area));
			MapPayload edge = MapPayload.ofRegion(ground, new boolean[ground.kind.length], 32, 0, 1, 16);
			assertTrue(area.contains(edge), "Unknown padding past the edge is harmless");
			edge.land()[1] = Route.OPEN;
			assertFalse(area.contains(edge), "Known padding past the edge must be rejected");
			assertThrows(IllegalArgumentException.class, () -> new MapStreamAskPayload(0, area));
			assertThrows(IllegalArgumentException.class, () -> new MapPartPayload(-1, null));
			var masked = new MapStreamAskPayload(10, area, new byte[] {0x05});
			MapStreamAskPayload.CODEC.encode(buffer, masked);
			assertEquals(masked, MapStreamAskPayload.CODEC.decode(buffer));
		} finally { buffer.release(); }
	}

	@Test void parallelStreamSupportsMissingMaskAndTwoStagePreviewToExactUpgrade() {
		Ground ground = new Ground(0, 0, 256, 4);
		AtomicBoolean windowReady = new AtomicBoolean();
		Guess twoStage = new Guess() {
			@Override public boolean exact() { return true; }
			@Override public void at(Ground c, int cell, int x, int z) {
				c.height[cell] = 100;
				c.kind[cell] = Route.OPEN;
			}
			@Override public boolean sampleTile(Ground c, int x0, int z0, int width, int height, boolean allowMacro, boolean[] preview) {
				boolean ready = windowReady.get();
				if (!ready && !allowMacro) return true;
				for (int z = 0; z < height; z++) {
					int row = x0 + (z0 + z) * c.side;
					for (int x = 0; x < width; x++) {
						int cell = row + x;
						if (c.kind[cell] != Route.UNSEEN && (preview == null || !preview[cell])) continue;
						c.height[cell] = ready ? 222 : 111;
						c.kind[cell] = Route.OPEN;
						if (preview != null) preview[cell] = !ready;
					}
				}
				return true;
			}
			@Override public int[] missingWindows(int minX, int minZ, int maxX, int maxZ) {
				return windowReady.get() ? new int[0] : new int[] {0, 0};
			}
			@Override public java.util.concurrent.CompletableFuture<Void> prepareWindowAsync(int wx, int wz) {
				return java.util.concurrent.CompletableFuture.runAsync(() -> windowReady.set(true));
			}
		};
		List<MapPayload> patches = new java.util.concurrent.CopyOnWriteArrayList<>();
		var done = MapStream.stream(ground, twoStage, new byte[] {0x01}, Runnable::run, patches::add, () -> false);
		MapPayload full = done.join();
		// Only tile 0 was requested by missingMask (0x01); first preview patch + upgraded exact patch -> 2 patches.
		assertEquals(2, patches.size());
		assertTrue(patches.getFirst().preview(0));
		assertEquals(111F, patches.getFirst().height(0));
		assertFalse(patches.getLast().preview(0));
		assertEquals(222F, patches.getLast().height(0));
		assertEquals(222F, full.height(0));
	}

	@Test void parallelStreamSerializesOverlappingStage2WindowUpgradesAndCancelsCleanly() {
		Ground ground = new Ground(0, 0, 256, 4);
		AtomicInteger concurrentTileSamples = new AtomicInteger();
		AtomicInteger maxConcurrent = new AtomicInteger();
		AtomicBoolean ready = new AtomicBoolean();
		Guess overlapping = new Guess() {
			@Override public boolean exact() { return true; }
			@Override public void at(Ground c, int cell, int x, int z) {
				c.height[cell] = 100;
				c.kind[cell] = Route.OPEN;
			}
			@Override public boolean sampleTile(Ground c, int x0, int z0, int width, int height, boolean allowMacro, boolean[] preview) {
				if (!allowMacro) {
					int active = concurrentTileSamples.incrementAndGet();
					maxConcurrent.accumulateAndGet(active, Math::max);
					try {
						Thread.sleep(5);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					} finally {
						concurrentTileSamples.decrementAndGet();
					}
				}
				boolean r = ready.get();
				if (!r && !allowMacro) return true;
				for (int z = 0; z < height; z++) {
					int row = x0 + (z0 + z) * c.side;
					for (int x = 0; x < width; x++) {
						int cell = row + x;
						if (c.kind[cell] != Route.UNSEEN && (preview == null || !preview[cell])) continue;
						c.height[cell] = r ? 250 : 110;
						c.kind[cell] = Route.OPEN;
						if (preview != null) preview[cell] = !r;
					}
				}
				return true;
			}
			@Override public int[] missingWindows(int minX, int minZ, int maxX, int maxZ) {
				// Two overlapping windows that both cover tile 0 around (0, 0).
				return new int[] {0, 0, 0, 0};
			}
			@Override public java.util.concurrent.CompletableFuture<Void> prepareWindowAsync(int wx, int wz) {
				return java.util.concurrent.CompletableFuture.runAsync(() -> ready.set(true));
			}
		};
		List<MapPayload> patches = new java.util.concurrent.CopyOnWriteArrayList<>();
		var done = MapStream.stream(ground, overlapping, new byte[] {0x01}, Runnable::run, patches::add, () -> false);
		MapPayload full = done.join();
		assertEquals(1, maxConcurrent.get(), "Same tile must never be upgraded concurrently across overlapping windows");
		assertEquals(250F, full.height(0));

		// Verify immediate cancellation completes cleanly as cancelled.
		AtomicBoolean cancelled = new AtomicBoolean(true);
		var cancelledFuture = MapStream.stream(new Ground(0, 0, 256, 4), overlapping, new byte[] {0x01}, Runnable::run, p -> {}, cancelled::get);
		assertThrows(java.util.concurrent.CancellationException.class, cancelledFuture::join);
		assertTrue(cancelledFuture.isCancelled());
	}

	private static Guess constant(AtomicInteger calls) {
		return new Guess() {
			@Override public void at(Ground ground, int cell, int x, int z) {
				calls.incrementAndGet();
				ground.height[cell] = 101;
				ground.kind[cell] = Route.OPEN;
			}
		};
	}
	private static void pump(Queue<Runnable> worker, Queue<Runnable> owner) {
		int limit = 10000;
		while (!worker.isEmpty() || !owner.isEmpty()) {
			assertTrue(--limit > 0);
			assertTrue(worker.size() <= 1);
			assertTrue(owner.size() <= 1);
			if (!worker.isEmpty()) worker.remove().run();
			if (!owner.isEmpty()) owner.remove().run();
		}
	}
}
