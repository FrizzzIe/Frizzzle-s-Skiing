package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SkiRenderPassTest {
	@Test
	void firstPersonBodyAndFallbackDrawOnlyOnePair() {
		SkiRenderPass pass = new SkiRenderPass();
		pass.begin(42);
		int pairs = 0;
		pass.playerDrawn(42);
		pairs++;
		pass.playerDrawn(7);
		if (pass.needsFirstPerson()) pairs++;
		assertEquals(1, pairs);
	}

	@Test
	void vanillaViewKeepsItsSkisEvenWithOtherSkiers() {
		SkiRenderPass pass = new SkiRenderPass();
		pass.begin(42);
		pass.playerDrawn(7);
		assertTrue(pass.needsFirstPerson());
	}

	@Test
	void disablingBodyRenderingAndSwitchingCameraRestoresTheFallback() {
		SkiRenderPass pass = new SkiRenderPass();
		pass.begin(42);
		pass.playerDrawn(42);
		assertFalse(pass.needsFirstPerson());
		pass.begin(42);
		assertTrue(pass.needsFirstPerson());
		pass.begin(7);
		pass.playerDrawn(42);
		assertTrue(pass.needsFirstPerson());
		pass.playerDrawn(7);
		assertFalse(pass.needsFirstPerson());
	}

	@Test
	void drawingTheCameraPlayerInAShadowPassDoesNotConsumeTheNextWorldPass() {
		SkiRenderPass pass = new SkiRenderPass();
		pass.begin(42);
		pass.playerDrawn(42);
		pass.begin(42);
		assertTrue(pass.needsFirstPerson());
	}
}
