package dev.ski.network;

import dev.ski.core.route.Ground;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class MapPayloadTest {
	@Test
	void chunkSnapshotsPreserveEveryObservationAndNeverInventEdgeCells() {
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			Ground ground = new Ground(-19, -7, 16 * scale, scale);
			for (int cell = 0; cell < ground.kind.length; cell++) {
				ground.height[cell] = (cell % 768 - 128) / 2F;
				ground.kind[cell] = (byte) (cell % 5);
				ground.surface[cell] = (byte) (cell % 5);
			}
			MapPayload full = MapPayload.of(ground);
			boolean[] visited = new boolean[ground.kind.length];
			for (int z = ground.fromZ >> 4; z <= (ground.fromZ + ground.side * scale - 1) >> 4; z++) {
				for (int x = ground.fromX >> 4; x <= (ground.fromX + ground.side * scale - 1) >> 4; x++) {
					MapPayload part = MapPayload.ofChunk(ground, x, z);
					if (part == null) continue;
					for (int cell = 0; cell < part.land().length; cell++) {
						if (!part.seen(cell)) continue;
						int worldX = part.fromX() + cell % part.side() * scale + scale / 2;
						int worldZ = part.fromZ() + cell / part.side() * scale + scale / 2;
						assertEquals(x, worldX >> 4);
						assertEquals(z, worldZ >> 4);
						int source = ground.at(worldX, worldZ);
						assertFalse(visited[source], "Each observation must be published once");
						visited[source] = true;
						assertTrue(part.observed(cell));
						assertEquals(full.height()[source], part.height()[cell]);
						assertEquals(full.land()[source], part.land()[cell]);
					}
				}
			}
			for (int cell = 0; cell < visited.length; cell++) assertEquals(full.seen(cell), visited[cell]);
		}
	}

	@Test
	void codecPreservesObservedAndPredictedCellsAndLegacySurfaceColours() {
		Ground ground = new Ground(-200, 100, 1, 1);
		boolean[] observed = new boolean[ground.kind.length];
		boolean[] preview = new boolean[ground.kind.length];
		for (int i = 0; i < ground.kind.length; i++) {
			ground.height[i] = i % 2 == 0 ? -60.5F : 319.5F;
			ground.kind[i] = (byte) (i % 5);
			ground.surface[i] = (byte) (i % 5);
			observed[i] = i % 2 == 0;
			preview[i] = i == 1;
		}
		MapPayload original = MapPayload.ofRegion(ground, observed, preview, 0, 0, ground.side, ground.side);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			MapPayload.CODEC.encode(buffer, original);
			MapPayload decoded = MapPayload.CODEC.decode(buffer);
			assertArrayEquals(original.height(), decoded.height());
			assertArrayEquals(original.land(), decoded.land());
			for (int i = 0; i < ground.kind.length; i++) {
				assertEquals(observed[i] && decoded.seen(i), decoded.observed(i));
				assertEquals(preview[i] && decoded.seen(i), decoded.preview(i));
				assertEquals(ground.surface[i], decoded.surface(i).ordinal());
				assertEquals(ground.surface[i], Math.floorMod(decoded.land()[i] >> 3, 5));
			}
		} finally {
			buffer.release();
		}
	}

	@Test
	void alignsNegativeCoordinatesAndRejectsStaleRepliesFromAnotherPosition() {
		MapAskPayload request = MapAskPayload.aligned(-1, -101, 8, 16);
		Ground ground = new Ground(request.x(), request.z(), request.half() * request.scale(), request.scale());
		MapPayload map = MapPayload.of(ground);
		assertEquals(0, Math.floorMod(map.fromX(), 8));
		assertEquals(0, Math.floorMod(map.fromZ(), 8));
		assertTrue(request.matches(map));
		assertFalse(MapAskPayload.aligned(-101, -1, 8, 16).matches(map));
	}

	@Test
	void rejectsInvalidMapDimensionsBeforeTheyReachTheCache() {
		assertThrows(IllegalArgumentException.class, () -> new MapPayload(0, 0, 0, 1, new short[1], new byte[1]));
		assertThrows(IllegalArgumentException.class, () -> new MapPayload(0, 0, 3, 1, new short[1], new byte[1]));
		assertThrows(IllegalArgumentException.class, () -> new MapPayload(0, 0, 1, 1, new short[0], new byte[1]));
		assertThrows(IllegalArgumentException.class, () -> new MapPayload(0, 0, 1, 2053, new short[0], new byte[0]));
	}

	@Test
	void largerClientDisplaysCannotIncreaseTheNetworkPayloadLimit() {
		int side = 1026;
		MapPayload display = new MapPayload(0, 0, 1, side, new short[side * side], new byte[side * side]);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			assertThrows(IllegalArgumentException.class, () -> MapPayload.CODEC.encode(buffer, display));
			buffer.writeInt(0).writeInt(0).writeVarInt(1).writeVarInt(side);
			assertThrows(DecoderException.class, () -> MapPayload.CODEC.decode(buffer));
		} finally {
			buffer.release();
		}
	}
}
