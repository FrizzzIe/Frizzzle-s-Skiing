package dev.ski;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;

/** Optional bridge to the seed-bound model used by Alpine's predictable terrain and glaciers. */
final class SkiAlpinePrediction extends SkiRoute.Guess {
	private static final String BIOMES = "dev.nano.alpine.world.AlpineBiomeSource";
	private final Object terrain;
	private final Method sample, height, cover, column, columnCover, waterLevel;
	private final BiomeSource biomes;
	private final Climate.Sampler climate;
	private final int sea, bottom, top;
	private final boolean glacial;
	private final AtomicBoolean failed = new AtomicBoolean();

	static boolean supports(ChunkGenerator generator) {
		return generator.getBiomeSource().getClass().getName().equals(BIOMES);
	}

	@Nullable
	static SkiAlpinePrediction of(ChunkGenerator generator, RandomState random, int bottom, int top) {
		try {
			return new SkiAlpinePrediction(generator, random, bottom, top);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
			Ski.LOGGER.warn("Alpine terrain prediction unavailable: algorithms 4..7 and the shared surface API are required", failure);
			return null;
		}
	}

	private SkiAlpinePrediction(ChunkGenerator generator, RandomState random, int bottom, int top) throws ReflectiveOperationException {
		// Read the actual world's model, including its seed, algorithm and serialized terrain settings.
		// No dependency on Alpine classes is linked when it is absent, and no second model is constructed.
		Class<?> access = Class.forName("dev.nano.alpine.world.AlpineAccess");
		terrain = access.getMethod("alpine$terrain").invoke(random);
		if (terrain == null) throw new IllegalStateException("Alpine terrain is not bound to this world");
		Class<?> type = terrain.getClass();
		int version = (int) type.getMethod("version").invoke(terrain);
		if (version < 4 || version > 7) throw new IllegalArgumentException("Unsupported Alpine algorithm " + version);
		glacial = version >= 5;
		sample = type.getMethod("surface", double.class, double.class, boolean.class);
		height = sample.getReturnType().getMethod("height");
		cover = sample.getReturnType().getMethod("cover");
		waterLevel = version >= 6 ? sample.getReturnType().getMethod("waterLevel") : null;
		column = type.getMethod("column", int.class, int.class);
		columnCover = column.getReturnType().getMethod("cover");
		biomes = generator.getBiomeSource();
		climate = random.sampler();
		sea = generator.getSeaLevel();
		this.bottom = bottom;
		this.top = top;
	}

	@Override
	void map(SkiRoute.Ground country) {
		// Preserve the requested resolution, including one-block gullies, instead of interpolating a preview.
		country.guess(this);
	}

	@Override
	void at(SkiRoute.Ground country, int cell, int x, int z) {
		if (failed.get() || country.kind[cell] != SkiRoute.UNSEEN) return;
		try {
			Object point = sample.invoke(terrain, (double) x, (double) z, true);
			// The density is solid below this height: ceil gives the top of the highest solid block.
			double high = Math.ceil((double) height.invoke(point));
			if (!(high > bottom && high <= top)) return;
			int material = (int) cover.invoke(point);
			double water = waterLevel == null ? Double.NaN : (double) waterLevel.invoke(point);
			// GlacialTerrain.column also promotes steep, high NATURAL ground to bare ROCK.
			// Only this ambiguous cover needs its slope calculation; fixed ice/snow cover is already final.
			if (glacial && material == 0 && high >= sea) material = (int) columnCover.invoke(column.invoke(terrain, x, z));
			byte kind = SkiRoute.OPEN;
			SkiTerrain.Surface surface;
			if (water > high) {
				high = water;
				BlockPos pos = new BlockPos(x, (int) high - 1, z);
				Holder<Biome> biome = biomes.getNoiseBiome(x >> 2, pos.getY() >> 2, z >> 2, climate);
				boolean cold = biome.value().coldEnoughToSnow(pos);
				kind = cold ? SkiRoute.OPEN : SkiRoute.WET;
				surface = cold ? SkiTerrain.Surface.ICE : SkiTerrain.Surface.NONE;
			} else if (high < sea || material == 0) {
				BlockPos pos = new BlockPos(x, (int) Math.max(high, sea) - 1, z);
				Holder<Biome> biome = biomes.getNoiseBiome(x >> 2, pos.getY() >> 2, z >> 2, climate);
				boolean cold = biome.value().coldEnoughToSnow(pos);
				if (high < sea) {
					high = sea;
					kind = cold ? SkiRoute.OPEN : SkiRoute.WET;
					surface = cold ? SkiTerrain.Surface.ICE : SkiTerrain.Surface.NONE;
				} else {
					kind = wooded(biome) ? SkiRoute.WOODED : SkiRoute.OPEN;
					surface = !biome.value().hasPrecipitation() || biome.is(BiomeTags.IS_BEACH)
							|| biome.is(BiomeTags.IS_BADLANDS) || biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE)
							? SkiTerrain.Surface.NONE : cold ? SkiTerrain.Surface.SNOW : SkiTerrain.Surface.GRASS;
				}
			} else {
				// AlpineTerrain's versioned cover codes match GlacialSurface's actual surface rules.
				// Glacier and bare-rock samples need no additional slope or biome/climate queries.
				surface = switch (material) {
					case 1, 6 -> SkiTerrain.Surface.SNOW; // FIRN, ALPINE_SNOW
					case 2, 3 -> SkiTerrain.Surface.ICE; // PACKED_ICE, BLUE_ICE
					case 4, 5 -> SkiTerrain.Surface.NONE; // ROCK, MORAINE
					default -> throw new IllegalArgumentException("Unknown Alpine cover " + material);
				};
			}
			country.height[cell] = (float) high;
			country.surface[cell] = (byte) surface.ordinal();
			country.kind[cell] = kind;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
			if (failed.compareAndSet(false, true)) {
				Ski.LOGGER.warn("Alpine terrain prediction failed; remaining cells will stay unknown", failure);
			}
		}
	}

	private static boolean wooded(Holder<Biome> biome) {
		return biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE)
				|| biome.is(Biomes.GROVE) || biome.is(Biomes.CHERRY_GROVE) || biome.is(Biomes.MANGROVE_SWAMP);
	}
}
