package dev.ski.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import dev.ski.Ski;
import dev.ski.SkiTerrain;
import dev.ski.SkiTerrainSource;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Optional, read-only adapters. Capture the current world on the client thread; read on a worker. */
public final class SkiLodTerrain {
	private static Predicate<String> installed = ignored -> false;
	private static final Set<String> reported = ConcurrentHashMap.newKeySet();
	private static final Set<String> broken = ConcurrentHashMap.newKeySet();
	private static final String DH = "com.seibel.distanthorizons.api.";
	private static final Material AIR = new Material(true, false, false, false, false, Double.NEGATIVE_INFINITY, SkiTerrain.Surface.NONE);

	private SkiLodTerrain() {}

	public static void init(Predicate<String> loaded) { installed = loaded; }

	/** Null means neither mod has a usable view of this exact client world yet. */
	public static SkiTerrainSource open(Level level) {
		List<SkiTerrainSource> sources = new ArrayList<>();
		if (installed.test("voxy")) add(sources, "Voxy", () -> Voxy.open(level));
		if (installed.test("distanthorizons")) add(sources, "Distant Horizons", () -> Dh.open(level));
		return sources.isEmpty() ? null : new Combined(sources);
	}

	@FunctionalInterface
	private interface Factory { SkiTerrainSource open() throws ReflectiveOperationException; }

