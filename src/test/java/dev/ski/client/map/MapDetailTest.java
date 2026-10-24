package dev.ski.client.map;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MapDetailTest {
	@Test
	void usesMoreRecordedDetailWhenCoarseCellsCoverSeveralScreenPixels() {
		assertEquals(1, MapDetail.choose(8, 0.125, 1));
		assertEquals(2, MapDetail.choose(8, 0.125, 2));
		assertEquals(4, MapDetail.choose(8, 0.125, 4));
		assertEquals(4, MapDetail.choose(16, 0.125, 2));
	}

	@Test
	void staysWithinRecordedBlockResolutionAndTextureBudget() {
		assertEquals(1, MapDetail.choose(1, 4, 4));
		assertEquals(2, MapDetail.choose(2, 4, 4));
		assertEquals(4, MapDetail.choose(32, 4, 4));
		assertEquals(1, MapDetail.choose(2, 0.25, 1));
	}
}
