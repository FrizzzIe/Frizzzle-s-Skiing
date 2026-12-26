package dev.ski.client;

import java.util.Locale;

import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import dev.ski.client.config.ClientConfig;
import dev.ski.client.fx.AirEffects;
import dev.ski.client.fx.FluidSpray;
import dev.ski.client.fx.SnowSpray;
import dev.ski.client.fx.Tracks;
import dev.ski.client.guide.RouteGuide;
import dev.ski.client.input.Radio;
import dev.ski.client.map.MapHud;
import dev.ski.client.sound.ModSounds;
import dev.ski.client.sound.SlideSound;
import dev.ski.client.sound.WindSound;
import dev.ski.network.AttitudePayload;
import dev.ski.network.ImpactPayload;
import dev.ski.network.StowPayload;
import dev.ski.rider.Attitude;
import dev.ski.rider.GearItem;
import dev.ski.rider.Grab;
import dev.ski.rider.RiderState;
import dev.ski.rider.Tricks;
import dev.ski.terrain.Terrain;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** What skiing throws up and sounds like, the keys that a skier has, and what they are told of what they have landed. */
public final class RiderClient {
	public static final String KEYS = "key.categories.ski";
	/** Steps out of the skis, to walk with them carried, and back into them. */
	public static final KeyMapping STOW = new KeyMapping("key.ski.stow", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, KEYS);
	/** Throw the weight forward and back, which in the air turns the skier over: the buttons on the side of a mouse. */
	public static final KeyMapping LEAN_FORWARD = new KeyMapping("key.ski.lean_forward", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_5, KEYS);
	public static final KeyMapping LEAN_BACK = new KeyMapping("key.ski.lean_back", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_4, KEYS);
	/** Throw it to a side, which in the air turns them over sideways. */
	public static final KeyMapping LEAN_LEFT = new KeyMapping("key.ski.lean_left", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_Z, KEYS);
	public static final KeyMapping LEAN_RIGHT = new KeyMapping("key.ski.lean_right", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_V, KEYS);
	/** Take hold of the skis in the air, held for as long as the key is: which grab it is goes by the keys that walk. */
	public static final KeyMapping GRAB = new KeyMapping("key.ski.grab", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_B, KEYS);
	private static final Quaternionf told = new Quaternionf();
	private static RiderState toldBy;
	private static int toldChest, toldCrash;
	@Nullable
	private static Grab toldGrab;
	/** Resend periodically so a player newly tracking us gets our current attitude even when it is held still. */
	private static final float CHANGED = 0.1F;
	private static final int RESEND = 20;

	/** The speed from which a pole is put in only lightly, and the slope, in degrees, up which it is put in as hard as can be. */
	private static final double POLE_LIGHT = 0.5;
	private static final float POLE_STEEP = 20;

	@Nullable
	private static WindSound wind;

	private RiderClient() {
	}

	/** To be called once, when the client starts. */
	public static void init() {
		RiderState.clientHook = RiderClient::tick;
	}

	/** Releases per-session references (player state and sounds) on disconnect. */
	public static void reset() {
		told.identity();
		toldBy = null;
		toldChest = 0;
		toldCrash = 0;
		toldGrab = null;
		wind = null;
		SlideSound.reset();
		WindSound.reset();
		Tracks.reset();
		AirEffects.reset();
	}

	/** Called each tick for the player of this client, before they are moved. */
	public static void keys(Player player) {
		while (STOW.consumeClick()) {
			if (GearItem.carriedBy(player) && !RiderState.of(player).isCrashing()) {
				ClientNetwork.send(StowPayload.INSTANCE);
			}
		}
		RouteGuide.tick(player);
		MapHud.tick(player);
	}

	/**
	 * Called each tick for the player of this client, when the keys that the game moves them by have been read:
	 * which way they throw their weight, by the keys for that, and whatever their sticks have to say.
	 */
	public static void sticks(LocalPlayer player) {
		RiderState state = RiderState.of(player);
		lean(state, (LEAN_FORWARD.isDown() ? 1 : 0) - (LEAN_BACK.isDown() ? 1 : 0), (LEAN_RIGHT.isDown() ? 1 : 0) - (LEAN_LEFT.isDown() ? 1 : 0));
		state.airRateScale = ClientConfig.airRate / Tricks.AIR_RATE;
		state.walls = ClientConfig.walls;
		state.radioControlled = false;
		state.plough = 1;
		state.eased = false;
		state.grabbing = GRAB.isDown();
		Radio.tick(player, state, player.input);
	}

	/**
	 * What the keys have to say of where the weight is thrown: forward if {@code weight} is 1 and back if -1, to
	 * the right if {@code side} is 1 and to the left if -1. On the ground they do nothing else, and so one that
	 * is held there with a jump is what the jump is meant for, and is still that in the tick that it is let go
	 * in. There is no key to turn round by.
	 */
	public static void lean(RiderState state, int weight, int side) {
		state.weight = state.readyWeight = weight;
		state.side = state.readySide = side;
		state.yaw = state.readyYaw = 0;
	}

