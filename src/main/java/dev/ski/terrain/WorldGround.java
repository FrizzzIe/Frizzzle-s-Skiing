package dev.ski.terrain;

import static dev.ski.core.route.Route.OPEN;
import static dev.ski.core.route.Route.TREE;
import static dev.ski.core.route.Route.UNSEEN;
import static dev.ski.core.route.Route.WET;
import static dev.ski.core.route.Route.WOODED;

import dev.ski.core.route.Ground;
import dev.ski.core.terrain.Surface;
import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The ground of a world as it is there to be looked at, read into a {@link Ground} for a way to be found in. */
public final class WorldGround {
	private WorldGround() {
	}

	/** How high the ground is at a place in the world, or NaN where the world is not there to be seen. */
	public static float height(Level level, double x, double z) {
		int blockX = Mth.floor(x), blockZ = Mth.floor(z);
		ChunkAccess chunk = level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4);
		float[] height = new float[1];
		byte[] kind = {UNSEEN}, surface = new byte[1];
		if (chunk != null) {
			scan(level, chunk, new BlockPos.MutableBlockPos(), blockX, blockZ, height, kind, surface, 0);
		}
		return kind[0] == UNSEEN ? Float.NaN : height[0];
	}

	/**
	 * Looks at the country as far as it is there to be seen, a chunk at a time, until all of it has been or
	 * the time is up.
	 *
	 * @return whether all of it has been
	 */
	public static boolean survey(Ground country, Level level, long until) {
		return survey(country, level, until, null);
	}

	/** Maps can publish nearby chunks first; route sampling retains its original order. */
	public static boolean survey(Ground country, Level level, long until, @Nullable int[] order) {
		return survey(country, level, until, order, true);
	}

	/**
	 * Whether a survey goes cell by cell, each looked at in the chunk its middle is in, and not chunk by chunk:
	 * where cells are wider than chunks most chunks hold no middle of a cell, and a map 512 blocks to the cell
	 * would otherwise look up some 268 million chunks to find 263 thousand cells.
	 */
	public static boolean byCell(Ground country) {
		return country.scale > 16;
	}

	/** The uncached path is retained for development comparisons against actual world observations. */
	public static boolean survey(Ground country, Level level, long until, @Nullable int[] order, boolean reuse) {
		int side = country.side, fromX = country.fromX, fromZ = country.fromZ, scale = country.scale;
		float[] height = country.height;
		byte[] kind = country.kind, surface = country.surface;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		if (byCell(country)) {
			for (; country.surveyed < side * side; country.surveyed++) {
				if (System.nanoTime() > until) return false;
				int cell = country.surveyed, x = fromX + cell % side * scale + scale / 2, z = fromZ + cell / side * scale + scale / 2;
				ChunkAccess terrain = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
				if (terrain == null) continue;
				Observations observed = reuse ? Observations.prepare(level, terrain) : null;
				if (observed == null) {
					scan(level, terrain, pos, x, z, height, kind, surface, cell);
					country.sampled++;
				} else if (observed.read(level, terrain, pos, x, z, height, kind, surface, cell)) country.reused++;
				else country.sampled++;
				if (kind[cell] == TREE) kind[cell] = WOODED;
			}
			return true;
		}
		int across = (fromX + side * scale - 1 >> 4) - (fromX >> 4) + 1, down = (fromZ + side * scale - 1 >> 4) - (fromZ >> 4) + 1;
		for (; country.surveyed < across * down; country.surveyed++) {
			if (System.nanoTime() > until) {
				return false;
			}
			int chunk = order == null ? country.surveyed : order[country.surveyed];
			int chunkX = (fromX >> 4) + chunk % across, chunkZ = (fromZ >> 4) + chunk / across;
			ChunkAccess terrain = level.getChunkSource().getChunkNow(chunkX, chunkZ);
			if (terrain == null) {
				continue;
			}
			Observations observed = reuse ? Observations.prepare(level, terrain) : null;
			for (int cellX = Math.max(0, Math.floorDiv((chunkX << 4) - fromX - scale / 2 + scale - 1, scale)); cellX < side && fromX + cellX * scale + scale / 2 <= (chunkX << 4) + 15; cellX++) {
				for (int cellZ = Math.max(0, Math.floorDiv((chunkZ << 4) - fromZ - scale / 2 + scale - 1, scale)); cellZ < side && fromZ + cellZ * scale + scale / 2 <= (chunkZ << 4) + 15; cellZ++) {
					int cell = cellX + cellZ * side;
					int x = fromX + cellX * scale + scale / 2, z = fromZ + cellZ * scale + scale / 2;
					if (observed == null) {
						scan(level, terrain, pos, x, z, height, kind, surface, cell);
						country.sampled++;
					} else if (observed.read(level, terrain, pos, x, z, height, kind, surface, cell)) country.reused++;
					else country.sampled++;
					// One tree does not close a cell of several blocks.
					if (scale > 1 && kind[cell] == TREE) {
						kind[cell] = WOODED;
					}
				}
			}
		}
		return true;
	}

	/**
	 * Looks down a column of the world for the ground: through what snow lies on top, and through the trees, to
	 * what they stand on. What it finds is put down for a cell, of which nothing is said if there is no ground.
	 */
	private static void scan(Level level, ChunkAccess chunk, BlockPos.MutableBlockPos pos, int blockX, int blockZ, float[] height, byte[] kind, byte[] surface, int cell) {
		BlockState air = Blocks.AIR.defaultBlockState(), above = air;
		int roof = Integer.MAX_VALUE;
		boolean trunk = false;
		for (int blockY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, blockX, blockZ) + 2, bottom = level.getMinBuildHeight(); blockY >= bottom; blockY--) {
			BlockState state = chunk.getBlockState(pos.set(blockX, blockY, blockZ));
			if (state.isAir()) {
				above = state;
				continue;
			}
			if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
				roof = blockY;
				trunk |= state.is(BlockTags.LOGS);
				above = air;
				continue;
			}
			if (!state.getFluidState().isEmpty()) {
				height[cell] = blockY + 1;
				kind[cell] = WET;
				return;
			}
			VoxelShape shape = state.is(Blocks.POWDER_SNOW) ? Shapes.block() : state.getCollisionShape(level, pos);
			if (shape.isEmpty()) {
				above = state;
				continue;
			}
			Surface lying = Terrain.surface(above);
			height[cell] = (float) (blockY + level(shape));
			surface[cell] = (byte) (lying != Surface.NONE ? lying : Terrain.surface(state)).ordinal();
			// A trunk is in the way, and so are branches with no room to stand under them.
			kind[cell] = trunk || roof < blockY + 3 ? TREE : OPEN;
			return;
		}
	}

	/**
	 * How high a block is to ski over that has this shape. One that is not all of a height, as the ground is
	 * that the octant mod makes, is as high as its four quarters come to between them, where skis are held up;
	 * and one that has nothing in the middle of any quarter is as high as it reaches at all.
	 */
	public static double level(VoxelShape shape) {
		if (shape == Shapes.block()) {
			return 1;
		}
		double all = 0;
		boolean any = false;
		for (int quarter = 0; quarter < 4; quarter++) {
			double high = Terrain.quarter(shape, quarter);
			if (high > 0) {
				all += high;
				any = true;
			}
		}
		return any ? all / 4 : shape.max(Direction.Axis.Y);
	}
}
