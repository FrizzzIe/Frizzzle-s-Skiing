package dev.ski.compat.alpine;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.concurrent.CompletableFuture;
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
	private static final String BIOMES = "dev.nano.frizzzlesdream.world.DreamBiomeSource";
	private static final String LEGACY_BIOMES = "dev.nano.alpine.world.AlpineBiomeSource";
	private static final String QUERY_API = "dev.nano.frizzzlesdream.api.DreamTerrainQuery";
	static final String CORE = "dev.nano.frizzzlesdream.core";
	static final String LEGACY_CORE = "dev.nano.alpine.core";
	/**
	 * Freeride terrain is simulated in 8 km windows that take seconds each to bake the first time. This is as far
	 * as Alpine's own horizon reaches by default, so a map shares the windows that it has baked already.
	 */
	static final int FREERIDE_REACH = 16_384;
	private static final int FLAG_ALLOW_MACRO = 1, FLAG_CACHED_SECONDARY = 2, FLAG_RIVERS_ACROSS = 4, FLAG_ALLOW_SUMMARY = 8;
	/** AlpineEcology and LowlandRelief habitats: forested ones, and ground too stony or sandy for grass. */
	private static final int GROVE = 2, STONY_PEAKS = 1, FOREST = 20, BIRCH_FOREST = 21, TAIGA = 22, SNOWY_TAIGA = 23,
			WINDSWEPT_FOREST = 25, FLOWER_FOREST = 26, BEACH = 17, SNOWY_BEACH = 18, STONY_SHORE = 19,
			CHERRY_GROVE = 28, OLD_GROWTH_SPRUCE_TAIGA = 29, DARK_FOREST = 30, BADLANDS = 31,
			LOWLAND_BEACH = 34, LOWLAND_FOREST = 36, LOWLAND_BIRCH = 37, LOWLAND_FLOWER = 38,
			LOWLAND_TAIGA = 39, LOWLAND_SNOWY_TAIGA = 40, LOWLAND_DESERT = 43, LOWLAND_JUNGLE = 45,
			LOWLAND_ROCKY_SHORE = 49, CLOUD_FOREST = 52, LARCH_HIGHLANDS = 53;
	/** Above this a cell is to be taken for woods; and broken ground over at least this share of it is bare. */
	private static final double WOODS = .18, BROKEN = .5;
	/** Shared per-thread scratch storage so worker threads never accumulate per-instance ThreadLocal entries. */
	private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);
	private final Object terrain;
	private final int version;
	@Nullable private final MethodHandle sample, height, cover, column, columnCover;
	@Nullable private final MethodHandle waterLevel, snowLayers, snowfall, forestFactor;
	/** Only freeride worlds: wide-cell sampling, habitat, broken ground, narrow rivers, 3D sea cliffs, and batch map APIs. */
	@Nullable private final MethodHandle wide, habitat, mix, mixCover, mixShare, riverAcross, cliffPoint, cliffLodHeight;
	@Nullable private final MethodHandle sampleMapTile, missingMapWindows, prepareMapWindowAsync, pushCachedSecondaryOnly, popCachedSecondaryOnly;
	@Nullable private final Class<?> cliffSampleType;
	@Nullable private final Constructor<?> cliffSample;
	@Nullable private final Field cliffRock, cliffShelfCover;
	/** Stable public DreamTerrainQuery API handles (used for protected and modern Frizzzle's Dream releases). */
	@Nullable private final MethodHandle querySampleSurface, queryColumnCover, querySeaCliffLod;
	@Nullable private final Class<?> spType, cpType;
	@Nullable private final Constructor<?> spCtor, cpCtor;
	@Nullable private final VarHandle spHeight, spCover, spWaterLevel, spBiome, spForestFactor, spSnowLayers, spSnowfall, spHasMix, spMixCover, spMixShare;
	/** DreamTerrainQuery v2 pre-classified map fields (null on v1). */
	@Nullable private final VarHandle spMapKind, spMapSurface;
	@Nullable private final VarHandle cpHeight, cpShelfCover;
	private final BiomeSource biomes;
	private final Climate.Sampler climate;
	private final int sea, bottom, top;
	private final boolean glacial, freeride;
	private final AtomicBoolean failed = new AtomicBoolean();

	private static final class Scratch {
		float[] height = new float[0];
		byte[] kind = new byte[0];
		byte[] surface = new byte[0];
		byte[] preview = new byte[0];
		@Nullable Object querySurface;
		@Nullable Object queryCliff;
		@Nullable Object cliffDiag;

		void ensureTile(int cells) {
			if (height.length < cells) {
				height = new float[cells];
				kind = new byte[cells];
				surface = new byte[cells];
				preview = new byte[cells];
			}
		}

		Object querySurface(Class<?> type, Constructor<?> ctor) {
			if (querySurface == null || querySurface.getClass() != type) {
				querySurface = newInstance(ctor);
			}
			return querySurface;
		}

		Object queryCliff(Class<?> type, Constructor<?> ctor) {
			if (queryCliff == null || queryCliff.getClass() != type) {
				queryCliff = newInstance(ctor);
			}
			return queryCliff;
		}

		Object cliffDiag(Class<?> type, Constructor<?> ctor) {
			if (cliffDiag == null || cliffDiag.getClass() != type) {
				cliffDiag = newInstance(ctor);
			}
			return cliffDiag;
		}
	}

	public static boolean supports(ChunkGenerator generator) {
		String type = generator.getBiomeSource().getClass().getName();
		return type.equals(BIOMES) || type.equals(LEGACY_BIOMES);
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

	private AlpinePrediction(AlpinePrediction shared) {
		this.terrain = shared.terrain;
		this.version = shared.version;
		this.sample = shared.sample;
		this.height = shared.height;
		this.cover = shared.cover;
		this.column = shared.column;
		this.columnCover = shared.columnCover;
		this.waterLevel = shared.waterLevel;
		this.snowLayers = shared.snowLayers;
		this.snowfall = shared.snowfall;
		this.forestFactor = shared.forestFactor;
		this.wide = shared.wide;
		this.habitat = shared.habitat;
		this.mix = shared.mix;
		this.mixCover = shared.mixCover;
		this.mixShare = shared.mixShare;
		this.riverAcross = shared.riverAcross;
		this.cliffPoint = shared.cliffPoint;
		this.cliffLodHeight = shared.cliffLodHeight;
		this.sampleMapTile = shared.sampleMapTile;
		this.missingMapWindows = shared.missingMapWindows;
		this.prepareMapWindowAsync = shared.prepareMapWindowAsync;
		this.pushCachedSecondaryOnly = shared.pushCachedSecondaryOnly;
		this.popCachedSecondaryOnly = shared.popCachedSecondaryOnly;
		this.cliffSampleType = shared.cliffSampleType;
		this.cliffSample = shared.cliffSample;
		this.cliffRock = shared.cliffRock;
		this.cliffShelfCover = shared.cliffShelfCover;
		this.querySampleSurface = shared.querySampleSurface;
		this.queryColumnCover = shared.queryColumnCover;
		this.querySeaCliffLod = shared.querySeaCliffLod;
		this.spType = shared.spType;
		this.cpType = shared.cpType;
		this.spCtor = shared.spCtor;
		this.cpCtor = shared.cpCtor;
		this.spHeight = shared.spHeight;
		this.spCover = shared.spCover;
		this.spWaterLevel = shared.spWaterLevel;
		this.spBiome = shared.spBiome;
		this.spForestFactor = shared.spForestFactor;
		this.spSnowLayers = shared.spSnowLayers;
		this.spSnowfall = shared.spSnowfall;
		this.spHasMix = shared.spHasMix;
		this.spMixCover = shared.spMixCover;
		this.spMixShare = shared.spMixShare;
		this.spMapKind = shared.spMapKind;
		this.spMapSurface = shared.spMapSurface;
		this.cpHeight = shared.cpHeight;
		this.cpShelfCover = shared.cpShelfCover;
		this.biomes = shared.biomes;
		this.climate = shared.climate;
		this.sea = shared.sea;
		this.bottom = shared.bottom;
		this.top = shared.top;
		this.glacial = shared.glacial;
		this.freeride = shared.freeride;
	}

	@Override
	public Guess forTask() {
		return new AlpinePrediction(this);
	}

	private AlpinePrediction(ChunkGenerator generator, RandomState random, int bottom, int top) throws ReflectiveOperationException {
		this(boundTerrain(random), generator.getBiomeSource(), random.sampler(), generator.getSeaLevel(), bottom, top);
	}

	static Object boundTerrain(RandomState random) throws ReflectiveOperationException {
		// Prefer Frizzzle's Dream's stable public query API, which remains intact in protected releases.
		try {
			Class<?> queryApi = Class.forName(QUERY_API);
			Object query = queryApi.getMethod("forWorld", Object.class).invoke(null, random);
			if (query != null) return query;
		} catch (ClassNotFoundException legacy) {
			// Older Frizzzle's Dream or legacy Alpine without DreamTerrainQuery.
		}
		// Read the actual world's model, including its seed, algorithm and serialized terrain settings.
		// No dependency on Alpine classes is linked when it is absent, and no second model is constructed.
		Class<?> access;
		try {
			access = Class.forName("dev.nano.frizzzlesdream.world.DreamAccess");
		} catch (ClassNotFoundException legacy) {
			access = Class.forName("dev.nano.alpine.world.AlpineAccess");
		}
		return access.getMethod("alpine$terrain").invoke(random);
	}

	AlpinePrediction(Object terrain, BiomeSource biomes, Climate.Sampler climate, int sea, int bottom, int top) throws ReflectiveOperationException {
		this(terrain, terrain == null ? null : findQueryInterface(terrain.getClass()), biomes, climate, sea, bottom, top);
	}

	AlpinePrediction(Object terrain, @Nullable Class<?> queryApi, BiomeSource biomes, Climate.Sampler climate, int sea, int bottom, int top) throws ReflectiveOperationException {
		if (terrain == null) throw new IllegalStateException("Alpine terrain is not bound to this world");
		this.terrain = terrain;
		MethodHandles.Lookup lookup = MethodHandles.lookup();
		if (queryApi != null) {
			this.version = (int) queryApi.getMethod("algorithmVersion").invoke(terrain);
			if (version < 4 || version > 7) throw new IllegalArgumentException("Unsupported Alpine algorithm " + version);
			this.glacial = version >= 5;
			this.freeride = version == 7 && (boolean) queryApi.getMethod("isFreeride").invoke(terrain);
			int apiVersion = queryApiVersion(queryApi, terrain);
			Method surfM = queryMethod(queryApi, "sampleSurface", double.class, double.class, boolean.class, double.class);
			if (surfM == null) throw new NoSuchMethodException("DreamTerrainQuery.sampleSurface is missing");
			Class<?> spCls = surfM.getParameterTypes()[4];
			this.spType = spCls;
			this.spCtor = spCls.getConstructor();
			this.querySampleSurface = lookup.unreflect(surfM);
			this.spHeight = lookup.unreflectVarHandle(spCls.getField("height"));
			this.spCover = lookup.unreflectVarHandle(spCls.getField("cover"));
			this.spWaterLevel = lookup.unreflectVarHandle(spCls.getField("waterLevel"));
			this.spBiome = lookup.unreflectVarHandle(spCls.getField("biome"));
			this.spForestFactor = lookup.unreflectVarHandle(spCls.getField("forestFactor"));
			this.spSnowLayers = lookup.unreflectVarHandle(spCls.getField("snowLayers"));
			this.spSnowfall = lookup.unreflectVarHandle(spCls.getField("snowfall"));
			this.spHasMix = lookup.unreflectVarHandle(spCls.getField("hasMix"));
			this.spMixCover = lookup.unreflectVarHandle(spCls.getField("mixCover"));
			this.spMixShare = lookup.unreflectVarHandle(spCls.getField("mixShare"));
			VarHandle mk = null, ms = null;
			if (apiVersion >= 2) {
				Field mkField = optionalField(spCls, "mapKind");
				Field msField = optionalField(spCls, "mapSurface");
				if (mkField != null && mkField.getType() == byte.class
						&& msField != null && msField.getType() == byte.class) {
					mk = lookup.unreflectVarHandle(mkField);
					ms = lookup.unreflectVarHandle(msField);
				}
			}
			this.spMapKind = mk;
			this.spMapSurface = ms;
			this.queryColumnCover = lookup.unreflect(queryApi.getMethod("columnCover", int.class, int.class));
			if (freeride) {
				this.riverAcross = unreflectOptional(lookup, queryApi, "riverAcross", double.class, double.class, double.class, double.class);
				Method cliffM = queryMethod(queryApi, "sampleSeaCliffLod", double.class, double.class, double.class);
				MethodHandle cliffHandle = null;
				Class<?> cpCls = null;
				Constructor<?> cCtor = null;
				VarHandle cHeight = null, cShelf = null;
				if (cliffM != null && cliffM.getReturnType() == boolean.class) {
					cpCls = cliffM.getParameterTypes()[3];
					cCtor = cpCls.getConstructor();
					cliffHandle = lookup.unreflect(cliffM);
					cHeight = lookup.unreflectVarHandle(cpCls.getField("height"));
					cShelf = lookup.unreflectVarHandle(cpCls.getField("shelfCover"));
				}
				this.querySeaCliffLod = cliffHandle;
				this.cpType = cpCls;
				this.cpCtor = cCtor;
				this.cpHeight = cHeight;
				this.cpShelfCover = cShelf;
				this.sampleMapTile = unreflectOptional(lookup, queryApi, "sampleMapTile",
						double.class, double.class, double.class, int.class, int.class,
						int.class, int.class, int.class,
						float[].class, byte[].class, byte[].class, byte[].class);
				this.missingMapWindows = unreflectOptional(lookup, queryApi, "missingMapWindows", double.class, double.class, double.class, double.class);
				this.prepareMapWindowAsync = unreflectOptional(lookup, queryApi, "prepareMapWindowAsync", int.class, int.class);
				MethodHandle pushM = unreflectOptional(lookup, queryApi, "pushCachedSecondaryOnly");
				MethodHandle popM = unreflectOptional(lookup, queryApi, "popCachedSecondaryOnly", boolean.class);
				this.pushCachedSecondaryOnly = pushM == null ? null : pushM.bindTo(terrain);
				this.popCachedSecondaryOnly = popM == null ? null : popM.bindTo(terrain);
			} else {
				this.riverAcross = null;
				this.querySeaCliffLod = null;
				this.cpType = null;
				this.cpCtor = null;
				this.cpHeight = this.cpShelfCover = null;
				this.sampleMapTile = this.missingMapWindows = this.prepareMapWindowAsync = null;
				this.pushCachedSecondaryOnly = this.popCachedSecondaryOnly = null;
			}
			this.sample = this.height = this.cover = this.column = this.columnCover = null;
			this.waterLevel = this.snowLayers = this.snowfall = this.forestFactor = null;
			this.wide = this.habitat = this.mix = this.mixCover = this.mixShare = this.cliffPoint = this.cliffLodHeight = null;
			this.cliffSampleType = null;
			this.cliffSample = null;
			this.cliffRock = this.cliffShelfCover = null;
		} else {
			this.querySampleSurface = this.queryColumnCover = this.querySeaCliffLod = null;
			this.spType = this.cpType = null;
			this.spCtor = this.cpCtor = null;
			this.spHeight = this.spCover = this.spWaterLevel = this.spBiome = this.spForestFactor = null;
			this.spSnowLayers = this.spSnowfall = this.spHasMix = this.spMixCover = this.spMixShare = null;
			this.spMapKind = this.spMapSurface = null;
			this.cpHeight = this.cpShelfCover = null;
			Class<?> type = terrain.getClass();
			this.version = (int) type.getMethod("version").invoke(terrain);
			if (version < 4 || version > 7) throw new IllegalArgumentException("Unsupported Alpine algorithm " + version);
			this.glacial = version >= 5;
			Method sampleM = type.getMethod("surface", double.class, double.class, boolean.class);
			Class<?> surfType = sampleM.getReturnType();
			this.sample = lookup.unreflect(sampleM);
			this.height = lookup.unreflect(surfType.getMethod("height"));
			this.cover = lookup.unreflect(surfType.getMethod("cover"));
			this.waterLevel = version >= 6 ? lookup.unreflect(surfType.getMethod("waterLevel")) : null;
			// Older Alpine releases delegate snow to biomes and have no explicit tree mask.
			this.snowLayers = version == 7 ? unreflectOptional(lookup, surfType, "snowLayers") : null;
			this.snowfall = version == 7 ? unreflectOptional(lookup, surfType, "snowfall") : null;
			this.forestFactor = unreflectOptional(lookup, surfType, "forestFactor");
			Method colM = type.getMethod("column", int.class, int.class);
			this.column = lookup.unreflect(colM);
			this.columnCover = lookup.unreflect(colM.getReturnType().getMethod("cover"));
			this.freeride = version == 7 && freeride(terrain);
			if (freeride) {
				// Algorithm 7 with freeride always reports snow, trees and a habitat: no biome source is consulted,
				// which would evaluate the whole terrain a second time for every cell.
				Method wideM = type.getMethod("surface", double.class, double.class, boolean.class, double.class);
				if (wideM.getReturnType() != surfType || snowLayers == null || snowfall == null || forestFactor == null) {
					throw new NoSuchMethodException("Alpine freeride surface is incomplete");
				}
				this.wide = lookup.unreflect(wideM);
				this.habitat = lookup.unreflect(surfType.getMethod("biome"));
				Method mixM = optional(surfType, "mix");
				this.mix = mixM == null ? null : lookup.unreflect(mixM);
				this.mixCover = mixM == null ? null : lookup.unreflect(mixM.getReturnType().getMethod("cover"));
				this.mixShare = mixM == null ? null : lookup.unreflect(mixM.getReturnType().getMethod("share"));
				this.riverAcross = unreflectOptional(lookup, type, "riverAcross", double.class, double.class, double.class, double.class);
				Method hasCliff = optionalMethod(type, "seaCliff3DPoint", double.class, double.class);
				Method lodCliff = hasCliff == null ? null : cliffLodMethod(type);
				Class<?> diagType = null;
				Constructor<?> diagCtor = null;
				Field diagRock = null, diagCover = null;
				if (lodCliff != null) {
					try {
						diagType = lodCliff.getParameterTypes()[3];
						diagCtor = diagType.getDeclaredConstructor();
						diagCtor.setAccessible(true);
						diagRock = diagType.getField("cliffRock");
						diagCover = diagType.getField("shelfCover");
					} catch (NoSuchMethodException | NoSuchFieldException absent) {
						lodCliff = null;
						diagType = null;
						diagCtor = null;
						diagRock = diagCover = null;
					}
				}
				this.cliffPoint = diagCtor != null ? lookup.unreflect(hasCliff) : null;
				this.cliffLodHeight = lodCliff == null ? null : lookup.unreflect(lodCliff);
				this.cliffSampleType = diagType;
				this.cliffSample = diagCtor;
				this.cliffRock = diagRock;
				this.cliffShelfCover = diagCover;
				this.sampleMapTile = unreflectOptional(lookup, type, "sampleMapTile",
						double.class, double.class, double.class, int.class, int.class,
						int.class, int.class, int.class,
						float[].class, byte[].class, byte[].class, byte[].class);
				this.missingMapWindows = unreflectOptional(lookup, type, "missingMapWindows", double.class, double.class, double.class, double.class);
				this.prepareMapWindowAsync = unreflectOptional(lookup, type, "prepareMapWindowAsync", int.class, int.class);
				this.pushCachedSecondaryOnly = unreflectOptional(lookup, type, "pushCachedSecondaryOnly");
				this.popCachedSecondaryOnly = unreflectOptional(lookup, type, "popCachedSecondaryOnly", boolean.class);
			} else {
				this.wide = this.habitat = this.mix = this.mixCover = this.mixShare = this.riverAcross = this.cliffPoint = this.cliffLodHeight = null;
				this.sampleMapTile = this.missingMapWindows = this.prepareMapWindowAsync = this.pushCachedSecondaryOnly = this.popCachedSecondaryOnly = null;
				this.cliffSampleType = null;
				this.cliffSample = null;
				this.cliffRock = this.cliffShelfCover = null;
			}
		}
		this.biomes = biomes;
		this.climate = climate;
		this.sea = sea;
		this.bottom = bottom;
		this.top = top;
	}

	private static int queryApiVersion(Class<?> queryApi, Object terrain) throws ReflectiveOperationException {
		Method apiVerM = optionalMethod(queryApi, "apiVersion");
		if (apiVerM != null && apiVerM.getReturnType() == int.class && apiVerM.getParameterCount() == 0) {
			return (int) apiVerM.invoke(terrain);
		}
		Field apiVerF = optionalField(queryApi, "API_VERSION");
		if (apiVerF != null && apiVerF.getType() == int.class && Modifier.isStatic(apiVerF.getModifiers())) {
			return apiVerF.getInt(null);
		}
		return 1;
	}

	@Nullable
	private static Field optionalField(Class<?> type, String name) {
		try { return type.getField(name); }
		catch (NoSuchFieldException absent) { return null; }
	}

	private static byte validSurface(byte ordinal) {
		return ordinal >= 0 && ordinal < Surface.LAND ? ordinal : (byte) Surface.NONE.ordinal();
	}

	private static Object newInstance(Constructor<?> ctor) {
		try { return ctor.newInstance(); }
		catch (ReflectiveOperationException impossible) { throw new IllegalStateException(impossible); }
	}

	@Nullable
	private static Class<?> findQueryInterface(Class<?> type) {
		for (Class<?> cur = type; cur != null; cur = cur.getSuperclass()) {
			for (Class<?> iface : cur.getInterfaces()) {
				if (iface.getName().equals(QUERY_API)) return iface;
				Class<?> nested = findQueryInterface(iface);
				if (nested != null) return nested;
			}
		}
		return null;
	}

	@Nullable
	private static Method queryMethod(Class<?> type, String name, Class<?>... prefixParams) {
		int expectedCount = prefixParams.length + 1;
		for (Method method : type.getMethods()) {
			if (!method.getName().equals(name) || method.getParameterCount() != expectedCount) continue;
			Class<?>[] params = method.getParameterTypes();
			boolean match = !params[prefixParams.length].isPrimitive();
			for (int i = 0; match && i < prefixParams.length; i++) {
				match = params[i] == prefixParams[i];
			}
			if (match) return method;
		}
		return null;
	}

	@Nullable
	private static Method cliffLodMethod(Class<?> type) {
		for (Method method : type.getMethods()) {
			if (!method.getName().equals("seaCliff3DLodHeight") || method.getParameterCount() != 4) continue;
			Class<?>[] params = method.getParameterTypes();
			if (params[0] == double.class && params[1] == double.class && params[2] == double.class
					&& !params[3].isPrimitive() && method.getReturnType() == double.class) {
				return method;
			}
		}
		return null;
	}

	@Nullable
	private static MethodHandle unreflectOptional(MethodHandles.Lookup lookup, Class<?> type, String name, Class<?>... parameters)
			throws IllegalAccessException {
		Method m = optionalMethod(type, name, parameters);
		return m == null ? null : lookup.unreflect(m);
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
	public int[] missingWindows(int minX, int minZ, int maxX, int maxZ) {
		if (!freeride || missingMapWindows == null || failed.get()) return new int[0];
		try {
			return (int[]) missingMapWindows.invoke(terrain, (double) minX, (double) minZ, (double) maxX, (double) maxZ);
		} catch (Throwable failure) {
			return new int[0];
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public CompletableFuture<Void> prepareWindowAsync(int wx, int wz) {
		if (!freeride || prepareMapWindowAsync == null || failed.get()) {
			return CompletableFuture.completedFuture(null);
		}
		try {
			return (CompletableFuture<Void>) prepareMapWindowAsync.invoke(terrain, wx, wz);
		} catch (Throwable failure) {
			return CompletableFuture.completedFuture(null);
		}
	}

	@Override
	public boolean sampleTile(Ground country, int x0, int z0, int width, int height, boolean allowMacro, @Nullable boolean[] preview) {
		if (!freeride) return false;
		if (failed.get()) return true;
		int scale = country.scale, half = scale / 2;
		if (sampleMapTile != null) {
			int cells = width * height;
			Scratch scratch = SCRATCH.get();
			scratch.ensureTile(cells);
			float[] outH = scratch.height;
			byte[] outK = scratch.kind;
			byte[] outS = scratch.surface;
			byte[] outP = scratch.preview;
			for (int z = 0; z < height; z++) {
				int row = x0 + (z0 + z) * country.side;
				int dstRow = z * width;
				for (int x = 0; x < width; x++) {
					int src = row + x, dst = dstRow + x;
					outK[dst] = country.kind[src];
					outP[dst] = preview != null && preview[src] ? (byte) 1 : (byte) 0;
				}
			}
			double startX = country.fromX + x0 * (double) scale + half;
			double startZ = country.fromZ + z0 * (double) scale + half;
			int flags = FLAG_CACHED_SECONDARY | FLAG_RIVERS_ACROSS | FLAG_ALLOW_SUMMARY | (allowMacro ? FLAG_ALLOW_MACRO : 0);
			try {
				boolean handled = (boolean) sampleMapTile.invoke(terrain, startX, startZ, (double) scale,
						width, height, bottom, top, flags, outH, outK, outS, outP);
				if (handled) {
					for (int z = 0; z < height; z++) {
						int row = x0 + (z0 + z) * country.side;
						int dstRow = z * width;
						for (int x = 0; x < width; x++) {
							int src = row + x, dst = dstRow + x;
							if (outK[dst] == Route.UNSEEN) continue;
							if (country.kind[src] == Route.UNSEEN || (preview != null && preview[src] && outP[dst] == 0)) {
								country.height[src] = outH[dst];
								country.kind[src] = outK[dst];
								country.surface[src] = outS[dst];
								if (preview != null) preview[src] = outP[dst] != 0;
							}
						}
					}
					return true;
				}
			} catch (Throwable failure) {
				if (failed.compareAndSet(false, true)) {
					Ski.LOGGER.warn("Alpine batch terrain prediction failed; remaining cells will stay unknown", failure);
				}
				return true;
			}
		}
		// Fallback for older Alpine builds (e.g. 0.20.34) or unit-test mocks: use detailed=false for map cells
		// and cached secondary layers when available.
		boolean pushed = false, prev = false;
		if (pushCachedSecondaryOnly != null) {
			try {
				prev = (boolean) pushCachedSecondaryOnly.invoke();
				pushed = true;
			} catch (Throwable ignored) {}
		}
		try {
			for (int z = 0; z < height; z++) {
				int wz = country.fromZ + (z0 + z) * scale + half;
				int row = x0 + (z0 + z) * country.side;
				for (int x = 0; x < width; x++) {
					int cell = row + x;
					if (country.kind[cell] != Route.UNSEEN && (preview == null || !preview[cell])) continue;
					freerideCell(country, cell, country.fromX + (x0 + x) * scale + half, wz, true);
					if (preview != null) preview[cell] = false;
				}
			}
			return true;
		} catch (Throwable failure) {
			if (failed.compareAndSet(false, true)) {
				Ski.LOGGER.warn("Alpine terrain prediction failed; remaining cells will stay unknown", failure);
			}
			return true;
		} finally {
			if (pushed && popCachedSecondaryOnly != null) {
				try { popCachedSecondaryOnly.invoke(prev); } catch (Throwable ignored) {}
			}
		}
	}

	@Override
	public void at(Ground country, int cell, int x, int z) {
		if (failed.get() || country.kind[cell] != Route.UNSEEN) return;
		try {
			if (freeride) {
				freerideCell(country, cell, x, z, false);
				return;
			}
			double high, water, trees;
			int material, layers;
			Boolean snowy;
			byte v2Kind = Route.UNSEEN, v2Surface = (byte) Surface.NONE.ordinal();
			if (querySampleSurface != null) {
				Object sp = SCRATCH.get().querySurface(spType, spCtor);
				if (spMapKind != null) spMapKind.set(sp, Route.UNSEEN);
				querySampleSurface.invoke(terrain, (double) x, (double) z, true, 0.0, sp);
				high = Math.ceil((double) spHeight.get(sp));
				if (!(high > bottom && high <= top)) return;
				water = version >= 6 ? (double) spWaterLevel.get(sp) : Double.NaN;
				if (spMapKind != null) {
					v2Kind = (byte) spMapKind.get(sp);
					if (v2Kind != Route.UNSEEN) {
						v2Surface = validSurface((byte) spMapSurface.get(sp));
					}
				}
				if (v2Kind != Route.UNSEEN) {
					if (water > high || high < sea) {
						high = Math.max(Double.isFinite(water) ? water : sea, sea);
						if (!(high > bottom && high <= top)) return;
					}
					country.height[cell] = (float) high;
					country.surface[cell] = v2Surface;
					country.kind[cell] = v2Kind;
					return;
				}
				material = (int) spCover.get(sp);
				layers = version == 7 ? (int) spSnowLayers.get(sp) : -1;
				snowy = layers < 0 ? null : (boolean) spSnowfall.get(sp);
				trees = (double) spForestFactor.get(sp);
				if (glacial && layers < 0 && material == 0 && high >= sea) {
					material = (int) queryColumnCover.invoke(terrain, x, z);
				}
			} else {
				Object point = sample.invoke(terrain, (double) x, (double) z, true);
				// The density is solid below this height: ceil gives the top of the highest solid block.
				high = Math.ceil((double) height.invoke(point));
				if (!(high > bottom && high <= top)) return;
				material = (int) cover.invoke(point);
				water = waterLevel == null ? Double.NaN : (double) waterLevel.invoke(point);
				layers = snowLayers == null ? -1 : (int) snowLayers.invoke(point);
				snowy = layers < 0 || snowfall == null ? null : (boolean) snowfall.invoke(point);
				trees = forestFactor == null ? Double.NaN : (double) forestFactor.invoke(point);
				// GlacialTerrain.column also promotes steep, high NATURAL ground to bare ROCK.
				// Only this ambiguous cover needs its slope calculation; fixed ice/snow cover is already final.
				if (glacial && layers < 0 && material == 0 && high >= sea) material = (int) columnCover.invoke(column.invoke(terrain, x, z));
			}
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
				Surface naturalSurface = material == 0 ? natural(biome, pos, layers) : Surface.NONE;
				surface = coverSurface(material, naturalSurface, layers, true);
				// New Alpine owns thin snow even on scree/rock; zero depth is explicitly dry.
				if (layers > 0 && layers % 8 != 0 && !Boolean.FALSE.equals(snowy)) surface = Surface.SNOW;
			}
			country.height[cell] = (float) high;
			country.surface[cell] = (byte) surface.ordinal();
			country.kind[cell] = kind;
		} catch (Throwable failure) {
			if (failed.compareAndSet(false, true)) {
				Ski.LOGGER.warn("Alpine terrain prediction failed; remaining cells will stay unknown", failure);
			}
		}
	}

	/**
	 * A freeride cell as Alpine's own horizon samples it: one-metre detail on direct route queries where
	 * requested, macro/LOD surface on bulk map rendering, turf averaged over cell width, and narrow rivers.
	 */
	private void freerideCell(Ground country, int cell, int x, int z, boolean mapMode) throws Throwable {
		int scale = country.scale;
		double ground, high, water, trees = 0.0;
		int material = 0, layers = 0, biome = 0;
		boolean snowy;
		boolean hasMix = false;
		int mixedCover = 0;
		double mixedShare = 0.0;
		byte cliffCover = -1;
		byte v2Kind = Route.UNSEEN, v2Surface = (byte) Surface.NONE.ordinal();
		if (querySampleSurface != null) {
			Scratch scratch = SCRATCH.get();
			Object sp = scratch.querySurface(spType, spCtor);
			if (spMapKind != null) spMapKind.set(sp, Route.UNSEEN);
			boolean wideCell = scale > 1 || mapMode;
			querySampleSurface.invoke(terrain, (double) x, (double) z,
					wideCell ? (!mapMode && scale <= 2) : true,
					wideCell ? (double) scale : 0.0, sp);
			ground = (double) spHeight.get(sp);
			high = Math.ceil(ground);
			if (!(high > bottom && high <= top)) return;
			water = (double) spWaterLevel.get(sp);
			snowy = (boolean) spSnowfall.get(sp);
			if (spMapKind != null) {
				v2Kind = (byte) spMapKind.get(sp);
				if (v2Kind != Route.UNSEEN) {
					v2Surface = validSurface((byte) spMapSurface.get(sp));
				}
			}
			if (v2Kind == Route.UNSEEN) {
				material = (int) spCover.get(sp);
				layers = (int) spSnowLayers.get(sp);
				trees = (double) spForestFactor.get(sp);
				biome = (int) spBiome.get(sp);
				hasMix = (boolean) spHasMix.get(sp);
				if (hasMix) {
					mixedCover = (int) spMixCover.get(sp);
					mixedShare = (double) spMixShare.get(sp);
				}
			}
			if (querySeaCliffLod != null) {
				Object cp = scratch.queryCliff(cpType, cpCtor);
				if ((boolean) querySeaCliffLod.invoke(terrain, (double) x, (double) z, ground, cp)) {
					double cliffHigh = Math.ceil((double) cpHeight.get(cp));
					if (!(cliffHigh > bottom && cliffHigh <= top)) return;
					high = cliffHigh;
					cliffCover = (byte) cpShelfCover.get(cp);
				}
			}
		} else {
			Object point = (scale > 1 || mapMode)
					? wide.invoke(terrain, (double) x, (double) z, !mapMode && scale <= 2, (double) scale)
					: sample.invoke(terrain, (double) x, (double) z, true);
			ground = (double) height.invoke(point);
			high = Math.ceil(ground);
			if (!(high > bottom && high <= top)) return;
			material = (int) cover.invoke(point);
			water = (double) waterLevel.invoke(point);
			layers = (int) snowLayers.invoke(point);
			snowy = (boolean) snowfall.invoke(point);
			trees = (double) forestFactor.invoke(point);
			biome = (int) habitat.invoke(point);
			if (cliffPoint != null && (boolean) cliffPoint.invoke(terrain, (double) x, (double) z)) {
				Object diag = SCRATCH.get().cliffDiag(cliffSampleType, cliffSample);
				double cliffGround = (double) cliffLodHeight.invoke(terrain, (double) x, (double) z, ground, diag);
				if (cliffRock.getBoolean(diag)) {
					double cliffHigh = Math.ceil(cliffGround);
					if (!(cliffHigh > bottom && cliffHigh <= top)) return;
					high = cliffHigh;
					cliffCover = cliffShelfCover.getByte(diag);
				}
			}
			Object broken = mix == null ? null : mix.invoke(point);
			if (broken != null) {
				hasMix = true;
				mixedCover = (int) mixCover.invoke(broken);
				mixedShare = (double) mixShare.invoke(broken);
			}
		}
		boolean river = false;
		if (cliffCover < 0 && scale > 1 && (!mapMode || scale <= 32) && riverAcross != null && !(water > high)) {
			// A river narrower than the cell can miss its middle; Alpine's horizon keeps it the same way.
			double level = (double) riverAcross.invoke(terrain, x - scale / 2.0, z - scale / 2.0, (double) scale, scale / 16.0);
			if (level > Math.floor(ground)) {
				water = Math.max(level, high);
				river = true;
			}
		}
		byte kind = Route.OPEN;
		byte surfaceOrd;
		if (river || water > high || high < sea) {
			high = Math.max(Double.isFinite(water) ? water : sea, sea);
			if (!(high > bottom && high <= top)) return;
			if (!river && cliffCover < 0 && v2Kind != Route.UNSEEN) {
				kind = v2Kind;
				surfaceOrd = v2Surface;
			} else {
				kind = snowy ? Route.OPEN : Route.WET;
				surfaceOrd = (byte) (snowy ? Surface.ICE : Surface.NONE).ordinal();
			}
		} else if (cliffCover >= 0) {
			// 3D coastal sea cliff or stack above sea: rock/scree face, or turf/moss bench.
			surfaceOrd = (byte) (cliffCover == 1 || cliffCover == 2 ? Surface.GRASS : Surface.NONE).ordinal();
		} else if (v2Kind != Route.UNSEEN) {
			kind = v2Kind;
			surfaceOrd = v2Surface;
		} else {
			if (trees > WOODS && wooded(biome)) kind = Route.WOODED;
			boolean mixedSnow = false;
			if (hasMix && mixedShare >= BROKEN) {
				if (mixedCover == 6) mixedSnow = true;
				else if (material == 0) material = mixedCover;
			}
			Surface surface = coverSurface(material, bare(biome) ? Surface.NONE : Surface.GRASS, layers, false);
			if (mixedSnow || (layers > 0 && layers % 8 != 0 && snowy)) surface = Surface.SNOW;
			surfaceOrd = (byte) surface.ordinal();
		}
		country.height[cell] = (float) high;
		country.surface[cell] = surfaceOrd;
		country.kind[cell] = kind;
	}

	private static Surface coverSurface(int material, Surface naturalSurface, int layers, boolean allowNegativeFullSnow) {
		return switch (material) {
			case 0 -> naturalSurface;
			case 1, 16 -> Surface.SNOW; // FIRN, FIRN_ICE
			case 6 -> (allowNegativeFullSnow && layers < 0) || layers >= 8 ? Surface.SNOW : Surface.NONE; // ALPINE_SNOW
			case 2, 3, 17 -> Surface.ICE; // PACKED_ICE, BLUE_ICE, DIRTY_ICE
			case 4, 5, 7, 8, 9, 10, 11, 12, 13 -> Surface.NONE; // rock, scree, soil, roads, tracks, railway ballast
			case 14, 15 -> Surface.GRASS; // FOREST_FLOOR, FOREST_MOSS
			default -> throw new IllegalArgumentException("Unknown Alpine cover " + material);
		};
	}

	private static boolean wooded(int habitat) {
		return habitat == FOREST || habitat == BIRCH_FOREST || habitat == TAIGA || habitat == SNOWY_TAIGA
				|| habitat == GROVE || habitat == WINDSWEPT_FOREST || habitat == FLOWER_FOREST
				|| habitat == CHERRY_GROVE || habitat == OLD_GROWTH_SPRUCE_TAIGA || habitat == DARK_FOREST
				|| habitat == LOWLAND_FOREST || habitat == LOWLAND_BIRCH || habitat == LOWLAND_FLOWER
				|| habitat == LOWLAND_TAIGA || habitat == LOWLAND_SNOWY_TAIGA || habitat == LOWLAND_JUNGLE
				|| habitat == CLOUD_FOREST || habitat == LARCH_HIGHLANDS;
	}

	private static boolean bare(int habitat) {
		return habitat == STONY_PEAKS || habitat == BEACH || habitat == SNOWY_BEACH || habitat == STONY_SHORE
				|| habitat == BADLANDS || habitat == LOWLAND_BEACH || habitat == LOWLAND_DESERT
				|| habitat == LOWLAND_ROCKY_SHORE;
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