	/**
	 * What a skier is told that they landed, by the name that it goes by where it has one.
	 *
	 * @param flips  the turns head over heels, forwards if positive
	 * @param rolls  the turns over sideways, to the right if positive
	 * @param spun   how far round the skis were turned, in degrees
	 * @param corked whether that was done leaning well over: forwards if 1, any other way if -1
	 * @return null if it was nothing to speak of
	 */
	@Nullable
	public static Component trick(int flips, int rolls, int spun, int corked) {
		return trick(flips, rolls, spun, corked, 0);
	}

	/**
	 * What the rider of a board is told that they landed, and a skier too. A board is turned round frontside or
	 * backside, which is with the chest or the back the first to face down the way gone: and so by which side
	 * of the board the chest is to, as much as by which way it was turned. One who rode into it the other way
	 * about than they set off did it switch.
	 *
	 * @param rode which side of the board the chest was to: 1 for the right of where it went, -1 for the left, and 0 on skis
	 */
	@Nullable
	public static Component trick(int flips, int rolls, int spun, int corked, int rode) {
		Component told = named(flips, rolls, spun, corked, rode);
		return told == null || rode >= 0 ? told : Component.translatable("message.ski.switch", told);
	}

	/** A flight of this many ticks that came down untidily is told of so, though nothing was done in it. */
	private static final int TOLD_FLOWN = 20;

	/**
	 * What a skier is told of a landing: the grab first, if one counted, then what they turned, and how they came
	 * down after it. A clean landing is told of only with something to be clean after.
	 *
	 * @param trick   what they turned, as {@link #trick(int, int, int, int, int)} has it
	 * @param grab    the grab that counted, if any
	 * @param landing how it came down, if it was a landing on the skis
	 * @param flown   for how many ticks they were in the air
	 */
	@Nullable
	public static Component landed(@Nullable Component trick, @Nullable Grab grab, @Nullable RiderState.Landing landing, int flown) {
		Component told = trick;
		if (grab != null) {
			Component held = Component.translatable(grab.key());
			told = told == null ? held : Component.translatable("message.ski.and", held, told);
		}
		if (landing == null) {
			return told;
		}
		String how = landing.name().toLowerCase(Locale.ROOT);
		if (told == null) {
			return landing == RiderState.Landing.CLEAN || flown < TOLD_FLOWN ? null : Component.translatable("message.ski." + how);
		}
		return Component.translatable("message.ski.landed." + how, told);
	}

	@Nullable
	private static Component named(int flips, int rolls, int spun, int corked, int rode) {
		int round = Math.abs(spun);
		if (flips != 0 && rolls == 0 && round > 0) {
			// Over and round at once.
			Component named = Component.translatable(flips > 0 ? "message.ski.misty" : "message.ski.rodeo", round);
			return Math.abs(flips) > 1 ? Component.translatable("message.ski.times", named, Math.abs(flips)) : named;
		}
		if (flips == 0 && rolls == 0 && corked != 0 && round >= 360) {
			// Round, and not upright for it, but never right over.
			return Component.translatable(corked > 0 ? "message.ski.bio" : "message.ski.cork", round);
		}
		Component told = null;
		if (flips != 0) {
			told = Component.translatable(flips > 0 ? "message.ski.front_flip" : "message.ski.back_flip", Math.abs(flips));
		}
		if (rolls != 0) {
			Component rolled = Component.translatable(rolls > 0 ? "message.ski.right_flip" : "message.ski.left_flip", Math.abs(rolls));
			told = told == null ? rolled : Component.translatable("message.ski.and", told, rolled);
		}
		if (round > 0) {
			Component turned = Component.translatable(rode == 0 ? "message.ski.spin" : spun * rode < 0 ? "message.ski.frontside" : "message.ski.backside", round);
			told = told == null ? turned : Component.translatable("message.ski.and", told, turned);
		}
		return told;
	}

	/**
	 * How hard a skier works their edges: slipping sideways, turning at speed, and braking. Around 1 in a turn
	 * and several times that in one that is thrown, or in a stop from speed.
	 */
	/** How many ticks apart water is heard to be run over, and lava to spit at what does. */
	private static final int WASHES = 4, SPITS = 5;
	/** A landing harder than this, as a speed into the ground, is heard to thud as well, and as loud as can be at this much harder. */
	private static final float THUD = 0.45F, THUDDING = 0.5F;

	public static double edging(RiderState state) {
		return state.skid * 8 + Math.abs(state.turn) / 14 * state.speed * 2 + (state.braking ? state.speed * 4 : 0);
	}

