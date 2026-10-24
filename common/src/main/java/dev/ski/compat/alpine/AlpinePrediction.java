package dev.ski.compat.alpine;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.ski.Ski;
import dev.ski.route.Route;
import dev.ski.terrain.Terrain;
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
public final class AlpinePrediction extends Route.Guess {
	private static final String BIOMES = "dev.nano.alpine.world.AlpineBiomeSource";
	private final Object terrain;
	private final Method sample, height, cover, column, columnCover, waterLevel, snowLayers, snowfall, forestFactor;
	private final BiomeSource biomes;
	private final Climate.Sampler climate;
	private final int sea, bottom, top;
	private final boolean glacial;
	private final AtomicBoolean failed = new AtomicBoolean();

	public static boolean supports(ChunkGenerator generator) {
		return generator.getBiomeSource().getClass().getName().equals(BIOMES);
	}

	@Nullable
	public static AlpinePrediction of(ChunkGenerator generator, RandomState random, int bottom, int top) {
		try {
			return new AlpinePrediction(generator, random, bottom, top);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
			Ski.LOGGER.warn("Alpine terrain prediction unavailable: algorithms 4..7 and the shared surface API are required", failure);
			return null;
		}
	}

	private AlpinePrediction(ChunkGenerator generator, RandomState random, int bottom, int top) throws ReflectiveOperationException {
		this(boundTerrain(random), generator.getBiomeSource(), random.sampler(), generator.getSeaLevel(), bottom, top);
	}

	private static Object boundTerrain(RandomState random) throws ReflectiveOperationException {
		// Read the actual world's model, including its seed, algorithm and serialized terrain settings.
		// No dependency on Alpine classes is linked when it is absent, and no second model is constructed.
		Class<?> access = Class.forName("dev.nano.alpine.world.AlpineAccess");
		return access.getMethod("alpine$terrain").invoke(random);
	}

	AlpinePrediction(Object terrain, BiomeSource biomes, Climate.Sampler climate, int sea, int bottom, int top) throws ReflectiveOperationException {
		if (terrain == null) throw new IllegalStateException("Alpine terrain is not bound to this world");
		this.terrain = terrain;
		Class<?> type = terrain.getClass();
		int version = (int) type.getMethod("version").invoke(terrain);
		if (version < 4 || version > 7) throw new IllegalArgumentException("Unsupported Alpine algorithm " + version);
		glacial = version >= 5;
		sample = type.getMethod("surface", double.class, double.class, boolean.class);
		height = sample.getReturnType().getMethod("height");
		cover = sample.getReturnType().getMethod("cover");
		waterLevel = version >= 6 ? sample.getReturnType().getMethod("waterLevel") : null;
		// Older Alpine releases delegate snow to biomes and have no explicit tree mask.
		snowLayers = version == 7 ? optional(sample.getReturnType(), "snowLayers") : null;
		snowfall = version == 7 ? optional(sample.getReturnType(), "snowfall") : null;
		forestFactor = optional(sample.getReturnType(), "forestFactor");
		column = type.getMethod("column", int.class, int.class);
		columnCover = column.getReturnType().getMethod("cover");
		this.biomes = biomes;
		this.climate = climate;
		this.sea = sea;
		this.bottom = bottom;
		this.top = top;
	}

	private static Method optional(Class<?> type, String name) {
		try { return type.getMethod(name); }
		catch (NoSuchMethodException absent) { return null; }
	}

	@Override
	public boolean exact() {
		return true;
	}

	@Override
	public void map(Route.Ground country) {
		// Preserve the requested resolution, including one-block gullies, instead of interpolating a preview.
		country.guess(this);
	}

	@Override
	public void at(Route.Ground country, int cell, int x, int z) {
		if (failed.get() || country.kind[cell] != Route.UNSEEN) return;
		try {
			Object point = sample.invoke(terrain, (double) x, (double) z, true);
			// The density is solid below this height: ceil gives the top of the highest solid block.
			double high = Math.ceil((double) height.invoke(point));
			if (!(high > bottom && high <= top)) return;
			int material = (int) cover.invoke(point);
			double water = waterLevel == null ? Double.NaN : (double) waterLevel.invoke(point);
			int layers = snowLayers == null ? -1 : (int) snowLayers.invoke(point);
			Boolean snowy = layers < 0 || snowfall == null ? null : (boolean) snowfall.invoke(point);
			double trees = forestFactor == null ? Double.NaN : (double) forestFactor.invoke(point);
			// GlacialTerrain.column also promotes steep, high NATURAL ground to bare ROCK.
			// Only this ambiguous cover needs its slope calculation; fixed ice/snow cover is already final.
			if (glacial && layers < 0 && material == 0 && high >= sea) material = (int) columnCover.invoke(column.invoke(terrain, x, z));
			byte kind = Route.OPEN;
			Terrain.Surface surface;
			if (water > high || high < sea) {
				high = Math.max(Double.isFinite(water) ? water : sea, sea);
				if (!(high > bottom && high <= top)) return;
				BlockPos pos = new BlockPos(x, (int) high - 1, z);
				boolean cold = snowy != null ? snowy : biome(pos).value().coldEnoughToSnow(pos);
				kind = cold ? Route.OPEN : Route.WET;
				surface = cold ? Terrain.Surface.ICE : Terrain.Surface.NONE;
			} else {
				BlockPos pos = new BlockPos(x, (int) high - 1, z);
				Holder<Biome> biome = material == 0 || Double.isFinite(trees) && trees > .18 ? biome(pos) : null;
				if (biome != null && wooded(biome) && (!Double.isFinite(trees) || trees > .18)) kind = Route.WOODED;
				surface = switch (material) {
					case 0 -> natural(biome, pos, layers);
					case 1 -> Terrain.Surface.SNOW; // FIRN
					case 6 -> layers < 0 || layers >= 8 ? Terrain.Surface.SNOW : Terrain.Surface.NONE;
					case 2, 3 -> Terrain.Surface.ICE; // PACKED_ICE, BLUE_ICE
					case 4, 5, 7, 8 -> Terrain.Surface.NONE; // ROCK, MORAINE, SCREE, ALPINE_SOIL
					default -> throw new IllegalArgumentException("Unknown Alpine cover " + material);
				};
				// New Alpine owns thin snow even on scree/rock; zero depth is explicitly dry.
				if (layers > 0 && layers % 8 != 0 && !Boolean.FALSE.equals(snowy)) surface = Terrain.Surface.SNOW;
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

	private Holder<Biome> biome(BlockPos pos) {
		return biomes.getNoiseBiome(pos.getX() >> 2, pos.getY() >> 2, pos.getZ() >> 2, climate);
	}

	private static Terrain.Surface natural(Holder<Biome> biome, BlockPos pos, int layers) {
		if (!biome.value().hasPrecipitation() || biome.is(BiomeTags.IS_BEACH) || biome.is(BiomeTags.IS_BADLANDS)
				|| biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE)) return Terrain.Surface.NONE;
		return layers < 0 && biome.value().coldEnoughToSnow(pos) ? Terrain.Surface.SNOW : Terrain.Surface.GRASS;
	}

	private static boolean wooded(Holder<Biome> biome) {
		return biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE)
				|| biome.is(Biomes.GROVE) || biome.is(Biomes.CHERRY_GROVE) || biome.is(Biomes.MANGROVE_SWAMP);
	}
}
