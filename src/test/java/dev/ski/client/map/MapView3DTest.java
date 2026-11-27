package dev.ski.client.map;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;

import dev.ski.network.MapPayload;
import org.junit.jupiter.api.Test;

class MapView3DTest {
	@Test
	void exaggerationGrowsMonotonicallyWhenZoomingOut() {
		float z4 = MapView3D.exaggeration(4.0);
		float z1 = MapView3D.exaggeration(1.0);
		float z05 = MapView3D.exaggeration(0.5);
		float z025 = MapView3D.exaggeration(0.25);
		float z005 = MapView3D.exaggeration(0.05);
		float z00125 = MapView3D.exaggeration(0.0125);

		assertEquals(1.0F, z4, 1e-5F);
		assertEquals(1.0F, z1, 1e-5F);
		assertEquals(1.0F, z05, 1e-5F);
		assertTrue(z00125 <= 1.5F);
		assertTrue(z1 < z025);
		assertTrue(z025 < z005);
		assertTrue(z005 < z00125);
	}

	@Test
	void projectAndPickRoundTripIncludingLargeCoordinates() {
		int scale = 4, side = 65;
		int fromX = 250_000, fromZ = -180_000;
		short[] heights = new short[side * side];
		byte[] land = new byte[side * side];
		float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
		for (int z = 0; z < side; z++) {
			for (int x = 0; x < side; x++) {
				float h = 100F + 8F * (float) Math.sin(x * 0.12) + 8F * (float) Math.cos(z * 0.12) + 0.1F * x;
				heights[x + z * side] = (short) Math.round(h * 2F);
				if (h < minY) minY = h;
				if (h > maxY) maxY = h;
			}
		}
		MapPayload map = new MapPayload(fromX, fromZ, scale, side, heights, land);
		double centerX = fromX + side * scale * 0.5;
		double centerZ = fromZ + side * scale * 0.5;
		float centerH = MapView3D.sampleHeight(map, centerX, centerZ);

		double[][] poses = {
				{0.0, 45.0, 1.0},
				{65.0, 32.0, 0.5},
				{-125.0, 58.0, 0.25}
		};
		MapView3D view = new MapView3D();
		double[] projected = new double[3];

		for (double[] pose : poses) {
			view.resetOrientation();
			// Orbit from defaults (yaw 0, pitch 45) to target pose.
			view.orbit(-pose[0] / 0.45, (pose[1] - MapView3D.DEFAULT_PITCH) / 0.35);
			view.configure(centerX, centerH, centerZ, pose[2], 1280, 720);

			double testX = centerX + 36.0;
			double testZ = centerZ - 28.0;
			float expectedY = MapView3D.sampleHeight(map, testX, testZ);
			assertTrue(view.project(testX, expectedY, testZ, projected));

			MapView3D.Hit hit = view.pick(map, projected[0], projected[1], minY, maxY);
			assertNotNull(hit);
			assertTrue(hit.onTerrain());
			assertEquals(testX, hit.x(), 1.0);
			assertEquals(expectedY, hit.y(), 1.0);
			assertEquals(testZ, hit.z(), 1.0);
		}
	}

