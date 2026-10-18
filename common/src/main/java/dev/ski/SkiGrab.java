package dev.ski;

import java.util.Locale;

import org.jetbrains.annotations.Nullable;

/**
 * A grab: a hand on the skis or the board in the air, the legs drawn up to it. Which one goes by what is
 * held of the keys that walk, which do nothing in the air else: none of them, or forward, back, left or
 * right, as it is begun.
 *
 * <p>What the hand does is in the axes of the player model, as {@link dev.ski.client.SkiPose} has them: the
 * arm that does it, the right if 1 and the left if -1, swung forward from straight down if {@code armX} is less
 * than nothing, and outward if {@code armZ} is more. On a board its rider stands across it, so forward is to
 * the toes and outward is along it, the left arm to the nose and the right to the tail.
 */
public enum SkiGrab {
	/** The right hand to the right ski, under the boot. */
	SAFETY(SkiGear.SKIS, 1, -0.35F, 0.2F),
	/** Reaching forward to the tips. */
	TIP(SkiGear.SKIS, 1, -1.1F, 0.15F),
	/** Back to the tails. */
	TAIL(SkiGear.SKIS, 1, 0.75F, 0.25F),
	/** The right hand across to the left ski. */
	MUTE(SkiGear.SKIS, 1, -0.55F, -0.4F),
	/** The left hand across to the right ski. */
	JAPAN(SkiGear.SKIS, -1, -0.55F, -0.4F),
	/** The back hand to the toe edge, between the feet. */
	INDY(SkiGear.BOARD, 1, -0.55F, 0.05F),
	/** The front hand out along the board to its nose. */
	NOSE(SkiGear.BOARD, -1, -0.2F, 0.95F),
	/** The back hand out along it to its tail. */
	BOARD_TAIL(SkiGear.BOARD, 1, -0.2F, 0.95F),
	/** The front hand behind, to the heel edge. */
	MELON(SkiGear.BOARD, -1, 0.55F, 0.1F),
	/** The front hand to the toe edge. */
	BOARD_MUTE(SkiGear.BOARD, -1, -0.55F, 0.05F);

	private static final SkiGrab[] ALL = values();

	public final SkiGear gear;
	public final int hand;
	public final float armX, armZ;

	SkiGrab(SkiGear gear, int hand, float armX, float armZ) {
		this.gear = gear;
		this.hand = hand;
		this.armX = armX;
		this.armZ = armZ;
	}

	/**
	 * The grab that is begun with these keys held.
	 *
	 * @param forward more than nothing for forward, less for back
	 * @param left    more than nothing for left, less for right
	 */
	public static SkiGrab of(SkiGear gear, double forward, double left) {
		boolean board = gear == SkiGear.BOARD;
		if (forward > 1.0E-3) {
			return board ? NOSE : TIP;
		}
		if (forward < -1.0E-3) {
			return board ? BOARD_TAIL : TAIL;
		}
		if (left > 1.0E-3) {
			return board ? MELON : MUTE;
		}
		if (left < -1.0E-3) {
			return board ? BOARD_MUTE : JAPAN;
		}
		return board ? INDY : SAFETY;
	}

	/** The key of what it is called. */
	public String key() {
		return "message.ski.grab." + name().toLowerCase(Locale.ROOT);
	}

	/** As it is sent: 0 for none, and one more than its place for each. */
	public static int code(@Nullable SkiGrab grab) {
		return grab == null ? 0 : grab.ordinal() + 1;
	}

	@Nullable
	public static SkiGrab of(int code) {
		return code > 0 && code <= ALL.length ? ALL[code - 1] : null;
	}
}
