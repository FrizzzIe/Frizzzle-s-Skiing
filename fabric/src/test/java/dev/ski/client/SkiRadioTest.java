package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

class SkiRadioTest {
	private static final float EXACT = 1.0E-5F;

	@Test
	void scalesAChannelToItsCalibratedTravelAndClampsBeyondIt() {
		assertEquals(0, SkiRadio.scaled(0, -1, 1), EXACT);
		assertEquals(0, SkiRadio.scaled(0.5F, 0, 1), EXACT);
		assertEquals(-1, SkiRadio.scaled(-0.8F, -0.8F, 0.9F), EXACT);
		assertEquals(1, SkiRadio.scaled(2, -1, 1), EXACT);
		assertEquals(0, SkiRadio.scaled(0.3F, 1, 1), EXACT);
	}

	@Test
	void centredStickIsSilentInTheDeadbandAndReachesFullDeflection() {
		assertEquals(0, SkiRadio.centred(0.04F, 0.05F, 0.3F), EXACT);
		assertEquals(0, SkiRadio.centred(-0.05F, 0.05F, 0.3F), EXACT);
		assertEquals(1, SkiRadio.centred(1, 0.05F, 0.3F), EXACT);
		assertEquals(-1, SkiRadio.centred(-1, 0.3F, 1), EXACT);
		assertEquals(0.5F, SkiRadio.centred(0.5F, 0, 0), EXACT);
		assertEquals(0.125F, SkiRadio.centred(0.5F, 0, 1), EXACT);
	}

	@Test
	void centredStickIsOddAndNeverGoesBackwardsAsItIsPushed() {
		float last = 0;
		for (int i = 0; i <= 100; i++) {
			float at = SkiRadio.centred(i / 100F, 0.1F, 0.6F);
			assertTrue(at >= last, "fell back at " + i);
			assertEquals(-at, SkiRadio.centred(-i / 100F, 0.1F, 0.6F), EXACT);
			last = at;
		}
	}

	@Test
	void groundTurnAddsCarveAndPivotButNeverOutrunsTheSkis() {
		assertEquals(6, SkiRadio.turning(false, false, 1, 0, 6), EXACT);
		assertEquals(-3, SkiRadio.turning(false, false, -0.5F, 0, 6), EXACT);
		assertEquals(10, SkiRadio.turning(false, false, 1, 1, 6), EXACT);
		assertEquals(-10, SkiRadio.turning(false, true, -1, -1, 10), EXACT);
	}

	@Test
	void airTurnComesFromYawAloneAndStaysWithinWhatSkisFollow() {
		assertEquals(0, SkiRadio.turning(true, false, 1, 0, 6), EXACT);
		assertEquals(17, SkiRadio.turning(true, false, 1, 1, 6), EXACT);
		// SkiPhysics.TURN_AIR: turned faster than this, skis are left behind and come round the wrong way.
		assertTrue(Math.abs(SkiRadio.turning(true, true, 0, -1, 6)) <= 24);
	}

	@Test
	void namesWhatWasLanded() {
		assertNull(SkiClient.trick(0, 0, 0, 0));
		assertNull(SkiClient.trick(0, 0, 0, 1));
		assertEquals("message.ski.front_flip", key(SkiClient.trick(2, 0, 0, 1)));
		assertEquals("message.ski.back_flip", key(SkiClient.trick(-1, 0, 0, -1)));
		assertEquals("message.ski.left_flip", key(SkiClient.trick(0, -1, 0, -1)));
		assertEquals("message.ski.spin", key(SkiClient.trick(0, 0, -360, 0)));
		assertEquals("message.ski.spin", key(SkiClient.trick(0, 0, 180, 1)));
		assertEquals("message.ski.misty", key(SkiClient.trick(1, 0, 540, 1)));
		assertEquals("message.ski.times", key(SkiClient.trick(-2, 0, 180, -1)));
		assertEquals("message.ski.bio", key(SkiClient.trick(0, 0, 720, 1)));
		assertEquals("message.ski.cork", key(SkiClient.trick(0, 0, -360, -1)));
		assertEquals("message.ski.and", key(SkiClient.trick(1, 1, 0, 1)));
		assertEquals("message.ski.and", key(SkiClient.trick(0, 1, 360, -1)));
	}

	private static String key(Component told) {
		assertNotNull(told);
		return ((TranslatableContents) told.getContents()).getKey();
	}
}