	@Test
	void pickHitsForegroundRidgeBeforeValleyBehindIt() {
		int scale = 2, side = 65;
		int fromX = -64, fromZ = -64;
		short[] heights = new short[side * side];
		byte[] land = new byte[side * side];
		for (int z = 0; z < side; z++) {
			float h;
			if (z < 26) {
				h = 40F; // far valley to the north (-Z)
			} else if (z <= 36) {
				// steep ridge at z ~ 31
				h = 40F + (5F - Math.abs(z - 31)) * 24F;
			} else {
				h = 60F; // near slope to the south (+Z)
			}
			for (int x = 0; x < side; x++) {
				heights[x + z * side] = (short) Math.round(h * 2F);
			}
		}
		MapPayload map = new MapPayload(fromX, fromZ, scale, side, heights, land);
		MapView3D view = new MapView3D();
		// Low pitch looking north (+Z -> -Z), so ridge crest blocks the valley behind it.
		view.orbit(0.0, (24.0 - MapView3D.DEFAULT_PITCH) / 0.35);
		view.configure(0.0, 100.0, 0.0, 1.0, 1280, 720);

		double ridgeZ = fromZ + (31 + 0.5) * scale;
		float ridgeTop = MapView3D.sampleHeight(map, 0.0, ridgeZ);
		double[] pt = new double[3];
		assertTrue(view.project(0.0, ridgeTop - 8F, ridgeZ + scale, pt));

		MapView3D.Hit hit = view.pick(map, pt[0], pt[1], 40F, 160F);
		assertNotNull(hit);
		assertTrue(hit.onTerrain());
		assertTrue(hit.z() >= ridgeZ - scale, "Expected foreground ridge hit, got z=" + hit.z());
		assertTrue(hit.y() > 90.0, "Expected ridge elevation hit, got y=" + hit.y());
	}

	@Test
	void pickIgnoresUnseenCellsAndFallsBackToPlane() {
		int side = 33;
		short[] heights = new short[side * side];
		byte[] land = new byte[side * side];
		Arrays.fill(land, (byte) 3); // Route.UNSEEN = 3
		MapPayload unseen = new MapPayload(-32, -32, 2, side, heights, land);

		MapView3D view = new MapView3D();
		view.configure(10.0, 75.0, -20.0, 1.0, 1280, 720);
		MapView3D.Hit hit = view.pick(unseen, 640.0, 360.0, 0F, 256F);
		assertNotNull(hit);
		assertFalse(hit.onTerrain());
		assertTrue(Double.isFinite(hit.x()) && Double.isFinite(hit.y()) && Double.isFinite(hit.z()));
		assertEquals(10.0, hit.x(), 0.5);
		assertEquals(75.0, hit.y(), 0.5);
		assertEquals(-20.0, hit.z(), 0.5);
	}

	@Test
	void compassAndPlayerArrowDirectionsMatchCameraYaw() {
		MapView3D view = new MapView3D();
		// yaw = 0: North (-Z) is UP. Player facing North (playerYaw = 180) -> arrow points UP (180 in MapHud.self -> 0 deg after +180).
		assertEquals(180F, view.playerArrowYaw(180F), 1e-4F);

		// Drag mouse left by 200 px => -(-200 * 0.45) = +90 deg (camera moves East, looking West).
		view.orbit(-200.0, 0.0);
		assertEquals(90F, view.yawDeg(), 1e-4F);
		// Player facing West (playerYaw = 90) now points UP on screen (90 + 90 = 180).
		assertEquals(180F, view.playerArrowYaw(90F), 1e-4F);

		view.resetOrientation();
		assertEquals(0F, view.yawDeg(), 1e-4F);
		assertEquals(MapView3D.DEFAULT_PITCH, view.pitchDeg(), 1e-4F);
	}

	@Test
	void zeroBlendMatchesOrthographic2DProjectionExactly() {
		MapView3D view = new MapView3D();
		// Orbit to an arbitrary pose first to ensure blend = 0 unwinds both yaw and pitch.
		view.orbit(-123.0 / 0.45, (32.0 - MapView3D.DEFAULT_PITCH) / 0.35);
		double centerX = 1234.5, centerZ = -5678.25, zoom = 0.5;
		int width = 1280, height = 720;
		view.configure(centerX, 120.0, centerZ, zoom, width, height, 0.0F);

		assertEquals(0.0F, view.exaggeration(), 1e-6F);
		assertEquals(0.0F, view.renderYawDeg(), 1e-5F);
		assertEquals(MapView3D.FLAT_PITCH, view.renderPitchDeg(), 1e-5F);

		double[][] samples = {
				{centerX, 20.0, centerZ},
				{centerX + 180.0, 120.0, centerZ - 95.0},
				{centerX - 310.0, 600.0, centerZ + 220.0}
		};
		double[] projected = new double[3];
		for (double[] s : samples) {
			assertTrue(view.project(s[0], s[1], s[2], projected));
			double expectedX = width / 2.0 + (s[0] - centerX) * zoom;
			double expectedY = height / 2.0 + (s[2] - centerZ) * zoom;
			assertEquals(expectedX, projected[0], 0.01);
			assertEquals(expectedY, projected[1], 0.01);
		}
	}

