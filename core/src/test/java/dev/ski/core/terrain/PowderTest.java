package dev.ski.core.terrain;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PowderTest {
	@Test
	void standingSkisGoThroughTheAirInFreshSnowAndNoFurtherThanTheKnees() {
		assertEquals(0, Powder.rest(0, 1));
		assertEquals(0.25 * Powder.COMPACT, Powder.rest(0.25, 1), 1e-12);
		assertEquals(Powder.MOST, Powder.rest(5, 1), 1e-12);
		assertTrue(Powder.rest(0.5, 1.3) < Powder.rest(0.5, 1), "a board floats better than skis");
		assertEquals(0, Powder.rest(Double.NaN, 1));
	}

	@Test
	void speedHoldsTheSkisUp() {
		double fresh = 1;
		assertEquals(Powder.rest(fresh, 1), Powder.sink(fresh, 0, 1), 1e-12);
		assertEquals(Powder.rest(fresh, 1) / 2, Powder.sink(fresh, Powder.PLANE, 1), 1e-12);
		double last = Double.POSITIVE_INFINITY;
		for (double speed = 0; speed <= 2; speed += 0.05) {
			double sink = Powder.sink(fresh, speed, 1);
			assertTrue(sink < last);
			last = sink;
		}
		assertTrue(Powder.sink(fresh, 1.5, 1) < 0.1 * Powder.MOST, "fast enough, the skis all but ride on top");
	}

	@Test
	void ploughingIsHardestAtMiddlingSpeedsAndEasesOnceThePlaningStarts() {
		double fresh = 1, hardest = 0, at = 0;
		for (double speed = 0.01; speed <= 2; speed += 0.01) {
			double plough = Powder.plough(Powder.sink(fresh, speed, 1), speed);
			assertTrue(plough >= 0 && plough < speed);
			if (plough > hardest) {
				hardest = plough;
				at = speed;
			}
		}
		// With sink ∝ 1 / (1 + (v / PLANE)²) and plough ∝ sink v², it would grow to a limit; it is the share of the
		// speed lost that is most at middling speeds, and that is what a skier feels.
		double share = 0, shareAt = 0;
		for (double speed = 0.01; speed <= 2; speed += 0.01) {
			double lost = Powder.plough(Powder.sink(fresh, speed, 1), speed) / speed;
			if (lost > share) {
				share = lost;
				shareAt = speed;
			}
		}
		assertEquals(Powder.PLANE, shareAt, 0.011);
		assertTrue(hardest > 0 && at > shareAt);
		assertEquals(0, Powder.plough(0, 1));
		assertEquals(0, Powder.plough(0.5, 0));
	}

	@Test
	void trenchIsDeeperThanTheSinkAndNeverDeeperThanTheSnow() {
		for (double speed = 0; speed <= 2; speed += 0.05) {
			for (double fresh = 0.25; fresh <= 1; fresh += 0.25) {
				double trench = Powder.trench(fresh, speed, 1);
				assertTrue(trench <= fresh + 1e-12);
				assertTrue(trench >= Powder.sink(fresh, speed, 1));
				assertTrue(Powder.trench(fresh, speed, 1.4) < trench);
			}
		}
		// Most of a block deep in a block of powder at a middling speed, as it shows, and less going fast.
		assertTrue(Powder.trench(1, 0.5, 1) >= 0.7);
		assertTrue(Powder.trench(1, 1.5, 1) < Powder.trench(1, 0.5, 1));
		assertEquals(0, Powder.trench(0, 0.5, 1));
	}

	@Test
	void skisPlungeQuicklyAndRiseSlowly() {
		assertEquals(Powder.PLUNGE, Powder.settle(0, 1), 1e-12);
		assertEquals(0.05, Powder.settle(0, 0.05), 1e-12);
		assertEquals(0.5 - Powder.RISE, Powder.settle(0.5, 0), 1e-12);
		assertEquals(0.49, Powder.settle(0.5, 0.49), 1e-12);
	}
}