	private static void add(List<SkiTerrainSource> sources, String name, Factory factory) {
		if (broken.contains(name)) return;
		try {
			SkiTerrainSource source = factory.open();
			if (source == null) return;
			sources.add(new Safe(name, source));
			if (reported.add("ready:" + name)) Ski.LOGGER.info("Ski cached terrain source ready: {}", name);
		} catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
			// Missing API members are a version mismatch; a world not ready yet is retried next job.
			if (failure instanceof ClassNotFoundException || failure instanceof NoSuchMethodException || failure instanceof NoSuchFieldException) broken.add(name);
			warn(name, failure);
		}
	}

	private static void warn(String name, Throwable failure) {
		if (reported.add("failure:" + name)) Ski.LOGGER.warn("Ski could not read {} terrain; using other terrain sources", name, failure);
	}

	record Combined(List<SkiTerrainSource> sources) implements SkiTerrainSource {
		@Override public Sample at(int x, int z, int scale) {
			for (SkiTerrainSource source : sources) {
				Sample sample = source.at(x, z, scale);
				if (sample != null && sample.scale() <= scale) return sample;
			}
			return null;
		}
		@Override public void close() { sources.forEach(SkiTerrainSource::close); }
	}

	static final class Safe implements SkiTerrainSource {
		private final String name;
		private final SkiTerrainSource source;
		private boolean failed;
		Safe(String name, SkiTerrainSource source) { this.name = name; this.source = source; }
		@Override public Sample at(int x, int z, int scale) {
			if (failed) return null;
			try { return source.at(x, z, scale); }
			catch (RuntimeException | LinkageError failure) { failed = true; warn(name, failure); return null; }
		}
		@Override public void close() { source.close(); }
	}

	private static Class<?> type(String name) throws ClassNotFoundException {
		return Class.forName(name, true, Thread.currentThread().getContextClassLoader());
	}
	private static Object call(Method method, Object target, Object... args) {
		try { return method.invoke(target, args); }
		catch (ReflectiveOperationException failure) { throw new IllegalStateException("Cached terrain API call failed: " + method.getName(), failure); }
	}
	private static Object field(Field field, Object target) {
		try { return field.get(target); }
		catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
	}

	/** Cached block properties use no live world or block entity on the worker. */
	record Material(boolean air, boolean leaves, boolean log, boolean wet, boolean dynamic, double height, SkiTerrain.Surface surface) {}
	static Material material(BlockState state) {
		boolean powder = state.is(Blocks.POWDER_SNOW), dynamic = !powder && state.getBlock().hasDynamicShape();
		double height = Double.NEGATIVE_INFINITY;
		boolean air = state.isAir(), leaves = state.is(BlockTags.LEAVES), log = state.is(BlockTags.LOGS), wet = !state.getFluidState().isEmpty();
		if (powder) height = 1;
		else if (!air && !leaves && !log && !wet && !dynamic) {
			VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
			if (!shape.isEmpty()) {
				double sum = 0;
				boolean any = false;
				for (int quarter = 0; quarter < 4; quarter++) {
					double high = SkiTerrain.quarter(shape, quarter);
					if (high > 0) { sum += high; any = true; }
				}
				height = any ? sum / 4 : shape.max(net.minecraft.core.Direction.Axis.Y);
			}
		}
		return new Material(air, leaves, log, wet, dynamic, height, SkiTerrain.surface(state));
	}

	/** Descending layers keep trees out of ground height and snow above a support on that support. */
	static final class Column {
		private int roof = Integer.MAX_VALUE;
		private boolean trunk, unreliable;
		private SkiTerrain.Surface above = SkiTerrain.Surface.NONE;
		private double aboveBottom = Double.NaN;
		SkiTerrainSource.Sample sample;

		boolean add(Material block, int bottom, int top, int scale) {
			if (top <= bottom) { unreliable = true; return true; }
			if (Double.isFinite(aboveBottom) && top < aboveBottom) above = SkiTerrain.Surface.NONE;
			aboveBottom = bottom;
			if (block.air) { above = SkiTerrain.Surface.NONE; return false; }
			if (block.leaves || block.log) {
				roof = bottom;
				trunk |= block.log;
				above = SkiTerrain.Surface.NONE;
				return false;
			}
			if (block.wet) {
				sample = new SkiTerrainSource.Sample(top, SkiTerrainSource.Kind.WET, SkiTerrain.Surface.NONE, scale);
				return true;
			}
			if (block.dynamic) { unreliable = true; return true; }
			if (!Double.isFinite(block.height)) { above = block.surface; return false; }
			float high = (float) (top - 1 + block.height);
			sample = new SkiTerrainSource.Sample(high, trunk || roof < top + 2 ? SkiTerrainSource.Kind.TREE : SkiTerrainSource.Kind.OPEN,
					above != SkiTerrain.Surface.NONE ? above : block.surface, scale);
			return true;
		}
		SkiTerrainSource.Sample result() { return unreliable ? null : sample; }
	}

	record VoxyAccess(Object engine, Object mapper, Method acquire, Method copy, Method release, Method state) {}

	static final class Voxy implements SkiTerrainSource {
		private final Object engine, mapper;
		private final Method acquire, copy, release, state;
		private final int bottom, top;
		private final Map<Integer, Material> materials = new HashMap<>();
		private int tileX = Integer.MIN_VALUE, tileZ;
		private long[][] sections;

		static Voxy open(Level level) throws ReflectiveOperationException {
			Class<?> identifier = type("me.cortex.voxy.commonImpl.WorldIdentifier");
			Object engine = call(identifier.getMethod("ofEngineNullable", Level.class), null, level);
			if (engine == null) return null;
			Class<?> world = type("me.cortex.voxy.common.world.WorldEngine"), section = type("me.cortex.voxy.common.world.WorldSection");
			Object mapper = call(world.getMethod("getMapper"), engine);
			Class<?> mapperType = type("me.cortex.voxy.common.world.other.Mapper");
			if (!Integer.valueOf(1).equals(call(mapperType.getMethod("getBlockId", long.class), null, 1L << 27))) {
				throw new IllegalStateException("Unsupported Voxy voxel encoding");
			}
			VoxyAccess access = new VoxyAccess(engine, mapper, world.getMethod("acquireIfExists", int.class, int.class, int.class, int.class),
					section.getMethod("copyData"), section.getMethod("release"), mapperType.getMethod("getBlockStateFromBlockId", int.class));
			return new Voxy(access, level.getMinBuildHeight(), level.getMaxBuildHeight());
		}
		Voxy(VoxyAccess access, int bottom, int top) {
			this.engine = access.engine;
			this.mapper = access.mapper;
			this.acquire = access.acquire;
			this.copy = access.copy;
			this.release = access.release;
			this.state = access.state;
			this.bottom = bottom;
			this.top = top;
		}
		@Override public Sample at(int x, int z, int scale) {
			if ((x >> 5) != tileX || (z >> 5) != tileZ) {
				tileX = x >> 5; tileZ = z >> 5;
				sections = new long[((top - 1) >> 5) - (bottom >> 5) + 1][];
				for (int y = bottom >> 5; y <= (top - 1) >> 5; y++) {
					Object section = call(acquire, engine, 0, tileX, y, tileZ);
					if (section == null) continue;
					try { sections[y - (bottom >> 5)] = (long[]) call(copy, section); }
					finally { call(release, section); }
				}
			}
			Column column = new Column();
			boolean encountered = false;
			for (int y = top - 1; y >= bottom; y--) {
				long[] data = sections[(y >> 5) - (bottom >> 5)];
				if (data == null) {
					// Empty upper sections are often not stored. A gap underneath a tree cannot identify its ground.
					if (encountered) return null;
					y = Math.max(bottom, y & ~31);
					continue;
				}
				int id = (int) ((data[((y & 31) << 10) | ((z & 31) << 5) | (x & 31)] >>> 27) & 0xFFFFF);
				if (id == 0) {
					column.add(AIR, y, y + 1, 1);
					continue;
				}
				encountered = true;
				Material block = materials.computeIfAbsent(id, key -> material((BlockState) call(state, mapper, key)));
				if (column.add(block, y, y + 1, 1)) return column.result();
			}
			return null;
		}
		@Override public void close() { sections = null; materials.clear(); }
	}

	static final class Dh implements SkiTerrainSource {
		private final Object repo, wrapper, cache;
		private final Method chunks, wrapped;
		private final Field success, payload, block, bottom, top, detail;
		private final Map<BlockState, Material> materials = new HashMap<>();
		private int chunkX = Integer.MIN_VALUE, chunkZ;
		private Object[][][] data;
		private final java.util.LinkedHashMap<Long, Object[][][]> chunkCache = new java.util.LinkedHashMap<>(8, 0.75F, true);

		static Dh open(Level level) throws ReflectiveOperationException {
			Class<?> delayed = type(DH + "DhApi$Delayed"), proxyType = type(DH + "interfaces.world.IDhApiWorldProxy");
			Object repo = delayed.getField("terrainRepo").get(null), proxy = delayed.getField("worldProxy").get(null);
			if (repo == null || proxy == null || !(boolean) call(proxyType.getMethod("worldLoaded"), proxy)) return null;
			Method unwrap = type(DH + "interfaces.IDhApiUnsafeWrapper").getMethod("getWrappedMcObject");
			for (Object wrapper : (Iterable<?>) call(proxyType.getMethod("getAllLoadedLevelWrappers"), proxy)) {
				// Identity prevents reading a different dimension, server level, or old connection.
				if (call(unwrap, wrapper) == level) return new Dh(repo, wrapper, unwrap);
			}
			return null;
		}
		Dh(Object repo, Object wrapper, Method wrapped) throws ReflectiveOperationException {
			this.repo = repo; this.wrapper = wrapper; this.wrapped = wrapped;
			Class<?> repository = type(DH + "interfaces.data.IDhApiTerrainDataRepo");
			chunks = repository.getMethod("getAllTerrainDataAtChunkPos", type(DH + "interfaces.world.IDhApiLevelWrapper"), int.class, int.class, type(DH + "interfaces.data.IDhApiTerrainDataCache"));
			cache = call(repository.getMethod("createSoftCache"), repo);
			Class<?> result = type(DH + "objects.DhApiResult"), point = type(DH + "objects.data.DhApiTerrainDataPoint");
			success = result.getField("success"); payload = result.getField("payload");
			block = point.getField("blockStateWrapper"); bottom = point.getField("bottomYBlockPos"); top = point.getField("topYBlockPos"); detail = point.getField("detailLevel");
		}
		@Override public Sample at(int x, int z, int scale) {
			if ((x >> 4) != chunkX || (z >> 4) != chunkZ) {
				chunkX = x >> 4; chunkZ = z >> 4;
				long key = ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
				if (chunkCache.containsKey(key)) data = chunkCache.get(key);
				else {
					Object result = call(chunks, repo, wrapper, chunkX, chunkZ, cache);
					data = Boolean.TRUE.equals(field(success, result)) ? (Object[][][]) field(payload, result) : null;
					if (chunkCache.size() >= 4) chunkCache.remove(chunkCache.keySet().iterator().next());
					chunkCache.put(key, data);
				}
			}
			if (data == null || data.length != 16 || data[x & 15] == null || data[x & 15].length != 16) return null;
			Object[] layers = data[x & 15][z & 15];
			if (layers == null || layers.length == 0) return null;
			Column column = new Column();
			for (Object layer : layers) {
				if (layer == null) return null;
				int lod = ((Number) field(detail, layer)).intValue();
				if (lod < 0 || lod > 5 || (1 << lod) > scale) return null;
				Object wrappedBlock = field(block, layer);
				if (wrappedBlock == null || !(call(wrapped, wrappedBlock) instanceof BlockState state)) return null;
				Material material = materials.computeIfAbsent(state, SkiLodTerrain::material);
				// The terrain repo already adds the world's minimum Y (DH 2.4.5 / 3.3.3); do not add it twice.
				if (column.add(material, ((Number) field(bottom, layer)).intValue(), ((Number) field(top, layer)).intValue(), 1 << lod)) return column.result();
			}
			return null;
		}
		@Override public void close() { data = null; materials.clear(); chunkCache.clear(); }
	}
}
