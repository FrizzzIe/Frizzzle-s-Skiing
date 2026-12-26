package dev.ski.client.sound;

import java.util.IdentityHashMap;
import java.util.Map;

import dev.ski.client.RiderClient;
import dev.ski.compat.microvoxel.DeepSnow;
import dev.ski.core.terrain.Surface;
import dev.ski.rider.RiderState;
import dev.ski.terrain.Terrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * Skis on one kind of ground, for as long as a skier is on it: the running over it, which is how fast they go,
 * or the cutting into it of the edges, which is how hard those are worked, or the sliding over it sideways,
 * which is how fast they do that. A skier has all three going for the ground they are on, and for a while
 * those of the ground they came off, fallen silent.
 */
public class SlideSound extends AbstractTickableSoundInstance {
	/** The speed below which skis make no sound, and the one at which their running is as loud and as high as it gets. */
	private static final float STILL = 0.1F, FAST = 0.9F;
	/** The working of the edges, as {@link RiderClient#edging} has it, that is as loud as it gets, and the speed sideways that is. */
	private static final float HARD = 2.5F, SIDEWAYS = 0.5F;
	/** Which of the three a sound is. */
	private static final int RUN = 0, EDGE = 1, SKID = 2, KINDS = 3;
	/**
	 * How much of the way to what it should be the loudness goes in a tick, which it does twice over: once to
	 * even out what it follows, and once more so as to set off without a start. The working of the edges is as
	 * unsteady as the hand that steers them, and a sound that kept up with it would be grainy. A slide is not:
	 * it begins all at once and wears off evenly, and is followed faster.
	 */
	private static final float FOLLOW = 0.2F, FOLLOW_SKID = 0.4F;
	/** How many ticks of silence end it: the skier has gone on to other ground. */
	private static final int SILENCE = 100;

	/** Which skiers have which of these going: for each kind of ground the running, the edges and the sliding. */
	private static final Map<Player, SlideSound[]> GOING = new IdentityHashMap<>();

	private final Player player;
	private final int ground;
	private final int kind;
	private float evened, loud;
	private int silent;

	private SlideSound(Player player, int ground, int kind) {
		super(kind == EDGE ? ModSounds.edge(ground) : kind == SKID ? ModSounds.skid(ground) : ModSounds.glide(ground), SoundSource.PLAYERS,
				SoundInstance.createUnseededRandom());
		this.player = player;
		this.ground = ground;
		this.kind = kind;
		this.looping = true;
		this.delay = 0;
		this.volume = 0;
		this.x = player.getX();
		this.y = player.getY();
		this.z = player.getZ();
	}

	/** Clears tracked player sound instances on disconnect so old levels can be collected. */
	public static void reset() {
		GOING.clear();
	}

	/** Sees to it that a skier is heard on the ground that they are on, if it has a sound. */
	public static void on(Player player, Surface surface) {
		int ground = ModSounds.ground(surface);
		if (ground < 0) {
			return;
		}
		// Those who have left are let go of, and those of a world that has been left with them.
		GOING.keySet().removeIf(other -> other.isRemoved() || other.level() != player.level());
		SlideSound[] sounds = GOING.computeIfAbsent(player, key -> new SlideSound[ModSounds.GROUNDS * KINDS]);
		for (int i = ground * KINDS; i < (ground + 1) * KINDS; i++) {
			if (ModSounds.over(sounds[i])) {
				sounds[i] = new SlideSound(player, ground, i % KINDS);
				Minecraft.getInstance().getSoundManager().play(sounds[i]);
			}
		}
	}

	@Override
	public void tick() {
		RiderState state = RiderState.of(player);
		if (player.isRemoved() || state.shown.amount(1) <= 0 || silent > SILENCE) {
			stop();
			return;
		}
		x = player.getX();
		y = player.getY();
		z = player.getZ();

		Surface surface = Terrain.surface(player);
		float speed = state.shown.rush(1), run = Mth.clamp(speed / FAST, 0, 1);
		float heard = 0;
		if (state.skiing && ModSounds.ground(surface) == ground) {
			// Nothing of it in the air, and it comes back as the skis do.
			heard = state.shown.amount(1) * (1 - state.shown.air(1)) * Mth.clamp(speed / STILL, 0, 1);
		}
		if (kind == EDGE) {
			heard *= (float) Mth.clamp(RiderClient.edging(state) / HARD, 0, 1) * 0.7F;
			pitch = 0.95F + run * 0.1F;
		} else if (kind == SKID) {
			heard *= (float) Mth.clamp(Math.abs(state.slide) / SIDEWAYS, 0, 1) * 0.8F;
			pitch = 0.9F + run * 0.15F;
		} else {
			float carry = state.shown.carrying(1);
			heard *= 0.15F + run * 0.4F + carry * 0.05F;
			pitch = 0.9F + run * 0.2F + carry * 0.04F;
		}
		if (surface == Surface.POWDER || state.broken) {
			// The skis run in it, out of sight and half out of hearing.
			pitch *= 0.85F;
		} else if (state.cover == DeepSnow.CRUST) {
			// On top of a crust, which is frozen, and rattles under them.
			heard *= 1.25F;
			pitch *= 1.12F;
		} else if (state.cover == DeepSnow.WIND) {
			// Wind slab is pressed hard, and scrapes a little sharper than snow.
			heard *= 1.1F;
			pitch *= 1.05F;
		}
		float follow = kind == SKID ? FOLLOW_SKID : FOLLOW;
		evened += (heard - evened) * follow;
		loud += (evened - loud) * follow;
		volume = loud < 0.002F ? 0 : loud;
		silent = volume > 0 ? 0 : silent + 1;
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}
}
