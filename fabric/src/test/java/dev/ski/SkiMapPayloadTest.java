package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class SkiMapPayloadTest {
	@Test
	void codecPreservesObservedAndPredictedCellsAndLegacySurfaceColours() {
		SkiRoute.Ground ground = new SkiRoute.Ground(-200, 100, 1, 1);
		boolean[] observed = new boolean[ground.kind.length];
		for (int i = 0; i < ground.kind.length; i++) {
			ground.height[i] = i % 2 == 0 ? -60.5F : 319.5F;
			ground.kind[i] = (byte) (i % 5);
			ground.surface[i] = (byte) (i % 5);
			observed[i] = i % 2 == 0;
		}
		SkiMapPayload original = SkiMapPayload.of(ground, observed);
		FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
		try {
			SkiMapPayload.CODEC.encode(buffer, original);
			SkiMapPayload decoded = SkiMapPayload.CODEC.decode(buffer);
			assertArrayEquals(original.height(), decoded.height());
			assertArrayEquals(original.land(), decoded.land());
			for (int i = 0; i < ground.kind.length; i++) {
				assertEquals(observed[i] && decoded.seen(i), decoded.observed(i));
				assertEquals(ground.surface[i], decoded.surface(i).ordinal());
				assertEquals(ground.surface[i], Math.floorMod(decoded.land()[i] >> 3, 5));
			}
		} finally {
			buffer.release();
		}
	}

	@Test
	void alignsNegativeCoordinatesAndRejectsStaleRepliesFromAnotherPosition() {
		SkiMapAskPayload request = SkiMapAskPayload.aligned(-1, -101, 8, 16);
		SkiRoute.Ground ground = new SkiRoute.Ground(request.x(), request.z(), request.half() * request.scale(), request.scale());
		SkiMapPayload map = SkiMapPayload.of(ground);
		assertEquals(0, Math.floorMod(map.fromX(), 8));
		assertEquals(0, Math.floorMod(map.fromZ(), 8));
		assertTrue(request.matches(map));
		assertFalse(SkiMapAskPayload.aligned(-101, -1, 8, 16).matches(map));
	}

	@Test
	void rejectsInvalidMapDimensionsBeforeTheyReachTheCache() {
		assertThrows(IllegalArgumentException.class, () -> new SkiMapPayload(0, 0, 0, 1, new short[1], new byte[1]));
		assertThrows(IllegalArgumentException.class, () -> new SkiMapPayload(0, 0, 3, 1, new short[1], new byte[1]));
		assertThrows(IllegalArgumentException.class, () -> new SkiMapPayload(0, 0, 1, 1, new short[0], new byte[1]));
	}
}
