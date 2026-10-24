package dev.ski.rider;

import dev.ski.core.rider.Forces;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class FallTest {
	/** Falls from rest, going {@code forward}, the way {@link Physics} does, and says how fast after {@code ticks}. */
	private static double fallen(double forward, int ticks) {
		double climb = 0;
		for (int falling = 0; falling < ticks; falling++) {
			climb -= Forces.GRAVITY;
			climb *= 1 - Physics.lift(falling, forward);
		}
		return -climb;
	}

	@Test
	void theFirstOfAFallIsFreeHoweverFastTheSkierGoes() {
		for (int falling = 0; falling <= Physics.FREE; falling++) {
			assertEquals(0, Physics.lift(falling, 3), "held up at tick " + falling);
		}
		assertEquals(Physics.FREE * Forces.GRAVITY, fallen(3, Physics.FREE), 1.0E-9);
	}

	@Test
	void theAirComesInByDegreesAndHoldsUpOnlyThoseGoingFast() {
		double before = 0;
		for (int falling = Physics.FREE; falling <= Physics.FREE + Physics.CATCHING; falling++) {
			double now = Physics.lift(falling, 3);
			assertTrue(now >= before, "less at tick " + falling);
			before = now;
		}
		assertEquals(before, Physics.lift(Physics.FREE + Physics.CATCHING * 5, 3));
		assertTrue(Physics.lift(100, 0.2) < Physics.lift(100, 1));
		assertEquals(0, Physics.lift(100, 0));
	}

	@Test
	void aLongFallGetsFasterThanAMinecraftFallBeforeItIsAGlide() {
		double terminal = fallen(3, 400);
		// Faster than the old glide's 0.585, and more than a block a tick: the ground comes up.
		assertTrue(terminal > 1.4 && terminal < 1.7, "terminal " + terminal);
		assertEquals(terminal, fallen(3, 600), 1.0E-6);
		// Still getting faster a good while after the free part, and through what it settles to: then held back to it.
		assertTrue(fallen(3, Physics.FREE) < fallen(3, Physics.FREE + 4) - 0.2);
		assertTrue(fallen(3, 30) > terminal);
		assertTrue(fallen(3, 40) > fallen(3, 60));
	}
}
