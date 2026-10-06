package dev.ski;

import java.util.Arrays;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * What the ground is like under a skier. Blocks make a staircase of any slope, so skiing is done on a plane
 * fitted through the ground around the skier instead: that gives a slope to slide down and a height that
 * changes smoothly. A step of a whole block is still a bump after that, only a rounded one.
 *
 * <p>Not all ground is of whole blocks. The octant mod cuts its own into eight parts to a block, so that a
 * block of it may be of a different height in each of its four quarters; and the ground is looked at here in
 * the middle of each quarter, which sees all that there is to see of such. That mod is not needed, and
 * nothing of it is known here but what its blocks are called.
 */
public final class SkiTerrain {
	/** Blocks that skis slide on, by what they are like to ski. Blocks with snow lying on them count as snow. */
	public static final TagKey<Block> SNOW = TagKey.create(Registries.BLOCK, Ski.id("snow"));
	public static final TagKey<Block> ICE = TagKey.create(Registries.BLOCK, Ski.id("ice"));
	public static final TagKey<Block> GRASS = TagKey.create(Registries.BLOCK, Ski.id("grass"));

	/** The ground is sampled this far around, at points this far apart: four to a block, to see half blocks. */
	private static final double RADIUS = 3.0;
	private static final double SPACING = 0.5;
	/** The steepest slope that is reported, as a rise per block. */
	private static final double MAX_GRADIENT = 2.0;
	/** The most that the ground may rise or fall from one sample to the next and still be the same ground. */
	private static final double STEP = 2.01;
	/** How far above and below a skier's feet the ground under them is looked for. */
	private static final double REACH_UP = 0.75, REACH_DOWN = 2.5;
	/** Whose the blocks of the octant mod are, what they are called that have snow lying on them, and how thick it is drawn there. */
	private static final String OCTANT = "octant", LYING = "snow";
	private static final double SHEET = 0.125;

	private SkiTerrain() {
	}

	/** A plane through the ground: its height at the place asked about, and how much it rises per block. */
	public record Fit(boolean valid, double height, double gradX, double gradZ) {
		public static final Fit NONE = new Fit(false, 0, 0, 0);
	}

	/** What skis are on, as far as how they slide goes. */
	public enum Surface {
		SNOW(0.0006, 1, 1, 0.2, 0),
		/** Deep and loose: the skis run in it more than on it, which costs a little. */
		POWDER(0.0008, 1.1, 1, 0.19, 0),
		/**
		 * Next to no friction and nothing to plough through, but little for an edge or a pole to bite on either.
		 * What a pole does get out of it is not lost again before the next push, though.
		 */
		ICE(0.0003, 0.7, 0.35, 0.15, 0.015),
		/** Slides, on enough of a slope. */
		GRASS(0.003, 1.4, 1, 0.17, 0),
		/** Anything else, which skis grind to a halt on. */
		NONE(0.03, 1, 1, 0.2, 0);

		/** Speed lost to friction each tick. */
		public final double friction;
		/** How much of the drag there is on snow. */
		public final double drag;
		/** How well the edges hold, for turning, braking and climbing, next to snow. */
		public final double grip;
		/** The speed that pushing with the poles can get to. */
		public final double push;
		/**
		 * The speed that the poles add in each tick that they are in the ground, whatever the speed is already.
		 * Only where it slides well enough for one push to be there still for the next to add to.
		 */
		public final double stroke;

		Surface(double friction, double drag, double grip, double push, double stroke) {
			this.friction = friction;
			this.drag = drag;
			this.grip = grip;
			this.push = push;
			this.stroke = stroke;
		}

		public boolean skiable() {
			return this != NONE;
		}
	}

	public static Surface surface(Player player) {
		Level level = player.level();
		BlockPos pos = player.getOnPos();
		// Whatever lies on the block stood on decides, if it is anything: snow on grass is snow.
		Surface lying = surface(level.getBlockState(pos.above()));
		return lying != Surface.NONE ? lying : surface(level.getBlockState(pos));
	}

