package dev.ski.client.compat;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.core.terrain.Surface;
import dev.ski.core.terrain.TerrainSource;
import org.junit.jupiter.api.Test;

class LodTerrainTest {
	private static LodTerrain.Material block(double height, Surface surface) {
		return new LodTerrain.Material(false, false, false, false, false, height, surface);
	}

	@Test void readsGroundUnderCanopyAndMarksTrunksAndLowBranches() {
		LodTerrain.Column column = new LodTerrain.Column();
		assertFalse(column.add(new LodTerrain.Material(false, true, false, false, false, 1, Surface.NONE), 105, 108, 1));
		assertTrue(column.add(block(1, Surface.SNOW), 99, 100, 1));
		assertEquals(100, column.result().height());
		assertEquals(TerrainSource.Kind.OPEN, column.result().kind());
		column = new LodTerrain.Column();
		column.add(new LodTerrain.Material(false, false, true, false, false, 1, Surface.NONE), 100, 110, 1);
		column.add(block(1, Surface.GRASS), 99, 100, 1);
		assertEquals(TerrainSource.Kind.TREE, column.result().kind());
		column = new LodTerrain.Column();
		column.add(new LodTerrain.Material(false, true, false, false, false, 1, Surface.NONE), 101, 103, 1);
		column.add(block(0.5, Surface.SNOW), 99, 100, 1);
		assertEquals(TerrainSource.Kind.TREE, column.result().kind());
	}

	@Test void keepsSnowOnSupportAndFractionalHeightWithoutDoubleOffsettingNegativeY() {
		LodTerrain.Column column = new LodTerrain.Column();
		column.add(block(Double.NEGATIVE_INFINITY, Surface.SNOW), -60, -59, 1);
		column.add(block(0.5, Surface.GRASS), -61, -60, 1);
		assertEquals(-60.5F, column.result().height());
		assertEquals(Surface.SNOW, column.result().surface());
		column = new LodTerrain.Column();
		column.add(block(Double.NEGATIVE_INFINITY, Surface.SNOW), 101, 102, 1);
		column.add(block(1, Surface.GRASS), 99, 100, 1);
		assertEquals(Surface.GRASS, column.result().surface(), "Snow separated by air must not coat the ground");
	}

	@Test void waterAndDynamicShapesAreNotInventedAsOpenGround() {
		LodTerrain.Column column = new LodTerrain.Column();
		column.add(new LodTerrain.Material(false, false, false, true, false, 1, Surface.NONE), 50, 63, 1);
		assertEquals(63, column.result().height());
		assertEquals(TerrainSource.Kind.WET, column.result().kind());
		column = new LodTerrain.Column();
		assertTrue(column.add(new LodTerrain.Material(false, false, false, false, true, 1, Surface.NONE), 50, 51, 1));
		assertNull(column.result());
	}
}
