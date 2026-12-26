package dev.ski.client.sound;

import dev.ski.rider.RiderState;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** The wind in a skier's ears, which is how fast they are going. */
public class WindSound extends AbstractTickableSoundInstance {
	/** The speed at which the wind is first heard, and the one at which it is as loud as it gets. */
	private static final float QUIET = 0.3F, LOUD = 1.4F;
	/** The speed of a fall at which the wind is all the louder for it that it gets. */
	private static final float ROARS = 1.2F;
	/** How much of a gust is left from one tick to the next, and how much louder and higher the wind is with the whole of one. */
	private static final float GUST_KEPT = 0.82F, GUST_LOUDER = 0.35F, GUST_HIGHER = 0.2F;

	/** A gust of wind in the ears, from something gone by close: from 0 to 1. */
	private static float gust;

	private final Player player;

	public WindSound(Player player) {
		super(SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
		this.player = player;
		this.looping = true;
		this.delay = 0;
		this.volume = 0;
	}

	@Override
	public void tick() {
		RiderState state = RiderState.of(player);
		if (player.isRemoved() || state.shown.amount(1) <= 0) {
			stop();
			return;
		}
		x = player.getX();
		y = player.getY();
		z = player.getZ();
		// The air goes by as fast as the skier goes through it, down as well as along; and a fall roars past what speed alone does.
		float along = state.shown.rush(1), down = state.shown.fall(1), amount = state.shown.amount(1);
		float wind = Mth.clamp(((float) Math.sqrt(along * along + down * down) - QUIET) / (LOUD - QUIET), 0, 1) * amount;
		float falling = Mth.clamp(down / ROARS, 0, 1) * amount;
		volume = Math.min(1, wind * 0.7F + falling * 0.3F + gust * GUST_LOUDER * amount);
		pitch = 0.8F + wind * 0.5F - falling * 0.1F + gust * GUST_HIGHER;
		gust *= GUST_KEPT;
	}

	/** Something went by close: the wind has a gust as hard as this, from 0 to 1, unless it has a harder one already. */
	public static void gust(float hard) {
		gust = Math.max(gust, Mth.clamp(hard, 0, 1));
	}

	/** Resets transient wind gust state on disconnect. */
	public static void reset() {
		gust = 0;
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}
}
