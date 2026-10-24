package dev.ski.route;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PlannerTest {
	@Test
	void theCountryIsLookedAtForLongerAtATimeBehindAnOpenMapAndNoLongerOnceItIsShut() {
		try {
			for (long asked : new long[] {0, 1_500_000, 2_000_000, 3_000_000, 8_000_000}) {
				Planner.hurried = false;
				assertEquals(asked, Planner.slice(asked));
				Planner.hurried = true;
				// Most of a tick, and not all of one.
				assertEquals(30_000_000, Planner.slice(asked));
			}
			// What was to be looked at for longer than that still is.
			assertEquals(1_000_000_000L, Planner.slice(1_000_000_000L));
		} finally {
			Planner.hurried = false;
		}
	}
}
