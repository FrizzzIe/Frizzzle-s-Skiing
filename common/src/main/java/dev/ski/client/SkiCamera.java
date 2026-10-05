package dev.ski.client;

/** Implemented by the camera through a mixin. */
public interface SkiCamera {
	/** Puts the camera where a skier's head is and tilts it as that is tilted, once the game has set it up. */
	void ski$apply(float partialTick);
}
