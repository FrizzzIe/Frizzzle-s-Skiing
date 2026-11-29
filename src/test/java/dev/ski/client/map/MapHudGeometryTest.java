package dev.ski.client.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.ski.network.MapPayload;
import org.junit.jupiter.api.Test;

class MapHudGeometryTest {
	@Test
	void clipSegmentFullyInsideUnchanged() {
		double[] out = new double[4];
		assertTrue(MapHud.clipSegmentToCircle(95, 100, 110, 105, 100, 100, 48, out));
		assertEquals(95, out[0], 1e-6);
		assertEquals(100, out[1], 1e-6);
		assertEquals(110, out[2], 1e-6);
		assertEquals(105, out[3], 1e-6);
	}

	@Test
	void clipSegmentCrossingBothSidesClipsToChord() {
		double[] out = new double[4];
		assertTrue(MapHud.clipSegmentToCircle(0, 100, 200, 100, 100, 100, 40, out));
		assertEquals(60, out[0], 1e-6);
		assertEquals(100, out[1], 1e-6);
		assertEquals(140, out[2], 1e-6);
		assertEquals(100, out[3], 1e-6);
	}

	@Test
	void clipSegmentCrossingOnceClipsOuterEndpoint() {
		double[] out = new double[4];
		assertTrue(MapHud.clipSegmentToCircle(100, 100, 200, 100, 100, 100, 48, out));
		assertEquals(100, out[0], 1e-6);
		assertEquals(100, out[1], 1e-6);
		assertEquals(148, out[2], 1e-6);
		assertEquals(100, out[3], 1e-6);
	}

	@Test
	void clipSegmentOutsideOrTangentReturnsFalse() {
		double[] out = new double[4];
		assertFalse(MapHud.clipSegmentToCircle(0, 200, 200, 200, 100, 100, 48, out));
		assertFalse(MapHud.clipSegmentToCircle(0, 148, 200, 148, 100, 100, 48, out));
		assertFalse(MapHud.clipSegmentToCircle(100, 100, 100, 100, 100, 100, 48, out));
	}

	@Test
	void clampToCirclePreservesInsideAndProjectsOutsideRadially() {
		double[] out = new double[2];
		assertFalse(MapHud.clampToCircle(110, 120, 100, 100, 48, out));
		assertEquals(110, out[0], 1e-6);
		assertEquals(120, out[1], 1e-6);

		assertTrue(MapHud.clampToCircle(160, 180, 100, 100, 50, out));
		assertEquals(130, out[0], 1e-6);
		assertEquals(140, out[1], 1e-6);
		assertEquals(50, Math.hypot(out[0] - 100, out[1] - 100), 1e-6);
	}

	@Test
	void clipCircleToRectHandlesInsideOutsideAndPartialOverlap() {
		// Fully inside keeps all circle vertices.
		float[] full = MapHud.clipCircleToRect(100, 100, 48, 64, 0, 0, 200, 200);
		assertEquals(128, full.length);

		// Completely outside returns empty.
		assertEquals(0, MapHud.clipCircleToRect(100, 100, 48, 64, 200, 0, 300, 200).length);

		// Straddling top-left corner keeps every clipped vertex inside the rect and circle, preserving winding.
		float[] clipped = MapHud.clipCircleToRect(100, 100, 48, 64, 80, 90, 200, 200);
		int count = clipped.length / 2;
		assertTrue(count >= 4);
		double signedArea2 = 0;
		for (int i = 0; i < count; i++) {
			float x0 = clipped[i * 2], y0 = clipped[i * 2 + 1];
			int next = (i + 1) % count;
			float x1 = clipped[next * 2], y1 = clipped[next * 2 + 1];
			assertTrue(x0 >= 80 - 1e-3 && x0 <= 200 + 1e-3);
			assertTrue(y0 >= 90 - 1e-3 && y0 <= 200 + 1e-3);
			assertTrue(Math.hypot(x0 - 100, y0 - 100) <= 48 + 1e-2);
			signedArea2 += (double) x0 * y1 - (double) x1 * y0;
		}
		// Positive shoelace sum in +Y-down coordinates corresponds to clockwise screen order (front-facing in GL NDC).
		assertTrue(signedArea2 > 0);
	}

	@Test
	void coversCircleChecksMapBoundsAgainstWorldRadius() {
		MapPayload map = new MapPayload(-100, -100, 2, 100, new short[100 * 100], new byte[100 * 100]);
		assertFalse(MapHud.coversCircle(null, 0, 0, 50));
		assertTrue(MapHud.coversCircle(map, 0, 0, 96));
		assertFalse(MapHud.coversCircle(map, 50, 0, 60));
		assertFalse(MapHud.coversCircle(map, 500, 500, 96));
	}
}
