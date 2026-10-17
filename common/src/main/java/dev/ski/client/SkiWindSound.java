package dev.ski.client;

import dev.ski.SkiState;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** The wind in a skier's ears, which is how fast they are going. */
public class SkiWindSound extends AbstractTickableSoundInstance {
	/** The speed at which the wind is first heard, and the one at which it is as loud as it gets. */
	private static final float QUIET = 0.3F, LOUD = 1.4F;
	/** The speed of a fall at which the wind is all the louder for it that it gets. */
	private static final float ROARS = 1.2F;

	private final Player player;

	public SkiWindSound(Player player) {
		super(SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
		this.player = player;
		this.looping = true;
		this.delay = 0;
		this.volume = 0;
	}

	@Override
	public void tick() {
		SkiState state = SkiState.of(player);
		if (player.isRemoved() || state.amount(1) <= 0) {
			stop();
			return;
		}
		x = player.getX();
		y = player.getY();
		z = player.getZ();
		// The air goes by as fast as the skier goes through it, down as well as along; and a fall roars past what speed alone does.
		float along = state.rush(1), down = state.fall(1), amount = state.amount(1);
		float wind = Mth.clamp(((float) Math.sqrt(along * along + down * down) - QUIET) / (LOUD - QUIET), 0, 1) * amount;
		float falling = Mth.clamp(down / ROARS, 0, 1) * amount;
		volume = wind * 0.7F + falling * 0.3F;
		pitch = 0.8F + wind * 0.5F - falling * 0.1F;
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}
}
