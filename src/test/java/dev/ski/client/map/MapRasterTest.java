package dev.ski.client.map;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;

import dev.ski.network.MapPayload;

class MapRasterTest {
	private static final MapRaster.Style ELEVATION = new MapRaster.Style(MapRaster.Mode.ELEVATION, -64, 320);

	private static MapPayload flat(int high) {
		short[] heights = new short[9];
		Arrays.fill(heights, (short) (high * 2));
		byte[] land = new byte[9];
		Arrays.fill(land, (byte) 8); // Snow on open ground.
		return new MapPayload(0, 0, 1, 3, heights, land);
	}

	@Test
	void flatSnowAtDifferentAltitudesIsVisiblyDifferent() {
		MapPayload low = flat(60), high = flat(260);
		assertArrayEquals(MapRaster.draw(low), MapRaster.draw(high));
		int lowPixel = MapRaster.draw(low, ELEVATION)[4], highPixel = MapRaster.draw(high, ELEVATION)[4];
		assertNotEquals(lowPixel, highPixel);
		assertTrue((highPixel & 255) - (lowPixel & 255) > 80, "High ground must be visibly lighter");
		assertTrue(MapRaster.labels(low).isEmpty(), "A flat plateau must not gain contour labels");
	}

	@Test
	void preservesWaterAndUnknownAndDoesNotContourAcrossThem() {
		MapPayload map = flat(260);
		Arrays.fill(map.land(), (byte) 3);
		assertArrayEquals(MapRaster.draw(map), MapRaster.draw(map, ELEVATION));
		assertTrue(MapRaster.labels(map).isEmpty());
		Arrays.fill(map.land(), (byte) 2);
		assertArrayEquals(MapRaster.draw(map), MapRaster.draw(map, ELEVATION));
		assertTrue(MapRaster.labels(map).isEmpty());
		map.land()[0] = 8;
		map.height()[0] = -100;
		assertTrue(MapRaster.labels(map).isEmpty(), "A shoreline is not an elevation contour");
	}

	@Test
	void interpolatesNegativeContourHeightsAtSampleCentres() {
		MapPayload map = new MapPayload(-10, -20, 2, 2,
				new short[] {-100, -60, -100, -60}, new byte[] {8, 8, 8, 8});
		var labels = MapRaster.labels(map);
		assertEquals(1, labels.size());
		assertEquals(-40, labels.getFirst().height());
		assertEquals(-8, labels.getFirst().x(), 0.0001);
		assertEquals(-19, labels.getFirst().z(), 0.0001);
		assertEquals(MapRaster.elevation(-64, ELEVATION), MapRaster.elevation(-1000, ELEVATION));
		assertEquals(MapRaster.elevation(320, ELEVATION), MapRaster.elevation(1000, ELEVATION));
	}

	@Test
	void contourSpacingFollowsViewScaleEvenWithAFinerAtlasTexture() {
		MapPayload map = new MapPayload(0, 0, 1, 2,
				new short[] {60, 100, 60, 100}, new byte[] {8, 8, 8, 8});
		assertEquals(40, MapRaster.labels(map, 1).getFirst().height());
		assertTrue(MapRaster.labels(map, 8).isEmpty(), "Zoomed-out main lines are every 80 blocks");
		assertNotEquals(MapRaster.draw(map, ELEVATION)[0],
				MapRaster.draw(map, new MapRaster.Style(MapRaster.Mode.ELEVATION, -64, 320, 8))[0]);
	}

	@Test
	void rendersMountainWithBoundedAccurateContourCandidates() throws Exception {
		int side = 257;
		short[] heights = new short[side * side];
		byte[] land = new byte[heights.length];
		for (int z = 0; z < side; z++) {
			for (int x = 0; x < side; x++) {
				int cell = x + z * side;
				double peak = 205 * Math.exp(-((x - 105.0) * (x - 105) / 4400 + (z - 100.0) * (z - 100) / 7400))
						+ 90 * Math.exp(-((x - 205.0) * (x - 205) / 1500 + (z - 170.0) * (z - 170) / 3700));
				heights[cell] = (short) Math.round(2 * (55 + peak + 8 * Math.sin(x * 0.1) * Math.cos(z * 0.08)));
				land[cell] = 8;
			}
		}
		MapPayload map = new MapPayload(-128, -128, 1, side, heights, land);
		var labels = MapRaster.labels(map);
		assertFalse(labels.isEmpty());
		assertTrue(labels.size() <= 22 * 22);
		for (var label : labels) {
			assertEquals(0, Math.floorMod(label.height(), 40));
			assertTrue(label.height() >= 40 && label.height() <= 280);
		}
		// Optional local visual QA uses the production raster, without launching Minecraft.
		String preview = System.getenv("SKI_MAP_PREVIEW");
		if (preview != null) {
			BufferedImage image = new BufferedImage(side * 2 + 8, side, BufferedImage.TYPE_INT_RGB);
			int[][] pixels = {MapRaster.draw(map), MapRaster.draw(map, ELEVATION)};
			for (int mode = 0; mode < 2; mode++) {
				for (int z = 0; z < side; z++) for (int x = 0; x < side; x++) {
					int abgr = pixels[mode][x + z * side];
					image.setRGB(x + mode * (side + 8), z, (abgr & 255) << 16 | abgr & 0xFF00 | abgr >> 16 & 255);
				}
			}
			Path path = Path.of(preview);
			Files.createDirectories(path.getParent());
			ImageIO.write(image, "png", path.toFile());
		}
	}

	@Test void contoursThinOutOnTheWidestMaps() {
		assertEquals(8, MapRaster.interval(1));
		assertEquals(16, MapRaster.interval(8));
		assertEquals(32, MapRaster.interval(32));
		assertEquals(64, MapRaster.interval(64));
		assertEquals(128, MapRaster.interval(128));
		assertEquals(256, MapRaster.interval(256));
		assertEquals(256, MapRaster.interval(512));
	}
}
