package dev.ski.core.route;

import dev.ski.core.map.MapPrediction;

/**
 * What can be told of ground that is not there to be looked at, from what the world is made out of: how
 * high the land was meant to be before it was cut into and built up, which is within a few blocks of how
 * high it is for the most part, and what grows there and whether snow lies. It can be asked from any thread.
 */
public abstract class Guess {
	/** As far from the player as the widest map once reached, in blocks: generators whose cost grows with area keep to this. */
	public static final int FAR = 24_576;

	public abstract void at(Ground country, int cell, int x, int z);

	/** Read from the data the world is generated from, so that every cell can be had as it is, and not a preview. */
	public boolean exact() {
		return false;
	}

	/** Vanilla maps use a coarse preview; data-backed generators can provide every requested cell. */
	public void map(Ground country) {
		MapPrediction.fill(country, this::at);
	}

	/**
	 * How far from the player who asks, in blocks either way, it is worth guessing at all: past this cells stay
	 * unknown. Pure noise costs the same for each cell wherever it is, but a generator that simulates or downloads
	 * regions pays for every new one, and a wide map would otherwise ask it for hundreds of them at once.
	 */
	public int reach() {
		return Integer.MAX_VALUE;
	}

	/** This guess, kept to its {@linkplain #reach() reach} of a place: the same guess where that is unlimited. */
	public final Guess around(int x, int z) {
		int reach = reach();
		return reach == Integer.MAX_VALUE ? this : new Near(this, x, z, reach);
	}

	private static final class Near extends Guess {
		private final Guess guess;
		private final int x, z, reach;

		Near(Guess guess, int x, int z, int reach) {
			this.guess = guess;
			this.x = x;
			this.z = z;
			this.reach = reach;
		}

		@Override
		public void at(Ground country, int cell, int x, int z) {
			if (Math.max(Math.abs((long) x - this.x), Math.abs((long) z - this.z)) <= reach) guess.at(country, cell, x, z);
		}

		@Override
		public boolean exact() {
			return guess.exact();
		}

		@Override
		public void map(Ground country) {
			long half = (long) country.side * country.scale / 2, middleX = country.fromX + half, middleZ = country.fromZ + half;
			if (Math.max(Math.abs(middleX - x), Math.abs(middleZ - z)) + half <= reach) guess.map(country);
			else if (guess.exact()) country.guess(this);
			else MapPrediction.fill(country, this::at);
		}

		@Override
		public int reach() {
			return reach;
		}
	}
}
