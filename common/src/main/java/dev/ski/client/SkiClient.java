package dev.ski.client;

import org.jetbrains.annotations.Nullable;

import dev.ski.SkiState;
import dev.ski.SkiTerrain;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** What skiing throws up and sounds like. */
public final class SkiClient {
	@Nullable
	private static SkiWindSound wind;

	private SkiClient() {
	}

	/** To be called once, when the client starts. */
	public static void init() {
		SkiState.clientHook = SkiClient::tick;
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
		double x = player.getX(), y = player.getY() + state.lift(player, 1), z = player.getZ();
		float yaw = state.heading * Mth.DEG_TO_RAD;
		double headX = -Mth.sin(yaw), headZ = Mth.cos(yaw);
		SkiTerrain.Surface surface = SkiTerrain.surface(player);
		boolean snow = surface == SkiTerrain.Surface.SNOW;
		// Snow flies off snow, and a little of it off ice; grass gives up bits of itself.
		BlockState under = level.getBlockState(player.getOnPos());
		ParticleOptions spray = surface == SkiTerrain.Surface.GRASS && !under.isAir() ? new BlockParticleOption(ParticleTypes.BLOCK, under) : ParticleTypes.SNOWFLAKE;
		SoundEvent fall = snow ? SoundEvents.SNOW_FALL : surface == SkiTerrain.Surface.GRASS ? SoundEvents.GRASS_FALL : SoundEvents.GENERIC_SMALL_FALL;
		SoundEvent slide = snow ? SoundEvents.SNOW_STEP : surface == SkiTerrain.Surface.ICE ? SoundEvents.GLASS_STEP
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
		if (state.airborne || state.speed < 0.05) {
			return;
		}

		// The harder the edges are worked, the more snow flies and the louder they scrape.
		double edging = state.skid * 8 + Math.abs(state.turn) / 14 * state.speed * 2 + (state.braking ? state.speed * 4 : 0);
		if (surface.skiable()) {
			// Only what the edges cut loose, where there is no loose snow to run through.
			double thrown = snow ? edging + state.speed * 0.4 : edging * 0.5;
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