	/** Called at the end of each tick of a player seen skiing. */
	private static void tick(Player player, RiderState state) {
		if (player.isLocalPlayer()) {
			int crashCode = state.crashCode();
			if (toldBy != state || toldChest != state.chest || toldGrab != state.grab || toldCrash != crashCode || player.tickCount % RESEND == 0
					|| Attitude.difference(state.attitude, told) >= CHANGED) {
				ClientNetwork.send(new AttitudePayload(player.getId(), state.attitude, state.chest < 0, state.grab, crashCode));
				told.set(state.attitude);
				toldBy = state;
				toldChest = state.chest;
				toldGrab = state.grab;
				toldCrash = crashCode;
			}
			if (state.pendingLanding != null) {
				ClientNetwork.send(new ImpactPayload(state.pendingLanding));
			}
			if (state.pendingWall != null) {
				ClientNetwork.send(new ImpactPayload(state.pendingWall));
			}
		}
		if (player.isLocalPlayer() && ModSounds.over(wind)) {
			wind = new WindSound(player);
			Minecraft.getInstance().getSoundManager().play(wind);
		}
		if (!state.skiing || player.isInvisible()) {
			return;
		}
		Level level = player.level();
		RandomSource random = player.getRandom();
		// On top of the snow, though the skier may run deep in it.
		double x = player.getX(), y = player.getY() + state.shown.lift(player, 1) + state.shown.sunk(1), z = player.getZ();
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		Surface surface = Terrain.surface(player);
		boolean powder = surface == Surface.POWDER, snow = powder || surface == Surface.SNOW;
		boolean lava = surface == Surface.LAVA;
		BlockState under = level.getBlockState(player.getOnPos());
		SoundEvent fall = powder ? SoundEvents.POWDER_SNOW_FALL : snow ? SoundEvents.SNOW_FALL : surface == Surface.GRASS ? SoundEvents.GRASS_FALL
				: lava ? SoundEvents.BUCKET_EMPTY_LAVA : surface.fluid() ? SoundEvents.PLAYER_SPLASH : SoundEvents.GENERIC_SMALL_FALL;

		if (state.hit > 0.12F) {
			// Coming down, or running into something.
			float hard = Math.min(1, state.hit / 0.6F);
			level.playLocalSound(x, y, z, fall, SoundSource.PLAYERS, 0.4F + hard * 0.6F,
					0.7F + random.nextFloat() * 0.3F, false);
			if (state.hit > THUD) {
				// Come down from high enough, it is a weight that lands, and is heard low under the rest.
				level.playLocalSound(x, y, z, fall, SoundSource.PLAYERS, Math.min(1, (state.hit - THUD) / THUDDING),
						0.5F + random.nextFloat() * 0.1F, false);
			}
			if (snow) {
				SnowSpray.landed(player, state, powder, x, y, z, hard);
			} else if (surface.fluid()) {
				FluidSpray.landed(player, state, surface, x, y, z, hard);
			}
		}
		if (state.cracked) {
			// Through the crust: a crack of the frozen skin, low, and the powder under it giving way.
			level.playLocalSound(x, y, z, SoundEvents.SNOW_BREAK, SoundSource.PLAYERS, 0.9F, 0.55F + random.nextFloat() * 0.15F, false);
			level.playLocalSound(x, y, z, SoundEvents.POWDER_SNOW_BREAK, SoundSource.PLAYERS, 0.6F, 0.7F + random.nextFloat() * 0.15F, false);
			SnowSpray.landed(player, state, true, x, y, z, 0.45F);
		}
		if (state.crashed) {
			level.playLocalSound(x, y, z, SoundEvents.PLAYER_BIG_FALL, SoundSource.PLAYERS, 0.8F, 0.8F + random.nextFloat() * 0.2F, false);
		}
		if (state.crashPhase == RiderState.CrashPhase.TUMBLE && !state.airborne && state.speed > 0.08 && snow && player.tickCount % 2 == 0) {
			SnowSpray.landed(player, state, powder, x, y, z, 0.35F);
			if (player.tickCount % 4 == 0) {
				level.playLocalSound(x, y, z, fall, SoundSource.PLAYERS, 0.35F, 0.65F + random.nextFloat() * 0.15F, false);
			}
		}
		if (player.isLocalPlayer()) {
			Component did;
			if (state.crashed) {
				String key = switch (state.crashCause) {
					case IMPACT -> "message.ski.crashed.impact";
					case EDGE_CATCH -> "message.ski.crashed.edge";
					case WALL -> "message.ski.crashed.wall";
					default -> "message.ski.crashed";
				};
				did = Component.translatable(key);
			} else {
				did = landed(trick(state.landed, state.rolled, state.spun, state.corked, state.rode), state.grabbed, state.landing, state.flown);
			}
			if (did != null) {
				player.displayClientMessage(did, true);
			}
		}
		int poles = (RiderState.pole(player, InteractionHand.MAIN_HAND) ? 1 : 0) + (RiderState.pole(player, InteractionHand.OFF_HAND) ? 1 : 0);
		if (state.struck && poles > 0) {
			// The poles go in, as hard as they are about to be pushed on: hardest to get going and to get up a hill,
			// lightly when the skier is under way and they only keep them so, and half as hard if there is one of them.
			float slow = 1 - (float) Math.min(1, state.speed / POLE_LIGHT), uphill = Mth.clamp(-state.shown.pitch(1) / POLE_STEEP, 0, 1);
			float force = Math.min(1, 0.3F + slow * 0.45F + uphill * 0.4F) * poles / 2;
			int ground = ModSounds.ground(surface);
			level.playLocalSound(x, y, z, surface.fluid() ? SoundEvents.GENERIC_SPLASH : ground < 0 ? under.getSoundType().getHitSound() : ModSounds.pole(ground), SoundSource.PLAYERS,
					0.12F + force * 0.45F, (powder ? 0.85F : 1) * (1.1F - force * 0.25F + random.nextFloat() * 0.08F), false);
		}
		if (player.isLocalPlayer()) {
			AirEffects.tick(player, state);
		}
		if (state.airborne || state.onWall() || state.speed < 0.05) {
			return;
		}

		// The harder the edges are worked, the more flies and the louder they scrape.
		double edging = edging(state);
		if (surface.fluid()) {
			// Water and lava are heard as themselves: the one washed through, the faster the higher, and the other spitting and hissing at the skis.
			FluidSpray.thrown(player, state, surface, x, y, z);
			float loud = (float) Math.min(0.5, 0.08 + state.speed * 0.2 + edging * 0.08);
			if (lava) {
				if (player.tickCount % SPITS == 0) {
					level.playLocalSound(x, y, z, random.nextInt(3) == 0 ? SoundEvents.LAVA_EXTINGUISH : SoundEvents.LAVA_POP, SoundSource.PLAYERS, loud * 0.6F,
							1.3F + random.nextFloat() * 0.5F, false);
				}
			} else if (player.tickCount % WASHES == 0) {
				level.playLocalSound(x, y, z, SoundEvents.GENERIC_SWIM, SoundSource.PLAYERS, loud,
						(float) (1.1 + Math.min(0.6, state.speed * 0.5) + random.nextFloat() * 0.15), false);
			}
		} else if (surface.skiable()) {
			if (surface != Surface.GRASS) {
				SnowSpray.thrown(player, state, surface, x, y, z);
				Tracks.on(player, state, surface, x, y, z);
			} else if (!under.isAir()) {
				// Grass gives up bits of itself, and only what the edges cut loose: to the outside of the turn, or ahead when braking.
				ParticleOptions torn = new BlockParticleOption(ParticleTypes.BLOCK, under);
				double side = -Math.signum(state.turn) * Math.min(0.12, edging * 0.05), ahead = state.speed * (state.braking ? 0.7 : 0.25);
				for (int i = Mth.floor(Math.min(8, edging * 0.5) + random.nextDouble()); i > 0; i--) {
					double across = (random.nextDouble() - 0.5) * 0.7, along = (random.nextDouble() - 0.7) * 0.9;
					level.addParticle(torn, x + headX * along - headZ * across, y + 0.05 + random.nextDouble() * 0.1, z + headZ * along + headX * across,
							headX * ahead - headZ * side + (random.nextDouble() - 0.5) * 0.04, 0.02 + random.nextDouble() * Math.min(0.14, 0.03 + edging * 0.04),
							headZ * ahead + headX * side + (random.nextDouble() - 0.5) * 0.04);
				}
			}
			if (state.loosed) {
				// The edges let go, and the skis are off sideways: the louder the faster.
				level.playLocalSound(x, y, z, ModSounds.loose(ModSounds.ground(surface)), SoundSource.PLAYERS, (float) Math.min(0.6, 0.15 + state.skid * 0.5),
						(powder ? 0.85F : 1) * (0.95F + random.nextFloat() * 0.1F), false);
			}
			SlideSound.on(player, surface);
		} else if (player.tickCount % (state.speed > 0.5 ? 3 : 5) == 0) {
			// Skis were not made for this, and it has no sound that goes on: they grind over it in fits and starts.
			float loud = (float) Math.min(0.6, 0.06 + state.speed * 0.12 + edging * 0.12);
			level.playLocalSound(x, y, z, SoundEvents.GRAVEL_STEP, SoundSource.PLAYERS, loud,
					(float) (0.55 + Math.min(0.5, state.speed * 0.35) + random.nextFloat() * 0.15), false);
		}
	}
}
