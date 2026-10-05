package dev.ski;

/** Implemented by every player through a mixin: where a player's skiing state is kept. */
public interface SkiPlayer {
	SkiState ski$state();
}
