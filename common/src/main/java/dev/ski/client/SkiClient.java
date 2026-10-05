package dev.ski.client;

import org.jetbrains.annotations.Nullable;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import dev.ski.SkiState;
import dev.ski.SkiTerrain;
import dev.ski.SkisItem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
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

/** What skiing throws up and sounds like, and the keys that a skier has. */
public final class SkiClient {
	private static final String KEYS = "key.categories.ski";
	/** Steps out of the skis, to walk with them carried, and back into them. */
	public static final KeyMapping STOW = new KeyMapping("key.ski.stow", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, KEYS);
	/** Throw the weight forward and back, which in the air turns the skier over: the buttons on the side of a mouse. */
	public static final KeyMapping LEAN_FORWARD = new KeyMapping("key.ski.lean_forward", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_5, KEYS);
	public static final KeyMapping LEAN_BACK = new KeyMapping("key.ski.lean_back", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_4, KEYS);
	/** Set by the loader: tells the server that the player wants out of their skis, or back into them. */
	@Nullable
	public static Runnable stow;

	@Nullable
	private static SkiWindSound wind;

	private SkiClient() {
	}

	/** To be called once, when the client starts. */
	public static void init() {
		SkiState.clientHook = SkiClient::tick;
	}

	/** Called each tick for the player of this client, before they are moved. */
	public static void keys(Player player) {
		SkiState.of(player).weight = (LEAN_FORWARD.isDown() ? 1 : 0) - (LEAN_BACK.isDown() ? 1 : 0);
		while (STOW.consumeClick()) {
			if (stow != null && SkisItem.carriedBy(player)) {
				stow.run();
			}
		}
	}

	/** Called at the end of each tick of a player seen skiing. */
	private static void tick(Player player, SkiState state) {
		if (player.isLocalPlayer() && (wind == null || wind.isStopped())) {
			wind = new SkiWindSound(player);
			Minecraft.getInstance().getSoundManager().play(wind);
		}
		if (!state.skiing || player.isInvisible()) {
			return;
		}
		Level level = player.level();
		RandomSource random = player.getRandom();
		// On top of the snow, though the skier may run deep in it.
		double x = player.getX(), y = player.getY() + state.lift(player, 1) + state.sunk(1), z = player.getZ();
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		SkiTerrain.Surface surface = SkiTerrain.surface(player);
		boolean powder = surface == SkiTerrain.Surface.POWDER, snow = powder || surface == SkiTerrain.Surface.SNOW;
		// Snow flies off snow, and a little of it off ice; grass gives up bits of itself.
		BlockState under = level.getBlockState(player.getOnPos());
		ParticleOptions spray = surface == SkiTerrain.Surface.GRASS && !under.isAir() ? new BlockParticleOption(ParticleTypes.BLOCK, under) : ParticleTypes.SNOWFLAKE;
		SoundEvent fall = powder ? SoundEvents.POWDER_SNOW_FALL : snow ? SoundEvents.SNOW_FALL : surface == SkiTerrain.Surface.GRASS ? SoundEvents.GRASS_FALL : SoundEvents.GENERIC_SMALL_FALL;
		SoundEvent slide = powder ? SoundEvents.POWDER_SNOW_STEP : snow ? SoundEvents.SNOW_STEP : surface == SkiTerrain.Surface.ICE ? SoundEvents.GLASS_STEP
				: surface == SkiTerrain.Surface.GRASS ? SoundEvents.GRASS_STEP : SoundEvents.GRAVEL_STEP;

		if (state.hit > 0.12F) {
			// Coming down, or running into something.
			float hard = Math.min(1, state.hit / 0.6F);
			level.playLocalSound(x, y, z, fall, SoundSource.PLAYERS, 0.4F + hard * 0.6F,
					0.7F + random.nextFloat() * 0.3F, false);
			if (snow) {
				for (int i = Mth.ceil(6 + hard * 24); i > 0; i--) {
					double angle = random.nextDouble() * Math.PI * 2, out = 0.05 + random.nextDouble() * 0.15 * (0.5 + hard);
					level.addParticle(ParticleTypes.SNOWFLAKE, x + Math.cos(angle) * 0.4, y + 0.1, z + Math.sin(angle) * 0.4,
							Math.cos(angle) * out + headX * state.speed * 0.5, 0.05 + random.nextDouble() * 0.12, Math.sin(angle) * out + headZ * state.speed * 0.5);
				}
			}
		}
		if (state.crashed) {
			level.playLocalSound(x, y, z, SoundEvents.PLAYER_BIG_FALL, SoundSource.PLAYERS, 0.8F, 0.8F + random.nextFloat() * 0.2F, false);
		}
		if (player.isLocalPlayer() && (state.crashed || state.landed != 0)) {
			player.displayClientMessage(state.crashed ? Component.translatable("message.ski.crashed")
					: Component.translatable(state.landed > 0 ? "message.ski.front_flip" : "message.ski.back_flip", Math.abs(state.landed)), true);
		}
		if (state.struck && (SkiState.pole(player, InteractionHand.MAIN_HAND) || SkiState.pole(player, InteractionHand.OFF_HAND))) {
			// The poles go in.
			level.playLocalSound(x, y, z, powder ? SoundEvents.POWDER_SNOW_HIT : snow ? SoundEvents.SNOW_HIT : under.getSoundType().getHitSound(), SoundSource.PLAYERS,
					0.25F, 1.2F + random.nextFloat() * 0.3F, false);
		}
		if (state.airborne || state.speed < 0.05) {
			return;
		}

		// The harder the edges are worked, the more snow flies and the louder they scrape.
		double edging = state.skid * 8 + Math.abs(state.turn) / 14 * state.speed * 2 + (state.braking ? state.speed * 4 : 0);
		if (surface.skiable()) {
			// Only what the edges cut loose, where there is no loose snow to run through.
			double thrown = powder ? edging + state.speed * 3 : snow ? edging + state.speed * 0.4 : edging * 0.5;
			// Thrown to the outside of the turn, or ahead when braking.
			double side = -Math.signum(state.turn) * Math.min(0.12, edging * 0.05), ahead = state.speed * (state.braking ? 0.7 : 0.25);
			for (int i = Mth.floor(Math.min(8, thrown) + random.nextDouble()); i > 0; i--) {
				double across = (random.nextDouble() - 0.5) * 0.7, along = (random.nextDouble() - 0.7) * 0.9;
				level.addParticle(spray, x + headX * along - headZ * across, y + 0.05 + random.nextDouble() * 0.1, z + headZ * along + headX * across,
						headX * ahead - headZ * side + (random.nextDouble() - 0.5) * 0.04, 0.02 + random.nextDouble() * Math.min(0.14, 0.03 + edging * 0.04),
						headZ * ahead + headX * side + (random.nextDouble() - 0.5) * 0.04);
			}
		}
		if (player.tickCount % (state.speed > 0.5 ? 3 : 5) == 0) {
			float loud = (float) Math.min(0.6, 0.06 + state.speed * 0.12 + edging * 0.12);
			level.playLocalSound(x, y, z, slide, SoundSource.PLAYERS, loud,
					(float) (0.55 + Math.min(0.5, state.speed * 0.35) + random.nextFloat() * 0.15), false);
		}
	}
}
