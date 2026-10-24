package dev.ski.probe;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.ski.Ski;
import dev.ski.core.terrain.Surface;
import dev.ski.route.Route;
import dev.ski.terrain.Observations;
import dev.ski.terrain.Terrain;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

/** Development-only comparisons and invalidation checks against the original scanner in a real world. */
final class ObservationBenchmark {
	private ObservationBenchmark() {}

	static void verify(ServerLevel level, Route.Ground template) {
		for (int scale : new int[] {1, 2, 4, 8, 16, 32}) {
			Route.Ground grid = new Route.Ground(-1, -1, 32 * scale, scale);
			identical(sample(level, grid, false), sample(level, grid, true));
			identical(sample(level, grid, false), sample(level, grid, true));
		}
		fixtures(level, template.fromX + template.side / 2, template.fromZ + template.side / 2);
		if (Boolean.getBoolean("ski.map.benchmark")) measure(level, template);
		Ski.LOGGER.info("[probe] exact observation checks: cold/warm grids, negative coordinates, surfaces, trees, edits, packets, section replacement, chunk ownership, dynamic shapes and tag reloads passed");
	}

	private static Route.Ground sample(ServerLevel level, Route.Ground template, boolean reuse) {
		int reach = template.side / 2 * template.scale;
		Route.Ground grid = new Route.Ground(template.fromX + reach + template.scale / 2,
				template.fromZ + reach + template.scale / 2, reach, template.scale);
		grid.survey(level, Long.MAX_VALUE, null, reuse);
		return grid;
	}

	private static void identical(Route.Ground expected, Route.Ground actual) {
		if (!Arrays.equals(expected.height, actual.height) || !Arrays.equals(expected.kind, actual.kind)
				|| !Arrays.equals(expected.surface, actual.surface)) {
			throw new IllegalStateException("Cached observations differ from original world scan at scale " + actual.scale);
		}
	}

