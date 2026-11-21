package dev.ski.compat.alpine;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.core.terrain.Surface;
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
public final class AlpinePrediction extends Guess {
	private static final String BIOMES = "dev.nano.alpine.world.AlpineBiomeSource";
	/**
	 * Freeride terrain is simulated in 8 km windows that take seconds each to bake the first time. This is as far
	 * as Alpine's own horizon reaches by default, so a map shares the windows that it has baked already.
	 */
	static final int FREERIDE_REACH = 16_384;
	/** AlpineEcology habitats: forested ones, and ground too stony or sandy for grass. */
	private static final int GROVE = 2, STONY_PEAKS = 1, FOREST = 20, BIRCH_FOREST = 21, TAIGA = 22, SNOWY_TAIGA = 23,
			WINDSWEPT_FOREST = 25, FLOWER_FOREST = 26, BEACH = 17, SNOWY_BEACH = 18, STONY_SHORE = 19;
	/** Above this a cell is to be taken for woods; and broken ground over at least this share of it is bare. */
	private static final double WOODS = .18, BROKEN = .5;
	private final Object terrain;
	private final Method sample, height, cover, column, columnCover, waterLevel, snowLayers, snowfall, forestFactor;
	/** Only freeride worlds: the sample for a cell of a width, its habitat and broken ground, and narrow rivers across it. */
	@Nullable private final Method wide, habitat, mix, mixCover, mixShare, riverAcross;
	private final BiomeSource biomes;
	private final Climate.Sampler climate;
	private final int sea, bottom, top;
	private final boolean glacial, freeride;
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

	static Object boundTerrain(RandomState random) throws ReflectiveOperationException {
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
		freeride = version == 7 && freeride(terrain);
		if (freeride) {
			// Algorithm 7 with freeride always reports snow, trees and a habitat: no biome source is consulted,
			// which would evaluate the whole terrain a second time for every cell.
			wide = type.getMethod("surface", double.class, double.class, boolean.class, double.class);
			if (wide.getReturnType() != sample.getReturnType() || snowLayers == null || snowfall == null || forestFactor == null) {
				throw new NoSuchMethodException("Alpine freeride surface is incomplete");
			}
			habitat = sample.getReturnType().getMethod("biome");
			mix = optional(sample.getReturnType(), "mix");
			mixCover = mix == null ? null : mix.getReturnType().getMethod("cover");
			mixShare = mix == null ? null : mix.getReturnType().getMethod("share");
			riverAcross = optionalMethod(type, "riverAcross", double.class, double.class, double.class, double.class);
		} else {
			wide = habitat = mix = mixCover = mixShare = riverAcross = null;
		}
		this.biomes = biomes;
		this.climate = climate;
		this.sea = sea;
		this.bottom = bottom;
		this.top = top;
	}

	private static Method optional(Class<?> type, String name) {
		return optionalMethod(type, name);
	}

	static Method optionalMethod(Class<?> type, String name, Class<?>... parameters) {
		try { return type.getMethod(name, parameters); }
		catch (NoSuchMethodException absent) { return null; }
	}

	/** Whether the world's settings ask for Alpine's freeride terrain; false for older releases that have no such setting. */
	static boolean freeride(Object terrain) throws ReflectiveOperationException {
		Method settings = optionalMethod(terrain.getClass(), "settings");
		Object value = settings == null ? null : settings.invoke(terrain);
		Method preview = value == null ? null : optionalMethod(value.getClass(), "freeridePreview");
		return preview != null && (boolean) preview.invoke(value);
	}

	@Override
	public int reach() {
		return freeride ? FREERIDE_REACH : FAR;
	}

	@Override
	public boolean exact() {
		return true;
	}

	@Override
	public void map(Ground country) {
		// Preserve the requested resolution, including one-block gullies, instead of interpolating a preview.
		country.guess(this);
	}

