package dev.ski.core.terrain;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class CrustTest {
	@Test
	void wholeCrustHoldsTheSkisUpAndLeavesNoTrench() {
		assertEquals(Crust.SKIN, Crust.sink(1, 0.3, 1, false), 1e-12);
		assertEquals(0, Crust.trench(1, 0.3, 1, false));
		assertEquals(Powder.sink(1, 0.3, 1), Crust.sink(1, 0.3, 1, true), 1e-12);
		assertEquals(Powder.trench(1, 0.3, 1), Crust.trench(1, 0.3, 1, true), 1e-12);
		// Over hardly any powder, no deeper than the powder.
		assertTrue(Crust.sink(0.02, 0.3, 1, false) < Crust.SKIN);
	}

	@Test
	void itBreaksUnderAHardTurnALandingBrakingOrGoingSlowly() {
		assertFalse(Crust.breaks(0.01, false, 0, 0.4, 1), "running straight at a speed, it holds");
		assertTrue(Crust.breaks(0.08, false, 0, 0.4, 1), "a hard turn");
		assertTrue(Crust.breaks(-0.08, false, 0, 0.4, 1), "either way");
		assertTrue(Crust.breaks(0, true, 0, 0.4, 1), "braking");
		assertTrue(Crust.breaks(0, false, 0.5, 0.4, 1), "a landing");
		assertTrue(Crust.breaks(0, false, 0, 0.05, 1), "going slowly");
	}

	@Test
	void widerGearBreaksItLess() {
		assertTrue(Crust.breaks(0.06, false, 0, 0.4, 1));
		assertFalse(Crust.breaks(0.06, false, 0, 0.4, 1.3));
	}

	@Test
	void onlyFastAndStraightComesBackUpOnTop() {
		assertFalse(Crust.surfaces(1, 0, false, 0.2, 1), "too slow, the skis are still deep");
		assertTrue(Crust.surfaces(1, 0, false, 1, 1), "fast, they plane up");
		assertFalse(Crust.surfaces(1, 0.04, false, 1, 1), "not while turning");
		assertFalse(Crust.surfaces(1, 0, true, 1, 1), "nor braking");
		// What comes back up does not at once break again, running the same way.
		assertFalse(Crust.breaks(0, false, 0, 1, 1));
	}

	@Test
	void underABrokenCrustThePowderHoldsBackHarder() {
		double sink = Powder.sink(1, 0.3, 1);
		assertEquals(Powder.plough(sink, 0.3) * Crust.DRAG, Crust.plough(sink, 0.3, true), 1e-12);
		assertEquals(Powder.plough(sink, 0.3), Crust.plough(sink, 0.3, false), 1e-12);
		assertTrue(Crust.plough(0.6, 0.01, true) <= 0.01, "never more than the speed there is");
	}
}
