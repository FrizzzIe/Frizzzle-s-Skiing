package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SkiMapDetailTest {
	@Test
	void usesMoreRecordedDetailWhenCoarseCellsCoverSeveralScreenPixels() {
		assertEquals(1, SkiMapDetail.choose(8, 0.125, 1));
		assertEquals(2, SkiMapDetail.choose(8, 0.125, 2));
		assertEquals(4, SkiMapDetail.choose(8, 0.125, 4));
		assertEquals(4, SkiMapDetail.choose(16, 0.125, 2));
	}

	@Test
	void staysWithinRecordedBlockResolutionAndTextureBudget() {
		assertEquals(1, SkiMapDetail.choose(1, 4, 4));
		assertEquals(2, SkiMapDetail.choose(2, 4, 4));
		assertEquals(4, SkiMapDetail.choose(32, 4, 4));
		assertEquals(1, SkiMapDetail.choose(2, 0.25, 1));
	}
}