	private static void clear(ServerLevel level, Route.Ground grid) {
		for (int z = grid.fromZ >> 4; z <= (grid.fromZ + grid.side * grid.scale - 1) >> 4; z++) {
			for (int x = grid.fromX >> 4; x <= (grid.fromX + grid.side * grid.scale - 1) >> 4; x++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk != null) {
					Observations observed = Observations.prepare(level, chunk);
					if (observed != null) observed.clear();
				}
			}
		}
	}

	private static void measure(ServerLevel level, Route.Ground template) {
		long[][] times = new long[3][11];
		Route.Ground[] samples = new Route.Ground[3];
		for (int run = -5; run < times[0].length; run++) {
			for (int mode = 0; mode < times.length; mode++) {
				if (mode == 1) clear(level, template);
				int reach = template.side / 2 * template.scale;
				Route.Ground grid = new Route.Ground(template.fromX + reach + template.scale / 2,
						template.fromZ + reach + template.scale / 2, reach, template.scale);
				long before = System.nanoTime();
				grid.survey(level, Long.MAX_VALUE, null, mode != 0);
				if (run >= 0) times[mode][run] = System.nanoTime() - before;
				samples[mode] = grid;
				if (mode > 0) identical(samples[0], grid);
			}
		}
		for (long[] sample : times) Arrays.sort(sample);
		Ski.LOGGER.info(String.format(Locale.ROOT,
				"[probe] exact observation benchmark %dx%d: original %.3f ms, cold %.3f ms (%.2fx), warm %.3f ms (%.2fx); cold %d scanned / %d reused, warm %d scanned / %d reused; all float heights, kinds and surfaces identical",
				template.side, template.side, times[0][5] / 1e6, times[1][5] / 1e6,
				(double) times[0][5] / Math.max(1, times[1][5]), times[2][5] / 1e6,
				(double) times[0][5] / Math.max(1, times[2][5]), samples[1].sampled, samples[1].reused, samples[2].sampled, samples[2].reused));
		clear(level, template);
		Route.Ground local = new Route.Ground(template.fromX + template.side / 2, template.fromZ + template.side / 2, 48, 1);
		sample(level, local, true);
		Route.Ground moved = new Route.Ground(template.fromX + template.side / 2,
				template.fromZ + template.side / 2 + 32, 48, 1);
		Route.Ground actual = sample(level, moved, true);
		identical(sample(level, moved, false), actual);
		if (actual.sampled == 0 || actual.reused == 0) throw new IllegalStateException("Moving should sample the new edge and reuse overlapping columns");
		Ski.LOGGER.info("[probe] moved observation grid 97x97 by 32 blocks: {} columns scanned, {} reused; identical to original scan", actual.sampled, actual.reused);
	}

	private static void fixtures(ServerLevel level, int x, int z) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockState[] states = {Blocks.STONE.defaultBlockState(), Blocks.SNOW_BLOCK.defaultBlockState(),
				Blocks.POWDER_SNOW.defaultBlockState(), Blocks.ICE.defaultBlockState(), Blocks.GRASS_BLOCK.defaultBlockState(),
				Blocks.OAK_SLAB.defaultBlockState(), Blocks.OAK_SLAB.defaultBlockState().setValue(BlockStateProperties.SLAB_TYPE, SlabType.TOP),
				Blocks.OAK_STAIRS.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.SNOW.defaultBlockState(),
				Blocks.OAK_LOG.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(), Blocks.SCAFFOLDING.defaultBlockState(),
				Blocks.SHULKER_BOX.defaultBlockState().setValue(BlockStateProperties.FACING, Direction.UP)};
		BlockState[] previous = new BlockState[states.length];
		for (int i = 0; i < states.length; i++) {
			previous[i] = level.getBlockState(pos.set(x + i, 310, z));
			level.setBlock(pos, states[i], Block.UPDATE_CLIENTS);
		}
		BlockState previousRoof = level.getBlockState(pos.set(x + 12, 313, z));
		// Scaffolding itself does not enter MOTION_BLOCKING; leaves make the original scanner visit it.
		level.setBlock(pos, Blocks.OAK_LEAVES.defaultBlockState(), Block.UPDATE_CLIENTS);
		Route.Ground grid = new Route.Ground(x + states.length / 2, z, 16, 1);
		try {
			identical(sample(level, grid, false), sample(level, grid, true));
			Route.Ground warm = sample(level, grid, true);
			identical(sample(level, grid, false), warm);
			if (warm.reused == 0 || warm.sampled == 0) throw new IllegalStateException("Dynamic shapes must be sampled while fixed columns are reused");
			BlockPos boxPos = new BlockPos(x + 13, 310, z);
			ShulkerBoxBlockEntity box = (ShulkerBoxBlockEntity) level.getBlockEntity(boxPos);
			box.triggerEvent(1, 1);
			ShulkerBoxBlockEntity.tick(level, boxPos, states[13], box);
			Route.Ground beforeOpening = sample(level, grid, true);
			for (int tick = 0; tick < 5; tick++) ShulkerBoxBlockEntity.tick(level, boxPos, states[13], box);
			Route.Ground afterOpening = sample(level, grid, true);
			identical(sample(level, grid, false), afterOpening);
			if (beforeOpening.height[beforeOpening.at(boxPos.getX(), z)] >= afterOpening.height[afterOpening.at(boxPos.getX(), z)]) {
				throw new IllegalStateException("An animated block entity kept its old observed collision height");
			}
			level.setBlock(pos.set(x, 310, z), Blocks.SNOW_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
			identical(sample(level, grid, false), sample(level, grid, true));
			level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
			identical(sample(level, grid, false), sample(level, grid, true));

			LevelChunk chunk = level.getChunk(x >> 4, z >> 4);
			LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(310));
			FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
			try {
				section.setBlockState(x & 15, 310 & 15, z & 15, Blocks.STONE.defaultBlockState());
				section.write(buffer);
				section.setBlockState(x & 15, 310 & 15, z & 15, Blocks.AIR.defaultBlockState());
				sample(level, grid, true);
				section.read(buffer);
				Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.MOTION_BLOCKING));
				identical(sample(level, grid, false), sample(level, grid, true));
			} finally {
				buffer.release();
			}
			LevelChunkSection replacement = new LevelChunkSection(section.getStates().copy(), section.getBiomes());
			replacement.setBlockState(x & 15, 310 & 15, z & 15, Blocks.SNOW_BLOCK.defaultBlockState());
			chunk.getSections()[chunk.getSectionIndex(310)] = replacement;
			identical(sample(level, grid, false), sample(level, grid, true));
			chunk.getSections()[chunk.getSectionIndex(310)] = section;
			section.getStates().set(x & 15, 310 & 15, z & 15, Blocks.SNOW_BLOCK.defaultBlockState());
			section.recalcBlockCounts();
			identical(sample(level, grid, false), sample(level, grid, true));
			section.setBlockState(x & 15, 310 & 15, z & 15, Blocks.STONE.defaultBlockState());
			sample(level, grid, true);
			if (Observations.prepare(level, chunk) == Observations.prepare(level, new LevelChunk(level, chunk.getPos()))) {
				throw new IllegalStateException("A new chunk inherited observations for the same coordinates");
			}

			Map<TagKey<Block>, List<Holder<Block>>> tags = new HashMap<>();
			BuiltInRegistries.BLOCK.getTags().forEach(tag -> tags.put(tag.getFirst(), tag.getSecond().stream().toList()));
			Map<TagKey<Block>, List<Holder<Block>>> changed = new HashMap<>(tags);
			changed.put(Terrain.SNOW, List.of(Blocks.STONE.builtInRegistryHolder()));
			try {
				BuiltInRegistries.BLOCK.bindTags(changed);
				identical(sample(level, grid, false), sample(level, grid, true));
				Route.Ground tagged = sample(level, grid, true);
				if (tagged.surface[tagged.at(x, z)] != Surface.SNOW.ordinal()) throw new IllegalStateException("Tag reload did not update the observed surface");
			} finally {
				BuiltInRegistries.BLOCK.bindTags(tags);
			}
			identical(sample(level, grid, false), sample(level, grid, true));
		} finally {
			level.setBlock(pos.set(x + 12, 313, z), previousRoof, Block.UPDATE_CLIENTS);
			for (int i = 0; i < states.length; i++) level.setBlock(pos.set(x + i, 310, z), previous[i], Block.UPDATE_CLIENTS);
		}
	}
}