	public static Surface surface(BlockState state) {
		if (state.is(Blocks.POWDER_SNOW)) {
			return Surface.POWDER;
		}
		if (state.is(SNOW)) {
			return Surface.SNOW;
		}
		// Snowy grass and the like, of any mod.
		for (Property<?> property : state.getProperties()) {
			if (property instanceof BooleanProperty flag && (property.getName().equals("snowy") || property.getName().equals("snow")) && state.getValue(flag)) {
				return Surface.SNOW;
			}
		}
		return state.is(ICE) ? Surface.ICE : state.is(GRASS) ? Surface.GRASS : Surface.NONE;
	}

	/** How high a shape reaches in the middle of one of the four quarters of its block, or negative infinity if nothing of it is there. */
	public static double quarter(VoxelShape shape, int quarter) {
		return shape.max(Direction.Axis.Y, (quarter >> 1) * 0.5 + 0.25, (quarter & 1) * 0.5 + 0.25);
	}

	/**
	 * How far over what holds a skier up the snow is seen to reach on a block, if it is one of the octant mod's
	 * with snow lying on it. That mod draws a sheet of snow on each quarter of such a block that ends short of
	 * its top, and where a quarter has nothing in it, on the block under it; and none of that is in anyone's way.
	 */
	public static double lying(BlockState state) {
		return state.getBlock().builtInRegistryHolder().key().location().getNamespace().equals(OCTANT)
				&& state.getBlock().getStateDefinition().getProperty(LYING) instanceof BooleanProperty lying && state.getValue(lying) ? SHEET : 0;
	}

	/**
	 * The height of the ground at a point: the top of a block there with room above it, the one nearest to
	 * {@code y} of those no further than {@code up} above and {@code down} below it. NaN if there is none, as
	 * inside a wall or over a drop.
	 */
	public static double height(Level level, double x, double y, double z, double up, double down, BlockPos.MutableBlockPos pos) {
		int blockX = Mth.floor(x), blockZ = Mth.floor(z);
		double localX = x - blockX, localZ = z - blockZ;
		int top = Mth.floor(y + up), bottom = Mth.floor(y - down);
		boolean covered = !Double.isInfinite(top(level, pos.set(blockX, top + 1, blockZ), localX, localZ));
		double best = Double.NaN, off = Double.POSITIVE_INFINITY;
		for (int blockY = top; blockY >= bottom; blockY--) {
			double height = top(level, pos.set(blockX, blockY, blockZ), localX, localZ);
			if (Double.isInfinite(height)) {
				covered = false;
				continue;
			}
			height += blockY;
			if (!covered && height <= y + up && height >= y - down) {
				if (Math.abs(height - y) >= off) {
					break;
				}
				best = height;
				off = Math.abs(height - y);
			}
			covered = true;
			if (height < y - off) {
				break;
			}
		}
		return best;
	}

