package dev.ski.rider;

/** Implemented by every player through a mixin: where a player's skiing state is kept. */
public interface RiderHolder {
	RiderState ski$state();
}