	@Test
	void approachOrientationTakesShortestArcAndConverges() {
		MapView3D view = new MapView3D();
		// Orbit to yaw = +170 deg, pitch = 25 deg.
		view.orbit(-170.0 / 0.45, (25.0 - MapView3D.DEFAULT_PITCH) / 0.35);
		assertEquals(170.0F, view.yawDeg(), 1e-3F);

		boolean moving = true;
		for (int i = 0; i < 64 && moving; i++) {
			moving = view.approachOrientation(MapView3D.DEFAULT_YAW, MapView3D.DEFAULT_PITCH, 0.25F);
			assertTrue(view.yawDeg() >= -1e-4F && view.yawDeg() <= 170.0F + 1e-3F,
					"Expected shortest arc within [0, 170], got yaw=" + view.yawDeg());
		}
		assertFalse(moving);
		assertEquals(MapView3D.DEFAULT_YAW, view.yawDeg(), 1e-4F);
		assertEquals(MapView3D.DEFAULT_PITCH, view.pitchDeg(), 1e-4F);
	}

	@Test
	void sameBoundsMatchesAcrossDetailLevelsAndRejectsDifferentBounds() {
		MapPayload base = new MapPayload(-1024, -1024, 4, 513, new short[513 * 513], new byte[513 * 513]);
		MapPayload finerSameBounds = new MapPayload(-1024, -1024, 2, 1026, new short[1026 * 1026], new byte[1026 * 1026]);
		MapPayload shiftedOrigin = new MapPayload(-1020, -1024, 4, 513, new short[513 * 513], new byte[513 * 513]);
		MapPayload widerSpan = new MapPayload(-1024, -1024, 8, 513, new short[513 * 513], new byte[513 * 513]);

		assertTrue(MapTerrain3D.sameBounds(base, base));
		assertTrue(MapTerrain3D.sameBounds(base, finerSameBounds));
		assertFalse(MapTerrain3D.sameBounds(base, shiftedOrigin));
		assertFalse(MapTerrain3D.sameBounds(base, widerSpan));
		assertFalse(MapTerrain3D.sameBounds(base, null));
		assertFalse(MapTerrain3D.sameBounds(null, base));
	}

	@Test
	void threeDZoomUsesGentlerStepAndSmallerRangeThanTwoD() {
		assertEquals(1.25, MapScreen.stepZoom(1.0, 1.0, true), 1e-9);
		assertEquals(0.8, MapScreen.stepZoom(1.0, -1.0, true), 1e-9);
		assertEquals(2.0, MapScreen.stepZoom(1.9, 1.0, true), 1e-9);
		assertEquals(0.05, MapScreen.stepZoom(0.055, -1.0, true), 1e-9);
		assertEquals(2.0, MapScreen.clampZoom(4.0, true), 1e-9);
		assertEquals(0.05, MapScreen.clampZoom(0.0125, true), 1e-9);

		assertEquals(2.0, MapScreen.stepZoom(1.0, 1.0, false), 1e-9);
		assertEquals(4.0, MapScreen.stepZoom(2.0, 1.0, false), 1e-9);
		assertEquals(4.0, MapScreen.stepZoom(4.0, 1.0, false), 1e-9);
		assertEquals(0.5, MapScreen.stepZoom(1.0, -1.0, false), 1e-9);
		assertEquals(0.0125, MapScreen.stepZoom(0.0125, -1.0, false), 1e-9);
	}
}
