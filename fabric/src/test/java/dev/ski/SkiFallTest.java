package dev.ski;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SkiFallTest {
	/** Falls from rest, going {@code forward}, the way {@link SkiPhysics} does, and says how fast after {@code ticks}. */
	private static double fallen(double forward, int ticks) {
		double climb = 0;
		for (int falling = 0; falling < ticks; falling++) {
			climb -= SkiPhysics.GRAVITY;
			climb *= 1 - SkiPhysics.lift(falling, forward);
		}
		return -climb;
	}

	@Test
	void theFirstOfAFallIsFreeHoweverFastTheSkierGoes() {
		for (int falling = 0; falling <= SkiPhysics.FREE; falling++) {
			assertEquals(0, SkiPhysics.lift(falling, 3), "held up at tick " + falling);
		}
		assertEquals(SkiPhysics.FREE * SkiPhysics.GRAVITY, fallen(3, SkiPhysics.FREE), 1.0E-9);
	}

	@Test
	void theAirComesInByDegreesAndHoldsUpOnlyThoseGoingFast() {
		double before = 0;
		for (int falling = SkiPhysics.FREE; falling <= SkiPhysics.FREE + SkiPhysics.CATCHING; falling++) {
			double now = SkiPhysics.lift(falling, 3);
			assertTrue(now >= before, "less at tick " + falling);
			before = now;
		}
		assertEquals(before, SkiPhysics.lift(SkiPhysics.FREE + SkiPhysics.CATCHING * 5, 3));
		assertTrue(SkiPhysics.lift(100, 0.2) < SkiPhysics.lift(100, 1));
		assertEquals(0, SkiPhysics.lift(100, 0));
	}

	@Test
	void aLongFallGetsFasterThanAMinecraftFallBeforeItIsAGlide() {
		double terminal = fallen(3, 400);
		// Faster than the old glide's 0.585, and more than a block a tick: the ground comes up.
		assertTrue(terminal > 1.4 && terminal < 1.7, "terminal " + terminal);
		assertEquals(terminal, fallen(3, 600), 1.0E-6);
		// Still getting faster a good while after the free part, and through what it settles to: then held back to it.
		assertTrue(fallen(3, SkiPhysics.FREE) < fallen(3, SkiPhysics.FREE + 4) - 0.2);
		assertTrue(fallen(3, 30) > terminal);
		assertTrue(fallen(3, 40) > fallen(3, 60));
	}
}
