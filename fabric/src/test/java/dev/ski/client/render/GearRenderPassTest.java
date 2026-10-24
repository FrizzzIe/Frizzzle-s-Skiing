package dev.ski.client.render;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class GearRenderPassTest {
	@Test
	void firstPersonBodyAndFallbackDrawOnlyOnePair() {
		GearRenderPass pass = new GearRenderPass();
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
		GearRenderPass pass = new GearRenderPass();
		pass.begin(42);
		pass.playerDrawn(7);
		assertTrue(pass.needsFirstPerson());
	}

	@Test
	void disablingBodyRenderingAndSwitchingCameraRestoresTheFallback() {
		GearRenderPass pass = new GearRenderPass();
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
		GearRenderPass pass = new GearRenderPass();
		pass.begin(42);
		pass.playerDrawn(42);
		pass.begin(42);
		assertTrue(pass.needsFirstPerson());
	}
}
