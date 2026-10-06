package dev.ski.client;

import java.util.IdentityHashMap;
import java.util.Map;

import dev.ski.SkiState;
import dev.ski.SkiTerrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * Skis on one kind of ground, for as long as a skier is on it: either the running over it, which is how fast
 * they go, or the cutting into it of the edges, which is how hard those are worked. A skier has both going for
 * the ground they are on, and for a while those of the ground they came off, fallen silent.
 */
public class SkiSlideSound extends AbstractTickableSoundInstance {
	/** The speed below which skis make no sound, and the one at which their running is as loud and as high as it gets. */
	private static final float STILL = 0.1F, FAST = 0.9F;
	/** The working of the edges, as {@link SkiClient#edging} has it, that is as loud as it gets. */
	private static final float HARD = 2.5F;
	/**
	 * How much of the way to what it should be the loudness goes in a tick, which it does twice over: once to
	 * even out what it follows, and once more so as to set off without a start. The working of the edges is as
	 * unsteady as the hand that steers them, and a sound that kept up with it would be grainy.
	 */
	private static final float FOLLOW = 0.2F;
	/** How many ticks of silence end it: the skier has gone on to other ground. */
	private static final int SILENCE = 100;

	/** Which skiers have which of these going: for each kind of ground the running and then the edges. */
	private static final Map<Player, SkiSlideSound[]> GOING = new IdentityHashMap<>();

	private final Player player;
	private final int ground;
	private final boolean edge;
	private float evened, loud;
	private int silent;

	private SkiSlideSound(Player player, int ground, boolean edge) {
		super(edge ? SkiSounds.edge(ground) : SkiSounds.glide(ground), SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
		this.player = player;
		this.ground = ground;
		this.edge = edge;
		this.looping = true;
		this.delay = 0;
		this.volume = 0;
		this.x = player.getX();
		this.y = player.getY();
		this.z = player.getZ();
	}

	/** Sees to it that a skier is heard on the ground that they are on, if it has a sound. */
	static void on(Player player, SkiTerrain.Surface surface) {
		int ground = SkiSounds.ground(surface);
		if (ground < 0) {
			return;
		}
		// Those who have left are let go of, and those of a world that has been left with them.
		GOING.keySet().removeIf(other -> other.isRemoved() || other.level() != player.level());
		SkiSlideSound[] sounds = GOING.computeIfAbsent(player, key -> new SkiSlideSound[SkiSounds.GROUNDS * 2]);
		for (int i = ground * 2; i < ground * 2 + 2; i++) {
			if (SkiSounds.over(sounds[i])) {
				sounds[i] = new SkiSlideSound(player, ground, i % 2 != 0);
				Minecraft.getInstance().getSoundManager().play(sounds[i]);
			}
		}
	}

	@Override
	public void tick() {
		SkiState state = SkiState.of(player);
		if (player.isRemoved() || state.amount(1) <= 0 || silent > SILENCE) {
			stop();
			return;
		}
		x = player.getX();
		y = player.getY();
		z = player.getZ();

		SkiTerrain.Surface surface = SkiTerrain.surface(player);
		float speed = state.rush(1), run = Mth.clamp(speed / FAST, 0, 1);
		float heard = 0;
		if (state.skiing && SkiSounds.ground(surface) == ground) {
			// Nothing of it in the air, and it comes back as the skis do.
			heard = state.amount(1) * (1 - state.air(1)) * Mth.clamp(speed / STILL, 0, 1);
		}
		if (edge) {
			heard *= (float) Mth.clamp(SkiClient.edging(state) / HARD, 0, 1) * 0.7F;
			pitch = 0.95F + run * 0.1F;
		} else {
			heard *= 0.15F + run * 0.4F;
			pitch = 0.9F + run * 0.2F;
		}
		if (surface == SkiTerrain.Surface.POWDER) {
			// The skis run in it, out of sight and half out of hearing.
			pitch *= 0.85F;
		}
		evened += (heard - evened) * FOLLOW;
		loud += (evened - loud) * FOLLOW;
		volume = loud < 0.002F ? 0 : loud;
		silent = volume > 0 ? 0 : silent + 1;
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}
}
