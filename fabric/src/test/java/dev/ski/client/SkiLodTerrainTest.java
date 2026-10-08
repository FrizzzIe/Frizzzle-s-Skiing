package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.SkiTerrain;
import dev.ski.SkiTerrainSource;
import org.junit.jupiter.api.Test;

class SkiLodTerrainTest {
	private static SkiLodTerrain.Material block(double height, SkiTerrain.Surface surface) {
		return new SkiLodTerrain.Material(false, false, false, false, false, height, surface);
	}

	@Test void readsGroundUnderCanopyAndMarksTrunksAndLowBranches() {
		SkiLodTerrain.Column column = new SkiLodTerrain.Column();
		assertFalse(column.add(new SkiLodTerrain.Material(false, true, false, false, false, 1, SkiTerrain.Surface.NONE), 105, 108, 1));
		assertTrue(column.add(block(1, SkiTerrain.Surface.SNOW), 99, 100, 1));
		assertEquals(100, column.result().height());
		assertEquals(SkiTerrainSource.Kind.OPEN, column.result().kind());
		column = new SkiLodTerrain.Column();
		column.add(new SkiLodTerrain.Material(false, false, true, false, false, 1, SkiTerrain.Surface.NONE), 100, 110, 1);
		column.add(block(1, SkiTerrain.Surface.GRASS), 99, 100, 1);
		assertEquals(SkiTerrainSource.Kind.TREE, column.result().kind());
		column = new SkiLodTerrain.Column();
		column.add(new SkiLodTerrain.Material(false, true, false, false, false, 1, SkiTerrain.Surface.NONE), 101, 103, 1);
		column.add(block(0.5, SkiTerrain.Surface.SNOW), 99, 100, 1);
		assertEquals(SkiTerrainSource.Kind.TREE, column.result().kind());
	}

	@Test void keepsSnowOnSupportAndFractionalHeightWithoutDoubleOffsettingNegativeY() {
		SkiLodTerrain.Column column = new SkiLodTerrain.Column();
		column.add(block(Double.NEGATIVE_INFINITY, SkiTerrain.Surface.SNOW), -60, -59, 1);
		column.add(block(0.5, SkiTerrain.Surface.GRASS), -61, -60, 1);
		assertEquals(-60.5F, column.result().height());
		assertEquals(SkiTerrain.Surface.SNOW, column.result().surface());
		column = new SkiLodTerrain.Column();
		column.add(block(Double.NEGATIVE_INFINITY, SkiTerrain.Surface.SNOW), 101, 102, 1);
		column.add(block(1, SkiTerrain.Surface.GRASS), 99, 100, 1);
		assertEquals(SkiTerrain.Surface.GRASS, column.result().surface(), "Snow separated by air must not coat the ground");
	}

	@Test void waterAndDynamicShapesAreNotInventedAsOpenGround() {
		SkiLodTerrain.Column column = new SkiLodTerrain.Column();
		column.add(new SkiLodTerrain.Material(false, false, false, true, false, 1, SkiTerrain.Surface.NONE), 50, 63, 1);
		assertEquals(63, column.result().height());
		assertEquals(SkiTerrainSource.Kind.WET, column.result().kind());
		column = new SkiLodTerrain.Column();
		assertTrue(column.add(new SkiLodTerrain.Material(false, false, false, false, true, 1, SkiTerrain.Surface.NONE), 50, 51, 1));
		assertNull(column.result());
	}
}
