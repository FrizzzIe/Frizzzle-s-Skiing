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
		float wind = Mth.clamp((state.rush(1) - QUIET) / (LOUD - QUIET), 0, 1) * state.amount(1);
		volume = wind * 0.7F;
		pitch = 0.8F + wind * 0.5F;
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}
}
