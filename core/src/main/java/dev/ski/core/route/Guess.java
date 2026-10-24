package dev.ski.core.route;

import dev.ski.core.map.MapPrediction;

/**
 * What can be told of ground that is not there to be looked at, from what the world is made out of: how
 * high the land was meant to be before it was cut into and built up, which is within a few blocks of how
 * high it is for the most part, and what grows there and whether snow lies. It can be asked from any thread.
 */
public abstract class Guess {
	public abstract void at(Ground country, int cell, int x, int z);

	/** Read from the data the world is generated from, so that every cell can be had as it is, and not a preview. */
	public boolean exact() {
		return false;
	}

	/** Vanilla maps use a coarse preview; data-backed generators can provide every requested cell. */
	public void map(Ground country) {
		MapPrediction.fill(country, this::at);
	}
}
