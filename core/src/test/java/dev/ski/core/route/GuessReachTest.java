package dev.ski.core.route;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class GuessReachTest {
	private static final class Counted extends Guess {
		final AtomicInteger calls = new AtomicInteger(), maps = new AtomicInteger();
		final int reach;
		final boolean exact;
		Counted(int reach, boolean exact) { this.reach = reach; this.exact = exact; }
		@Override public void at(Ground country, int cell, int x, int z) {
			calls.incrementAndGet();
			country.height[cell] = 100;
			country.kind[cell] = Route.OPEN;
		}
		@Override public boolean exact() { return exact; }
		@Override public void map(Ground country) {
			maps.incrementAndGet();
			country.guess(this);
		}
		@Override public int reach() { return reach; }
	}

	@Test void unlimitedGuessesAreNotWrapped() {
		Counted guess = new Counted(Integer.MAX_VALUE, false);
		assertSame(guess, guess.around(123, -456));
	}

	@Test void cellsPastTheReachOfThePlayerStayUnknownWithoutAsking() {
		for (boolean exact : new boolean[] {true, false}) {
			Counted inner = new Counted(256, exact);
			Guess near = inner.around(-1000, 2000);
			assertEquals(exact, near.exact());
			assertEquals(256, near.reach());
			Ground ground = new Ground(-1000 + 512, 2000, 32 * 32, 32);
			near.map(ground);
			assertEquals(0, inner.maps.get(), "A map partly out of reach must not be handed to the unbounded guess");
			int asked = 0;
			for (int cell = 0; cell < ground.kind.length; cell++) {
				int x = ground.fromX + cell % ground.side * ground.scale + ground.scale / 2;
				int z = ground.fromZ + cell / ground.side * ground.scale + ground.scale / 2;
				boolean inside = Math.max(Math.abs(x + 1000), Math.abs(z - 2000)) <= 256;
				// Cells this wide are sampled one by one by the preview too, so the edge is exact either way.
				assertEquals(inside, ground.kind[cell] != Route.UNSEEN, "Cell " + x + "," + z);
				if (inside) asked++;
			}
			assertTrue(asked > 0 && asked < ground.kind.length);
			assertEquals(asked, inner.calls.get());
		}
	}

	@Test void mapsWhollyInReachKeepTheGuessOwnWay() {
		Counted inner = new Counted(4096, true);
		Ground ground = new Ground(100, 100, 16 * 8, 8);
		inner.around(0, 0).map(ground);
		assertEquals(1, inner.maps.get());
		assertEquals(ground.kind.length, inner.calls.get());
	}
}
