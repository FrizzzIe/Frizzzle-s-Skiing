package dev.ski.client.render;

/** Tracks whether the camera player's skis were already drawn in this world render pass. */
final class GearRenderPass {
	private int cameraPlayer;
	private boolean layered;

	void begin(int cameraPlayer) {
		this.cameraPlayer = cameraPlayer;
		layered = false;
	}

	void playerDrawn(int player) {
		if (player == cameraPlayer) {
			layered = true;
		}
	}

	boolean needsFirstPerson() {
		return !layered;
	}
}
