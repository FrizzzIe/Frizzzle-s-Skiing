package dev.ski.client.fx;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;

import org.junit.jupiter.api.Test;

class TrackRimsTest {
	private static final int S = TrackRims.STRIDE;
	private static final double WIDE = 0.07, HIGH = 1 / 64.0, INNER = 1 / 64.0, OUTER = 1 / 256.0;

	/** A stretch going south, {@code across} wide, from z to z + 0.6: its left is to the west, as seen from above. */
	private static double[] south(double across) {
		double half = across / 2;
		return stretch(-half, 0, -half, 0.6, half, 0.6, half, 0);
	}

	private static double[] stretch(double... xz) {
		double[] corners = new double[4 * S];
		for (int i = 0; i < 4; i++) {
			corners[i * S] = xz[i * 2];
			corners[i * S + 1] = xz[i * 2 + 1];
		}
		return corners;
	}

	private static int bands(double[] stretch, double[] grooves, double[] bands, double[] normals) {
		return TrackRims.bands(stretch, grooves, WIDE, HIGH, INNER, OUTER, bands, normals);
	}

	@Test void stretchOrderIsSeenFromAbove() {
		assertTrue(TrackRims.convex(south(0.5), 0));
	}

	@Test void twoGroovesHaveFourRimsThatMeetWithoutCrossing() {
		double[] bands = new double[TrackRims.BANDS * 4 * S], normals = new double[TrackRims.BANDS * 3];
		int count = bands(south(0.5), TrackRims.PAIR, bands, normals);
		assertEquals(8, count);
		double leastX = Double.POSITIVE_INFINITY, mostX = Double.NEGATIVE_INFINITY;
		for (int band = 0; band < count; band++) {
			assertTrue(TrackRims.convex(bands, band * 4 * S), "band " + band);
			assertTrue(normals[band * 3 + 1] > 0.5, "band " + band + " faces up");
			for (int corner = 0; corner < 4; corner++) {
				int at = (band * 4 + corner) * S;
				leastX = Math.min(leastX, bands[at]);
				mostX = Math.max(mostX, bands[at]);
				double over = bands[at + 4];
				assertTrue(over == INNER || over == OUTER || over == INNER + HIGH, "corner height " + over);
			}
		}
		// The outside rims stand out of the track by all of their width.
		assertEquals(0.25 - 0.5 / 8 + WIDE, mostX, 1.0E-9);
		assertEquals(-mostX, leastX, 1.0E-9);
		// The two between the grooves go half of the way to each other and meet in the middle.
		int innerRightOfFirst = 2, outerRightOfFirst = 3, outerLeftOfSecond = 4;
		assertEquals(0, maxX(bands, outerRightOfFirst), 1.0E-9);
		assertEquals(0, minX(bands, outerLeftOfSecond), 1.0E-9);
		assertTrue(minX(bands, innerRightOfFirst) < 0);
	}

	@Test void eachSideRisesAwayFromItsGroove() {
		double[] bands = new double[TrackRims.BANDS * 4 * S], normals = new double[TrackRims.BANDS * 3];
		assertEquals(4, bands(south(0.6), TrackRims.ONE, bands, normals));
		// Left (west, -x) rim: outer band, then inner band; right rim: inner band, then outer band.
		assertTrue(normals[0] < 0, "the outside of the west rim faces away from the track");
		assertTrue(normals[3] > 0, "the inside of the west rim faces the track");
		assertTrue(normals[6] < 0, "the inside of the east rim faces the track");
		assertTrue(normals[9] > 0, "the outside of the east rim faces away from the track");
		// The side to the groove is the steeper.
		assertTrue(Math.abs(normals[3]) > Math.abs(normals[0]));
		assertEquals(-0.3 - WIDE, minX(bands, 0), 1.0E-9);
		assertEquals(0.3 + WIDE, maxX(bands, 3), 1.0E-9);
	}

	@Test void theBanksOfATrenchAreRoundedAndStandUp() {
		double[] bands = new double[TrackRims.BANDS * 4 * S], normals = new double[TrackRims.BANDS * 3];
		double high = 0.3, wide = 0.5;
		int count = TrackRims.bands(south(0.7), TrackRims.ONE, wide, high, INNER, OUTER, TrackRims.BANK, bands, normals);
		assertEquals(10, count);
		double most = 0;
		for (int band = 0; band < count; band++) {
			assertTrue(TrackRims.convex(bands, band * 4 * S), "band " + band);
			assertTrue(normals[band * 3 + 1] > 0, "band " + band + " faces up");
			for (int corner = 0; corner < 4; corner++) most = Math.max(most, bands[(band * 4 + corner) * S + 4]);
		}
		assertEquals(INNER + high, most, 1.0E-9);
		// The wall up from the trench is steeper than the slope down the other side.
		assertTrue(normals[(count - 1) * 3 + 1] > normals[5 * 3 + 1], "the outside of the east bank is the gentler");
		assertEquals(-0.35 - wide, minX(bands, 0), 1.0E-9);
		assertEquals(0.35 + wide, maxX(bands, count - 1), 1.0E-9);
	}

