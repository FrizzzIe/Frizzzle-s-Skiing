package dev.ski.terrain;

import static dev.ski.core.route.Route.OPEN;
import static dev.ski.core.route.Route.WET;
import static dev.ski.core.route.Route.WOODED;

import java.util.WeakHashMap;

import dev.ski.compat.WorldGenCompat;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/**
 * Which {@link Guess} the ground of a world is to be had from that is not there to be looked at: the world
 * generator of another mod, where one of those makes it, or else vanilla's own.
 */
public final class Guesses {
	/** Ground that is guessed at comes out this much lower than it is, taken all in all. */
	private static final float GUESSED_LOW = 2;
	/** Per-RandomState cache so world-gen predictors (and their reflection/MethodHandle bridges) are constructed once per world. */
	private static final WeakHashMap<RandomState, CachedGuess> CACHE = new WeakHashMap<>();

	private record CachedGuess(ChunkGenerator generator, int bottom, int top, @Nullable Guess guess) {
	}

	private Guesses() {
	}

	/** Selects the world's predictor without loading or generating chunks. */
	@Nullable
	public static Guess of(ServerLevel level) {
		return of(level.getChunkSource().getGenerator(), level.getChunkSource().randomState(),
				level.getMinBuildHeight(), level.getMaxBuildHeight(), level.dimensionType().hasCeiling());
	}

	@Nullable
	public static Guess of(ChunkGenerator generator, RandomState random, int bottom, int top, boolean ceiling) {
		if (ceiling) return null;
		if (random != null) {
			synchronized (CACHE) {
				CachedGuess cached = CACHE.get(random);
				if (cached != null && cached.generator == generator && cached.bottom == bottom && cached.top == top) {
					return cached.guess == null ? null : cached.guess.forTask();
				}
			}
		}
		Guess built = build(generator, random, bottom, top);
		if (random != null) {
			synchronized (CACHE) {
				CachedGuess existing = CACHE.get(random);
				if (existing != null && existing.generator == generator && existing.bottom == bottom && existing.top == top) {
					return existing.guess == null ? null : existing.guess.forTask();
				}
				CACHE.put(random, new CachedGuess(generator, bottom, top, built));
			}
		}
		return built == null ? null : built.forTask();
	}

	@Nullable
	private static Guess build(ChunkGenerator generator, RandomState random, int bottom, int top) {
		if (WorldGenCompat.claims(generator)) return WorldGenCompat.guess(generator, random, bottom, top);
		if (!(generator instanceof NoiseBasedChunkGenerator)) return null;
		DensityFunction depth = random.router().depth();
		double shallower = (depth.compute(new DensityFunction.SinglePointContext(0, 0, 0)) - depth.compute(new DensityFunction.SinglePointContext(0, 128, 0))) / 128;
		if (!(shallower > 1.0E-6)) return null;
		return new VanillaGuess(depth, shallower, generator.getBiomeSource(), random.sampler(), generator.getSeaLevel(), bottom, top);
	}

	private static final class VanillaGuess extends Guess {
		/** How deep in the ground a place is meant to be, and how much less so it is for each block up. */
		private final DensityFunction depth;
		private final double shallower;
		private final BiomeSource biomes;
		private final Climate.Sampler climate;
		private final int sea, bottom, top;

		private VanillaGuess(DensityFunction depth, double shallower, BiomeSource biomes, Climate.Sampler climate, int sea, int bottom, int top) {
			this.depth = depth;
			this.shallower = shallower;
			this.biomes = biomes;
			this.climate = climate;
			this.sea = sea;
			this.bottom = bottom;
			this.top = top;
		}

		/** Puts down for a cell what the block that it is looked at in is likely to be. */
		@Override
		public void at(Ground country, int cell, int x, int z) {
			double high = depth.compute(new DensityFunction.SinglePointContext(x, 0, z)) / shallower + GUESSED_LOW;
			if (!(high > bottom && high < top)) {
				return;
			}
			BlockPos pos = new BlockPos(x, Mth.floor(Math.max(high, sea)), z);
			Holder<Biome> biome = biomes.getNoiseBiome(x >> 2, pos.getY() >> 2, z >> 2, climate);
			boolean cold = biome.value().coldEnoughToSnow(pos);
			if (high < sea) {
				// Water, with ice on it where it is cold enough.
				country.height[cell] = sea;
				country.kind[cell] = cold ? OPEN : WET;
				country.surface[cell] = (byte) (cold ? Surface.ICE : Surface.NONE).ordinal();
				return;
			}
			country.height[cell] = (float) high;
			country.kind[cell] = biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE) ? WOODED : OPEN;
			country.surface[cell] = (byte) (cold ? Surface.SNOW
					: !biome.value().hasPrecipitation() || biome.is(BiomeTags.IS_BEACH) || biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE) ? Surface.NONE
							: Surface.GRASS).ordinal();
		}
	}
}
