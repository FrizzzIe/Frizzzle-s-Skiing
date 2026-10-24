package dev.ski.client.fx;

import java.util.Arrays;

import dev.ski.core.terrain.Surface;
import dev.ski.terrain.Terrain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Visible snow surfaces at Octant's quarter-block resolution, without an Octant dependency. */
final class TrackSurface {
	static final int SIZE = 4, CELLS = SIZE * SIZE;
	private static final double UP = 1, DOWN = 1.5;
	final double[] heights = new double[CELLS];
	final int[] levels = new int[CELLS];
	final BlockState[] states = new BlockState[CELLS];
	final VoxelShape[] shapes = new VoxelShape[CELLS];
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

	void sample(BlockGetter level, int x, int z, double y) {
		Arrays.fill(heights, Double.NaN);
		Arrays.fill(states, null);
		Arrays.fill(shapes, null);
		int left = 0xFFFF;
		for (int at = Mth.floor(y + UP), least = Mth.floor(y - DOWN); at >= least && left != 0; at--) {
			BlockState state = level.getBlockState(pos.set(x, at, z));
			if (state.isAir()) continue;
			VoxelShape shape = shape(state, level, pos);
			if (shape.isEmpty()) continue;
			Surface surface = Terrain.surface(state);
			boolean snow = surface == Surface.SNOW || surface == Surface.POWDER;
			for (int cell = 0; cell < CELLS; cell++) {
				if ((left & 1 << cell) == 0) continue;
				double high = shape.max(Direction.Axis.Y, (cell / SIZE + 0.5) / SIZE, (cell % SIZE + 0.5) / SIZE);
				if (high == Double.NEGATIVE_INFINITY) continue;
				left &= ~(1 << cell);
				if (snow) {
					heights[cell] = at + high;
					levels[cell] = at;
					states[cell] = state;
					shapes[cell] = shape;
				}
			}
		}
	}

	static VoxelShape shape(BlockState state, BlockGetter level, BlockPos pos) {
		// Legacy Octant selection omits its decorative snow; its occlusion shape includes it.
		// Sidecar carriers include snow in both shapes, including supported gaps and tops above 1.
		return Terrain.lying(state) > 0 ? state.getOcclusionShape(level, pos) : state.getShape(level, pos);
	}

	static boolean unchanged(BlockGetter level, BlockPos pos, BlockState state, VoxelShape shape) {
		if (level.getBlockState(pos) != state) return false;
		VoxelShape current = shape(state, level, pos);
		return current == shape || !Shapes.joinIsNotEmpty(current, shape, BooleanOp.NOT_SAME);
	}

	/** Merge only cells sharing a height and supporting block, so every patch can be invalidated correctly. */
	void patches(PatchConsumer consumer) {
		int used = 0;
		for (int cell = 0; cell < CELLS; cell++) {
			if ((used & 1 << cell) != 0 || Double.isNaN(heights[cell])) continue;
			int x = cell % SIZE, z = cell / SIZE, width = 1, depth = 1;
			while (x + width < SIZE && matches(cell, cell + width, used)) width++;
			rows: while (z + depth < SIZE) {
				for (int dx = 0; dx < width; dx++) {
					if (!matches(cell, cell + depth * SIZE + dx, used)) break rows;
				}
				depth++;
			}
			for (int dz = 0; dz < depth; dz++) for (int dx = 0; dx < width; dx++) used |= 1 << (cell + dz * SIZE + dx);
			consumer.accept(x / (double) SIZE, z / (double) SIZE, (x + width) / (double) SIZE, (z + depth) / (double) SIZE, cell);
		}
	}

	private boolean matches(int first, int next, int used) {
		return (used & 1 << next) == 0 && heights[first] == heights[next]
				&& levels[first] == levels[next] && states[first] == states[next];
	}

	@FunctionalInterface
	interface PatchConsumer {
		void accept(double fromX, double fromZ, double toX, double toZ, int cell);
	}
}