	@Test void joinedStretchesHaveJoinedRims() {
		double[] first = stretch(-0.25, 0, -0.35, 0.6, 0.1, 0.8, 0.25, 0);
		double[] second = stretch(-0.35, 0.6, -0.6, 1.0, -0.2, 1.3, 0.1, 0.8);
		double[] a = new double[TrackRims.BANDS * 4 * S], b = new double[TrackRims.BANDS * 4 * S], normals = new double[TrackRims.BANDS * 3];
		assertEquals(4, bands(first, TrackRims.ONE, a, normals));
		assertEquals(4, bands(second, TrackRims.ONE, b, normals));
		for (int band = 0; band < 4; band++) {
			// Where one ends on each side is where the next begins.
			for (int[] pair : new int[][] {{1, 0}, {2, 3}}) {
				int end = (band * 4 + pair[0]) * S, begin = (band * 4 + pair[1]) * S;
				for (int j = 0; j < S; j++) assertEquals(a[end + j], b[begin + j], 1.0E-9, "band " + band);
			}
		}
	}

	@Test void noBandIsFoldedOverInRandomTurns() {
		Random random = new Random(7);
		double[] bands = new double[TrackRims.BANDS * 4 * S], normals = new double[TrackRims.BANDS * 3];
		int stretches = 0, made = 0;
		for (int i = 0; i < 2000; i++) {
			double heading = random.nextDouble() * Math.PI * 2, turn = (random.nextDouble() - 0.5) * 1.6;
			double wide = 0.1 + random.nextDouble() * 1.7, length = 0.6 + random.nextDouble() * 2;
			double fromAcrossX = Math.cos(heading) * wide / 2, fromAcrossZ = Math.sin(heading) * wide / 2;
			double toAcrossX = Math.cos(heading + turn) * wide / 2, toAcrossZ = Math.sin(heading + turn) * wide / 2;
			double toX = -Math.sin(heading + turn / 2) * length, toZ = Math.cos(heading + turn / 2) * length;
			// Its left is that way round from the way that it goes, as seen from above.
			double[] stretch = stretch(-fromAcrossX, -fromAcrossZ, toX - toAcrossX, toZ - toAcrossZ, toX + toAcrossX, toZ + toAcrossZ, fromAcrossX, fromAcrossZ);
			if (!TrackRims.convex(stretch, 0)) continue;
			stretches++;
			int count = TrackRims.bands(stretch, random.nextBoolean() ? TrackRims.PAIR : TrackRims.ONE, 0.16, 1 / 20.0, INNER, OUTER, bands, normals);
			for (int band = 0; band < count; band++) {
				assertTrue(TrackRims.convex(bands, band * 4 * S));
				double nx = normals[band * 3], ny = normals[band * 3 + 1], nz = normals[band * 3 + 2];
				assertEquals(1, nx * nx + ny * ny + nz * nz, 1.0E-9);
				assertTrue(ny > 0);
			}
			made += count;
		}
		assertTrue(stretches > 1500, "stretches tried: " + stretches);
		assertTrue(made > stretches * 4, "bands made: " + made);
	}

	@Test void aLowSunLightsOneSideAndNotTheOther() {
		float[] light = new float[4];
		// Late afternoon: the sun is low in the west.
		TrackRims.light((float) Math.PI * 0.4F, 0, light);
		assertTrue(light[0] < 0 && light[1] > 0);
		float slope = 0.4F, up = (float) Math.sqrt(1 - slope * slope);
		assertEquals(1, TrackRims.shade(0, 1, 0, light), 1.0E-6);
		float west = TrackRims.shade(-slope, up, 0, light), east = TrackRims.shade(slope, up, 0, light);
		assertEquals(1, west, 1.0E-6);
		assertTrue(east < 0.8F, "the side away from the sun is darker: " + east);
		assertTrue(east >= 0.6F);

		// At noon the two sides are near enough alike.
		TrackRims.light(0, 0, light);
		assertEquals(TrackRims.shade(-slope, up, 0, light), TrackRims.shade(slope, up, 0, light), 0.05);

		// In the rain, and by the moon, there is less between them.
		TrackRims.light((float) Math.PI * 0.4F, 1, light);
		assertTrue(TrackRims.shade(slope, up, 0, light) > east);
		TrackRims.light((float) Math.PI * 1.4F, 0, light);
		assertTrue(light[1] > 0, "the moon is up when the sun is down");
		assertTrue(Math.min(TrackRims.shade(slope, up, 0, light), TrackRims.shade(-slope, up, 0, light)) > east);
	}

	private static double minX(double[] bands, int band) {
		double least = Double.POSITIVE_INFINITY;
		for (int corner = 0; corner < 4; corner++) least = Math.min(least, bands[(band * 4 + corner) * S]);
		return least;
	}

	private static double maxX(double[] bands, int band) {
		double most = Double.NEGATIVE_INFINITY;
		for (int corner = 0; corner < 4; corner++) most = Math.max(most, bands[(band * 4 + corner) * S]);
		return most;
	}
}
