package dev.ski.client.sound;

import org.jetbrains.annotations.Nullable;

import dev.ski.Ski;
import dev.ski.terrain.Terrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.sounds.SoundEvent;

/**
 * The sounds that are the mod's own. They are only ever played by the client that hears them, none being sent
 * for by the server, so they are in no registry: sounds.json has them, which is all that playing one takes.
 */
public final class ModSounds {
	/** Skis running over the ground, by what it is: snow, ice and grass. Each goes on without a seam. */
	private static final SoundEvent[] GLIDE = {sound("glide.snow"), sound("glide.ice"), sound("glide.grass")};
	/** What the edges add when they are made to cut into it. */
	private static final SoundEvent[] EDGE = {sound("edge.snow"), sound("edge.ice"), sound("edge.grass")};
	/** What they add when the edges have let go, and the skis go sideways over it. */
	private static final SoundEvent[] SKID = {sound("skid.snow"), sound("skid.ice"), sound("skid.grass")};
	/** The edges letting go. */
	private static final SoundEvent[] LOOSE = {sound("loose.snow"), sound("loose.ice"), sound("loose.grass")};
	/** A pole put in it. */
	private static final SoundEvent[] POLE = {sound("pole.snow"), sound("pole.ice"), sound("pole.grass")};

	/** How many kinds of ground have sounds of their own. */
	static final int GROUNDS = 3;

	private ModSounds() {
	}

	private static SoundEvent sound(String name) {
		return SoundEvent.createVariableRangeEvent(Ski.id(name));
	}

	/** Which of the kinds of ground that are heard a surface is: powder snow is snow, only duller. Negative for what skis do not slide on, and for water and lava, which are heard as themselves. */
	public static int ground(Terrain.Surface surface) {
		return switch (surface) {
			case SNOW, POWDER -> 0;
			case ICE -> 1;
			case GRASS -> 2;
			case NONE, WATER, LAVA -> -1;
		};
	}

	static SoundEvent glide(int ground) {
		return GLIDE[ground];
	}

	static SoundEvent edge(int ground) {
		return EDGE[ground];
	}

	static SoundEvent skid(int ground) {
		return SKID[ground];
	}

	public static SoundEvent loose(int ground) {
		return LOOSE[ground];
	}

	public static SoundEvent pole(int ground) {
		return POLE[ground];
	}

	/**
	 * Whether a sound that goes on is not heard and will not be again unless begun anew: for never having been,
	 * for having stopped itself, or for having been stopped with all else that sounded, as on leaving a world.
	 */
	public static boolean over(@Nullable TickableSoundInstance sound) {
		return sound == null || sound.isStopped() || !Minecraft.getInstance().getSoundManager().isActive(sound);
	}
}
