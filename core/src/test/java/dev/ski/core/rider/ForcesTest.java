package dev.ski.core.rider;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ForcesTest {
	@Test
	void downhillBanksMomentumEvenWithoutDragCap() {
		// Flat or uphill never invents reserve.
		assertEquals(0, Forces.storeGain(0, 0), 1.0E-9);
		assertEquals(0, Forces.storeGain(-0.2, 0), 1.0E-9);

		// A tucked skier with little drag-capped energy still banks STORE_SHARE of downhill energy.
		double hill = 0.05 * 20; // 20-block drop
		double tucked = Forces.storeGain(hill, 0.04);
		assertEquals(0.04 + Forces.STORE_SHARE * (hill - 0.04), tucked, 1.0E-9);
		assertTrue(tucked / Forces.STORE_MOST > 0.25, "20-block tucked descent should fill a visible share of the bar");

		// Any drag-capped energy is still kept in full.
		assertEquals(hill, Forces.storeGain(hill, hill), 1.0E-9);
	}

	@Test
	void gentleSlowdownPreservesMostReserveIndependentlyOfStepCount() {
		double oneStep = Forces.storeDecay(1.2, 0.9, true);
		double tenSteps = 1;
		double speed = 1.2;
		for (int i = 0; i < 10; i++) {
			double next = speed - 0.03;
			tenSteps *= Forces.storeDecay(speed, next, true);
			speed = next;
		}
		assertEquals(oneStep, tenSteps, 1.0E-9, "sqrt decay must be tick-count invariant");
		assertTrue(oneStep > 0.85, "25% speed check on snow should keep >85% of stored energy");

		double harsh = Forces.storeDecay(1.2, 0.9, false);
		assertEquals((0.9 / 1.2) * (0.9 / 1.2), harsh, 1.0E-9);
		assertTrue(oneStep > harsh);
	}

	@Test
	void climbAllowanceNeverExceedsStartingPeakHead() {
		// Started from peak 140, now at 105 with kinetic energy 0.98 (19.6 blocks of head): 15.4 blocks headroom.
		double room = Forces.climbAllowance(140, 105, 0.98);
		assertEquals(Forces.SLIDE * (140 - 105) - 0.98, room, 1.0E-9);
		assertTrue(room > 0.7);

		// Once height + kinetic head reaches or exceeds peak, no climb repayment is allowed.
		assertEquals(0, Forces.climbAllowance(100, 95, Forces.SLIDE * 5), 1.0E-9);
		assertEquals(0, Forces.climbAllowance(100, 102, 0.1), 1.0E-9);
	}
}