	/** How high a block reaches at a point within it, or negative infinity if it is not in the way there. */
	private static double top(Level level, BlockPos pos, double localX, double localZ) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir()) {
			return Double.NEGATIVE_INFINITY;
		}
		// Skis ride on powder snow, which otherwise only holds up what stands on it.
		VoxelShape shape = state.is(Blocks.POWDER_SNOW) ? Shapes.block() : state.getCollisionShape(level, pos);
		return shape.isEmpty() ? Double.NEGATIVE_INFINITY : shape.max(Direction.Axis.Y, localZ, localX);
	}

	/**
	 * Fits a plane through the ground around a point by least squares, giving the nearer ground more say.
	 *
	 * <p>The ground is sampled at places fixed in the world and weighted by a smooth function of how far they
	 * are from the point, falling to nothing at {@link #RADIUS}. So the plane turns smoothly as the point
	 * moves: no sample comes or goes with any weight, and none changes height on the way.
	 *
	 * <p>What counts as the ground is what can be got to from under the point without a step of more than
	 * {@link #STEP} from one sample to the next. A wall, a tree or the foot of a cliff is not part of the slope.
	 */
	public static Fit fit(Level level, double x, double y, double z) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int fromI = Mth.floor((x - RADIUS) / SPACING - 0.5) + 1, toI = Mth.floor((x + RADIUS) / SPACING - 0.5);
		int fromJ = Mth.floor((z - RADIUS) / SPACING - 0.5) + 1, toJ = Mth.floor((z + RADIUS) / SPACING - 0.5);
		int width = toI - fromI + 1, depth = toJ - fromJ + 1;
		double[] heights = new double[width * depth];
		Arrays.fill(heights, Double.NaN);
		int[] reached = new int[width * depth];
		int count = 0;

		// Start from the four samples around the point, on whatever is under it.
		int nearI = Mth.floor(x / SPACING - 0.5) - fromI, nearJ = Mth.floor(z / SPACING - 0.5) - fromJ;
		for (int corner = 0; corner < 4; corner++) {
			int i = nearI + (corner & 1), j = nearJ + (corner >> 1);
			if (i < 0 || i >= width || j < 0 || j >= depth) {
				continue;
			}
			double height = height(level, (fromI + i + 0.5) * SPACING, y, (fromJ + j + 0.5) * SPACING, REACH_UP, REACH_DOWN, pos);
			if (!Double.isNaN(height)) {
				heights[i * depth + j] = height;
				reached[count++] = i * depth + j;
			}
		}
		for (int next = 0; next < count; next++) {
			int i = reached[next] / depth, j = reached[next] % depth;
			double from = heights[reached[next]];
			for (int side = 0; side < 4; side++) {
				int besideI = i + (side == 0 ? 1 : side == 1 ? -1 : 0), besideJ = j + (side == 2 ? 1 : side == 3 ? -1 : 0);
				if (besideI < 0 || besideI >= width || besideJ < 0 || besideJ >= depth || !Double.isNaN(heights[besideI * depth + besideJ])) {
					continue;
				}
				double sampleX = (fromI + besideI + 0.5) * SPACING, sampleZ = (fromJ + besideJ + 0.5) * SPACING;
				if ((sampleX - x) * (sampleX - x) + (sampleZ - z) * (sampleZ - z) >= RADIUS * RADIUS) {
					continue;
				}
				double height = height(level, sampleX, from, sampleZ, STEP, STEP, pos);
				if (!Double.isNaN(height)) {
					heights[besideI * depth + besideJ] = height;
					reached[count++] = besideI * depth + besideJ;
				}
			}
		}

		double sw = 0, sx = 0, sz = 0, sxx = 0, sxz = 0, szz = 0, sh = 0, sxh = 0, szh = 0;
		for (int next = 0; next < count; next++) {
			double dx = (fromI + reached[next] / depth + 0.5) * SPACING - x, dz = (fromJ + reached[next] % depth + 0.5) * SPACING - z;
			double near = Math.max(0, 1 - (dx * dx + dz * dz) / (RADIUS * RADIUS));
			double height = heights[reached[next]] - y;
			double weight = near * near;
			sw += weight;
			sx += weight * dx;
			sz += weight * dz;
			sxx += weight * dx * dx;
			sxz += weight * dx * dz;
			szz += weight * dz * dz;
			sh += weight * height;
			sxh += weight * dx * height;
			szh += weight * dz * height;
		}
		if (count < 20) {
			return Fit.NONE;
		}
		// Normal equations of height = a + b dx + c dz, solved by Cramer's rule.
		double det = sw * (sxx * szz - sxz * sxz) - sx * (sx * szz - sxz * sz) + sz * (sx * sxz - sxx * sz);
		if (det < 0.05 * sw * sw * sw) {
			return Fit.NONE;
		}
		double a = (sh * (sxx * szz - sxz * sxz) - sx * (sxh * szz - sxz * szh) + sz * (sxh * sxz - sxx * szh)) / det;
		double b = (sw * (sxh * szz - szh * sxz) - sh * (sx * szz - sxz * sz) + sz * (sx * szh - sxh * sz)) / det;
		double c = (sw * (sxx * szh - sxz * sxh) - sx * (sx * szh - sxh * sz) + sh * (sx * sxz - sxx * sz)) / det;
		double gradient = Math.sqrt(b * b + c * c);
		if (gradient > MAX_GRADIENT) {
			b *= MAX_GRADIENT / gradient;
			c *= MAX_GRADIENT / gradient;
		}
		return new Fit(true, y + a, b, c);
	}
}
