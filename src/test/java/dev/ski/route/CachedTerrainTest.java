package dev.ski.route;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Route;
import dev.ski.core.route.RouteFinder;
import dev.ski.core.terrain.Surface;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.PlanTerrainAskPayload;
import dev.ski.network.PlanTerrainPayload;
import dev.ski.core.terrain.TerrainSource;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class CachedTerrainTest {
	private static TerrainSource.Sample snow(int x, int z, int scale) {
		return new TerrainSource.Sample(200 - z / 2F, TerrainSource.Kind.OPEN, Surface.SNOW, scale);
	}

	@Test void tiledSamplingVisitsEveryNegativeCoordinateOnceAtAllScales() {
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			Ground ground = new Ground(-37, -63, 32 * scale, scale);
			Set<String> points = new HashSet<>();
			boolean[] cached = ground.cached((x, z, s) -> {
				assertTrue(points.add(x + ":" + z));
				return snow(x, z, s);
			}, () -> false);
			assertEquals(ground.side * ground.side, points.size());
			for (int cell = 0; cell < cached.length; cell++) {
				assertTrue(cached[cell]);
				assertEquals(200 - (ground.fromZ + cell / ground.side * scale + scale / 2) / 2F, ground.height[cell]);
			}
		}
	}

	@Test void liveSamplesWinAndCoarserOrMissingColumnsStayUnknown() {
		Ground ground = new Ground(0, 0, 8, 2);
		int live = ground.at(0, 0);
		ground.kind[live] = Route.OPEN;
		ground.height[live] = 123.125F;
		ground.cached((x, z, scale) -> new TerrainSource.Sample(333, TerrainSource.Kind.TREE, Surface.ICE, 4), () -> false);
		assertEquals(123.125F, ground.height[live]);
		for (int cell = 0; cell < ground.kind.length; cell++) if (cell != live) assertEquals(Route.UNSEEN, ground.kind[cell]);
		boolean[] cached = ground.cached((x, z, scale) -> new TerrainSource.Sample(222, TerrainSource.Kind.TREE, Surface.SNOW, 1), () -> false);
		assertFalse(cached[live]);
		assertEquals(Route.WOODED, ground.kind[0]);
	}

	@Test void serverPredictionFillsGapsAndLiveServerDataRefreshesSavedColumns() {
		Ground ground = new Ground(-8, -8, 16, 2);
		ground.height[0] = 123.125F;
		ground.kind[0] = Route.OPEN;
		boolean[] saved = ground.cached((x, z, scale) -> x < -8 ? snow(x, z, 1) : null, () -> false);
		Ground server = new Ground(-8, -8, 16, 2);
		java.util.Arrays.fill(server.kind, Route.OPEN);
		java.util.Arrays.fill(server.height, 90);
		java.util.Arrays.fill(server.surface, (byte) Surface.GRASS.ordinal());
		RemoteSearch.fill(ground, MapPayload.of(server, new boolean[server.kind.length]), saved);
		assertEquals(123.125F, ground.height[0]);
		for (int cell = 1; cell < saved.length; cell++) {
			assertEquals(saved[cell] ? 200 - (ground.fromZ + cell / ground.side * 2 + 1) / 2F : 90, ground.height[cell]);
		}
		RemoteSearch.fill(ground, MapPayload.of(server), saved);
		assertEquals(123.125F, ground.height[0]);
		for (int cell = 1; cell < saved.length; cell++) if (saved[cell]) assertEquals(90, ground.height[cell]);
	}

	@Test void cachedGroundActuallyDrivesThePlannerAndKeepsWaterBlocked() {
		Ground ground = new Ground(0, 0, 96, 2);
		ground.cached((x, z, scale) -> z >= 30 && z <= 40 && x < 12
				? new TerrainSource.Sample(190, TerrainSource.Kind.WET, Surface.NONE, 1) : snow(x, z, 1), () -> false);
		Route route = RouteFinder.find(ground, 0, 200, 0, 0, null, Route.Wish.to(Route.GENTLE, 0, 80));
		assertNotNull(route);
		assertFalse(route.lost);
		for (int point = 0; point < route.size; point++) assertNotEquals(Route.WET, ground.kind[ground.at(route.x[point], route.z[point])]);
		assertTrue(java.util.Arrays.stream(route.x).anyMatch(x -> x >= 12));
	}

	@Test void cancellationStopsReadingAndClosesAnUnstartedJob() {
		AtomicInteger reads = new AtomicInteger(), closes = new AtomicInteger();
		TerrainSource source = new TerrainSource() {
			public Sample at(int x, int z, int scale) { reads.incrementAndGet(); return snow(x, z, 1); }
			public void close() { closes.incrementAndGet(); }
		};
		Ground ground = new Ground(0, 0, 16, 2);
		ground.cached(source, () -> true);
		assertEquals(0, reads.get());
		RemoteSearch job = new RemoteSearch(-33, 200, -17, 0, 4096, Route.Wish.down(Route.GENTLE), source);
		assertEquals(513, 2 * job.area().half() + 1);
		assertEquals(16, job.area().scale());
		job.cancel(); job.cancel();
		assertEquals(1, closes.get());
	}

	@Test void cachedSurfaceBitsAndRouteTerrainPacketRoundTrip() {
		Ground ground = new Ground(-19, -7, 32, 2);
		boolean[] cached = ground.cached((x, z, scale) -> new TerrainSource.Sample(-60.25F, TerrainSource.Kind.OPEN,
				Surface.values()[Math.floorMod(x, 5)], 1), () -> false);
		MapPayload map = MapPayload.of(ground, new boolean[cached.length], cached);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			PlanTerrainPayload.CODEC.encode(buffer, new PlanTerrainPayload(71, map));
			PlanTerrainPayload restored = PlanTerrainPayload.CODEC.decode(buffer);
			assertEquals(71, restored.request());
			for (int cell = 0; cell < cached.length; cell++) {
				assertTrue(restored.map().cached(cell));
				assertFalse(restored.map().observed(cell));
				assertEquals(map.surface(cell), restored.map().surface(cell));
			}
		} finally { buffer.release(); }
	}

	@Test void terrainRequestsRejectExcessiveAreasAndFarAwayCentres() {
		assertTrue(PlanTerrainAskPayload.valid(new MapAskPayload(-100, -200, 16, 256), -100, -200));
		assertTrue(PlanTerrainAskPayload.valid(new MapAskPayload(0, 0, 32, 256), 0, 0));
		assertFalse(PlanTerrainAskPayload.valid(new MapAskPayload(0, 0, 64, 256), 0, 0));
		assertFalse(PlanTerrainAskPayload.valid(new MapAskPayload(5000, 0, 2, 80), 0, 0));
		assertFalse(PlanTerrainAskPayload.valid(new MapAskPayload(Integer.MIN_VALUE, 0, 2, 80), 0, 0));
	}

	@Test void worstCaseTerrainPacketFitsAndOversizedArraysAreRejectedBeforeAllocation() {
		short[] heights = new short[513 * 513];
		byte[] land = new byte[heights.length];
		for (int cell = 0; cell < heights.length; cell++) heights[cell] = cell % 2 == 0 ? Short.MIN_VALUE : Short.MAX_VALUE;
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			PlanTerrainPayload.CODEC.encode(buffer, new PlanTerrainPayload(19, new MapPayload(-4096, -4096, 16, 513, heights, land)));
			assertTrue(buffer.readableBytes() < 1 << 20);
			assertArrayEquals(heights, PlanTerrainPayload.CODEC.decode(buffer).map().height());
			buffer.clear();
			buffer.writeInt(19).writeInt(0).writeInt(0).writeVarInt(16).writeVarInt(Integer.MAX_VALUE);
			assertThrows(io.netty.handler.codec.DecoderException.class, () -> PlanTerrainPayload.CODEC.decode(buffer));
		} finally { buffer.release(); }
	}
}