	@Override
	public void at(Ground country, int cell, int x, int z) {
		if (failed.get() || country.kind[cell] != Route.UNSEEN) return;
		try {
			if (freeride) {
				freeride(country, cell, x, z);
				return;
			}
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
			Surface surface;
			if (water > high || high < sea) {
				high = Math.max(Double.isFinite(water) ? water : sea, sea);
				if (!(high > bottom && high <= top)) return;
				BlockPos pos = new BlockPos(x, (int) high - 1, z);
				boolean cold = snowy != null ? snowy : biome(pos).value().coldEnoughToSnow(pos);
				kind = cold ? Route.OPEN : Route.WET;
				surface = cold ? Surface.ICE : Surface.NONE;
			} else {
				BlockPos pos = new BlockPos(x, (int) high - 1, z);
				Holder<Biome> biome = material == 0 || Double.isFinite(trees) && trees > .18 ? biome(pos) : null;
				if (biome != null && wooded(biome) && (!Double.isFinite(trees) || trees > .18)) kind = Route.WOODED;
				surface = switch (material) {
					case 0 -> natural(biome, pos, layers);
					case 1 -> Surface.SNOW; // FIRN
					case 6 -> layers < 0 || layers >= 8 ? Surface.SNOW : Surface.NONE;
					case 2, 3 -> Surface.ICE; // PACKED_ICE, BLUE_ICE
					case 4, 5, 7, 8 -> Surface.NONE; // ROCK, MORAINE, SCREE, ALPINE_SOIL
					case 9, 10, 11, 12 -> Surface.NONE; // ROAD, ROAD_EDGE, ROAD_LINE, TRACK
					default -> throw new IllegalArgumentException("Unknown Alpine cover " + material);
				};
				// New Alpine owns thin snow even on scree/rock; zero depth is explicitly dry.
				if (layers > 0 && layers % 8 != 0 && !Boolean.FALSE.equals(snowy)) surface = Surface.SNOW;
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

	/**
	 * A freeride cell as Alpine's own horizon samples it: one-metre detail only where cells are fine enough to
	 * show it, turf averaged over the width of the cell, and rivers narrower than the cell kept where they cross it.
	 */
	private void freeride(Ground country, int cell, int x, int z) throws ReflectiveOperationException {
		int scale = country.scale;
		Object point = scale > 1 ? wide.invoke(terrain, (double) x, (double) z, scale <= 2, (double) scale)
				: sample.invoke(terrain, (double) x, (double) z, true);
		double ground = (double) height.invoke(point), high = Math.ceil(ground);
		if (!(high > bottom && high <= top)) return;
		int material = (int) cover.invoke(point);
		double water = (double) waterLevel.invoke(point);
		int layers = (int) snowLayers.invoke(point);
		boolean snowy = (boolean) snowfall.invoke(point);
		double trees = (double) forestFactor.invoke(point);
		int biome = (int) habitat.invoke(point);
		boolean river = false;
		if (scale > 1 && riverAcross != null && !(water > high)) {
			// A river narrower than the cell can miss its middle; Alpine's horizon keeps it the same way.
			double level = (double) riverAcross.invoke(terrain, x - scale / 2.0, z - scale / 2.0, (double) scale, scale / 16.0);
			if (level > Math.floor(ground)) {
				water = Math.max(level, high);
				river = true;
			}
		}
		byte kind = Route.OPEN;
		Surface surface;
		if (river || water > high || high < sea) {
			high = Math.max(Double.isFinite(water) ? water : sea, sea);
			if (!(high > bottom && high <= top)) return;
			kind = snowy ? Route.OPEN : Route.WET;
			surface = snowy ? Surface.ICE : Surface.NONE;
		} else {
			if (trees > WOODS && wooded(biome)) kind = Route.WOODED;
			Object broken = mix == null ? null : mix.invoke(point);
			if (material == 0 && broken != null && (double) mixShare.invoke(broken) >= BROKEN) material = (int) mixCover.invoke(broken);
			surface = switch (material) {
				case 0 -> bare(biome) ? Surface.NONE : Surface.GRASS;
				case 1 -> Surface.SNOW; // FIRN
				case 6 -> layers >= 8 ? Surface.SNOW : Surface.NONE; // ALPINE_SNOW
				case 2, 3 -> Surface.ICE; // PACKED_ICE, BLUE_ICE
				case 4, 5, 7, 8, 9, 10, 11, 12 -> Surface.NONE; // rock, scree, soil, roads and tracks
				default -> throw new IllegalArgumentException("Unknown Alpine cover " + material);
			};
			if (layers > 0 && layers % 8 != 0 && snowy) surface = Surface.SNOW;
		}
		country.height[cell] = (float) high;
		country.surface[cell] = (byte) surface.ordinal();
		country.kind[cell] = kind;
	}

	private static boolean wooded(int habitat) {
		return habitat == FOREST || habitat == BIRCH_FOREST || habitat == TAIGA || habitat == SNOWY_TAIGA
				|| habitat == GROVE || habitat == WINDSWEPT_FOREST || habitat == FLOWER_FOREST;
	}

	private static boolean bare(int habitat) {
		return habitat == STONY_PEAKS || habitat == BEACH || habitat == SNOWY_BEACH || habitat == STONY_SHORE;
	}

	private Holder<Biome> biome(BlockPos pos) {
		return biomes.getNoiseBiome(pos.getX() >> 2, pos.getY() >> 2, pos.getZ() >> 2, climate);
	}

	private static Surface natural(Holder<Biome> biome, BlockPos pos, int layers) {
		if (!biome.value().hasPrecipitation() || biome.is(BiomeTags.IS_BEACH) || biome.is(BiomeTags.IS_BADLANDS)
				|| biome.is(Biomes.STONY_PEAKS) || biome.is(Biomes.STONY_SHORE)) return Surface.NONE;
		return layers < 0 && biome.value().coldEnoughToSnow(pos) ? Surface.SNOW : Surface.GRASS;
	}

	private static boolean wooded(Holder<Biome> biome) {
		return biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE)
				|| biome.is(Biomes.GROVE) || biome.is(Biomes.CHERRY_GROVE) || biome.is(Biomes.MANGROVE_SWAMP);
	}
}
