package dev.ski.probe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

import com.google.common.cache.Cache;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.map.MapStream;
import dev.ski.network.MapPayload;
import dev.ski.compat.tellus.TellusPrediction;
import dev.ski.terrain.Guesses;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.blending.Blender;

/** Opt-in integration checks using the real Tellus JAR and deterministic DEM tiles. */
final class TellusProbe {
	private TellusProbe() {}

	@SuppressWarnings("unchecked")
	static void run(ServerLevel level) throws ReflectiveOperationException {
		Class<?> type = Class.forName("com.yucareux.tellus.worldgen.EarthChunkGenerator");
		Class<?> settingsType = Class.forName("com.yucareux.tellus.worldgen.EarthGeneratorSettings");
		Codec<Object> codec = (Codec<Object>) settingsType.getField("CODEC").get(null);
		Object settings = codec.parse(JsonOps.INSTANCE, JsonParser.parseString("""
				{"world_scale":30,"height_offset":64,"spawn_latitude":0,"spawn_longitude":0,
				 "max_altitude":384,"enable_water":false,"enable_roads":false,"enable_buildings":false,
				 "custom_trees":false,"automatic_height_scaling":false,"thin_shell_terrain":false,
				 "river_lake_shoreline_blend":0,"ocean_shoreline_blend":0}
				""")).getOrThrow();
		BiomeSource biome = new FixedBiomeSource(level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS));
		ChunkGenerator generator = (ChunkGenerator) type.getConstructor(BiomeSource.class, settingsType).newInstance(biome, settings);
		seedElevation(type);
		seedCover(type, 30);
		Guess guess = Guesses.of(generator, null, level.getMinBuildHeight(), level.getMaxBuildHeight(), false);
		require(guess instanceof TellusPrediction, "Tellus was not selected");
		require(Guesses.of(generator, null, -64, 320, true) == null, "Ceiling dimension was predicted");
		int compared = 0;
		for (int cx = -1; cx <= 1; cx++) {
			ProtoChunk chunk = new ProtoChunk(new ChunkPos(cx, 0), UpgradeData.EMPTY, level,
					level.registryAccess().registryOrThrow(Registries.BIOME), null);
			generator.createBiomes(level.getChunkSource().randomState(), Blender.empty(), level.structureManager(), chunk).join();
			generator.fillFromNoise(Blender.empty(), level.getChunkSource().randomState(), level.structureManager(), chunk).join();
			Ground ground = new Ground(cx * 16 + 8, 8, 8, 1);
			for (int z = 0; z < 16; z++) for (int x = cx * 16; x < cx * 16 + 16; x++) {
				int cell = ground.at(x, z);
				guess.at(ground, cell, x, z);
				require(ground.kind[cell] != Route.UNSEEN, "Missing prediction at " + x + "," + z);
				int actual = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x & 15, z) + 1;
				int expected = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, level.getChunkSource().randomState());
				require(ground.height[cell] == expected, "Prediction differs from Tellus base height at " + x + "," + z);
				require(ground.height[cell] == actual, "Prediction differs from generated column at " + x + "," + z + ": " + ground.height[cell] + " vs " + actual);
				compared++;
			}
		}
		Ground map = new Ground(-9, -13, 32, 1);
		map.kind[0] = Route.TREE;
		map.height[0] = 217.5F;
		guess.map(map);
		require(map.height[0] == 217.5F && map.kind[0] == Route.TREE, "Actual terrain was overwritten");
		boolean[] observed = new boolean[map.kind.length];
		observed[0] = true;
		MapPayload payload = MapPayload.of(map, observed);
		require(payload.observed(0), "Actual terrain lost its flag");
		for (int cell = 1; cell < map.kind.length; cell++) {
			require(payload.seen(cell) && !payload.observed(cell), "Predicted terrain has an incorrect flag");
			int x = map.fromX + cell % map.side, z = map.fromZ + cell / map.side;
			int exact = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, level.getChunkSource().randomState());
			require(map.height[cell] == exact, "Fine map interpolated Tellus's integer surface at " + x + "," + z);
		}
		Ground streamed = new Ground(-9, -13, 32, 1);
		streamed.kind[0] = Route.TREE;
		streamed.height[0] = 217.5F;
		Queue<Runnable> worker = new ArrayDeque<>(), owner = new ArrayDeque<>();
		List<MapPayload> parts = new ArrayList<>();
		var completion = MapStream.predict(streamed, guess, worker::add, owner::add, part -> {
			if (parts.isEmpty()) {
				boolean unknown = false;
				for (byte kind : streamed.kind) unknown |= kind == Route.UNSEEN;
				require(unknown, "First patch waited for the whole map");
			}
			parts.add(part);
		}, () -> false);
		while (!worker.isEmpty() || !owner.isEmpty()) {
			require(worker.size() <= 1 && owner.size() <= 1, "Streaming queues grew without bounds");
			if (!worker.isEmpty()) worker.remove().run();
			if (!owner.isEmpty()) owner.remove().run();
		}
		MapPayload streamedMap = completion.join();
		require(Arrays.equals(payload.height(), streamedMap.height()) && Arrays.equals(payload.land(), streamedMap.land()), "Streaming changed fine terrain");
		boolean[] visited = new boolean[map.kind.length];
		for (MapPayload part : parts) for (int cell = 0; cell < part.land().length; cell++) {
			if (!part.seen(cell)) continue;
			int source = streamed.at(part.fromX() + cell % part.side(), part.fromZ() + cell / part.side());
			require(!visited[source] && part.height()[cell] == payload.height()[source] && part.land()[cell] == payload.land()[source], "Incorrect streaming patch");
			visited[source] = true;
		}
		for (boolean seen : visited) require(seen, "Streaming missed an edge cell");
		seedCover(type, 80);
		Ground wet = new Ground(0, 0, 8, 1);
		guess.at(wet, 0, 0, 0);
		Object column = type.getMethod("resolveLodWaterColumn", int.class, int.class, int.class, boolean.class, double.class).invoke(generator, 0, 0, 80, true, 30.0);
		boolean hasWater = (boolean) column.getClass().getMethod("hasWater").invoke(column);
		int waterY = (int) column.getClass().getMethod("waterSurface").invoke(column);
		require(hasWater && wet.kind[0] == Route.WET && wet.height[0] == waterY + 1, "Water surface was guessed as dry land");
		Ski.LOGGER.info("[tellus-probe] PASS: {} real generated columns, {} direct fine map cells, {} incremental patches, negative coordinates, observed flags and detailed water height", compared, map.kind.length - 1, parts.size());
	}

	@SuppressWarnings("unchecked")
	private static void seedCover(Class<?> generator, int cover) throws ReflectiveOperationException {
		Object source = field(generator, "LAND_COVER_SOURCE").get(null);
		Cache<Object, Object> cache = (Cache<Object, Object>) field(source.getClass(), "cache").get(source);
		cache.invalidateAll();
		int size = field(source.getClass(), "RASTER_SIZE").getInt(null);
		Class<?> tile = Class.forName("com.yucareux.tellus.world.data.cover.TellusLandCoverSource$RasterTile");
		Constructor<?> raster = tile.getDeclaredConstructor(byte[].class);
		raster.setAccessible(true);
		byte[] values = new byte[size * size];
		Arrays.fill(values, (byte) cover);
		Object data = raster.newInstance((Object) values);
		Constructor<?> key = Class.forName("com.yucareux.tellus.world.data.cover.TellusLandCoverSource$TileKey").getDeclaredConstructor(int.class, int.class, int.class);
		key.setAccessible(true);
		for (int zoom = 8; zoom <= 13; zoom++) {
			int center = 1 << (zoom - 1);
			for (int x = center - 1; x <= center + 1; x++) for (int z = center - 1; z <= center + 1; z++) cache.put(key.newInstance(zoom, x, z), data);
		}
	}

	@SuppressWarnings("unchecked")
	private static void seedElevation(Class<?> generator) throws ReflectiveOperationException {
		Object source = field(generator, "ELEVATION_SOURCE").get(null);
		Cache<Object, Object> cache = (Cache<Object, Object>) field(source.getClass(), "cache").get(source);
		Method wrap = Class.forName("com.yucareux.tellus.world.data.elevation.ShortRaster").getDeclaredMethod("wrap", int.class, int.class, short[].class);
		wrap.setAccessible(true);
		Constructor<?> key = Class.forName("com.yucareux.tellus.world.data.elevation.TellusElevationSource$TileKey").getDeclaredConstructor(int.class, int.class, int.class);
		key.setAccessible(true);
		for (int zoom = 8; zoom <= 18; zoom++) {
			int center = 1 << (zoom - 1);
			double pixelMeters = 40_075_017.0 / ((1 << zoom) * 512.0);
			for (int tileX = center - 1; tileX <= center + 1; tileX++) {
				short[] samples = new short[512 * 512];
				for (int x = 0; x < 512; x++) {
					short height = (short) Math.clamp(Math.round(3000 + ((tileX - center) * 512.0 + x) * pixelMeters * 0.6), Short.MIN_VALUE, Short.MAX_VALUE);
					for (int z = 0; z < 512; z++) samples[z * 512 + x] = height;
				}
				Object raster = wrap.invoke(null, 512, 512, samples);
				for (int tileZ = center - 1; tileZ <= center + 1; tileZ++) cache.put(key.newInstance(zoom, tileX, tileZ), raster);
			}
		}
	}

	private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
		Field field = type.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private static void require(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}
}
