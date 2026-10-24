package dev.ski.terrain;

import java.util.Arrays;

import dev.ski.rider.Wall;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The ground as a surface that may face any way at all: up, as a slope does, out of the side of a wall, or down
 * from under an overhang. {@link Terrain} has one height to each point of the map and so no walls, and this
 * is for where that is not enough: see {@link Wall}.
 *
 * <p>The surface near a point is a plane fitted to the faces of the blocks around it that are open to the air
 * and face much the way the surface did: its normal is the sum of theirs, each by its area, so that a stair of
 * blocks faces the way the slope that it makes does, however steep; and it goes through their outermost corners,
 * the edges of the steps, which is what skis ride on. The nearer faces have the more say, falling to none at
 * {@link #RADIUS}, and so it turns smoothly as the point moves.
 */
public final class WallSurface {
	/** How far from the point the faces have any say. */
	static final double RADIUS = 2.5;
	/** Faces further than this in front of or behind the surface as it was are something else: a ceiling, the far side of a gap. */
	private static final double BAND = 1.5;
	/**
	 * A face counts not at all if it faces less of the way the surface did than this, as a cosine, and all of it
	 * from {@link #FACING_ALL}: so one that faces across it counts by half, which is how a wall comes to be felt
	 * from the floor at the foot of it, and one that faces back across a gap does not count.
	 */
	private static final double FACING_LEAST = -0.35, FACING_ALL = 0.35;
	/** Fitted facing further than this from the way that it was thought to, it is fitted again facing the way it was found to. */
	private static final double AGAIN = Math.cos(Math.toRadians(5));
	/** Less than this, by area and nearness, is too little to be a surface. */
	private static final double LEAST = 1.5;
	/** Faces that point every which way, as on the point of a corner, are no surface either: their sum is to be at least this share of them. */
	private static final double TOGETHER = 0.6;
	private static final Direction[] SIDES = Direction.values();
	/** Each face that counts, as its weight, which side it is, and the box it is with no depth to it, from the point. */
	private static final int FACE = 8;

	private WallSurface() {
	}

	/**
	 * The plane of the surface: the points whose distance along {@code normal} is {@code offset}. And how far
	 * from the nearest of the faces that it was fitted to the point on it is that is nearest to the point fitted
	 * about, which is as far as there is nothing under the skis.
	 */
	public record Patch(boolean valid, Vector3dc normal, double offset, double near) {
		static final Patch NONE = new Patch(false, new Vector3d(0, 1, 0), 0, Double.POSITIVE_INFINITY);

		/** How far a point is out from the surface, along its normal: inside it if negative. */
		public double distance(Vector3dc point) {
			return point.dot(normal) - offset;
		}
	}

	/**
	 * Fits the surface around a point.
	 *
	 * @param facing the way the surface faced, or is thought to: what faces away from that is not part of it
	 */
	public static Patch fit(BlockGetter level, Vector3dc point, Vector3dc facing) {
		Patch first = scan(level, point, facing);
		if (!first.valid() || first.normal().dot(facing) >= AGAIN) {
			return first;
		}
		Patch again = scan(level, point, first.normal());
		return again.valid() ? again : first;
	}

	private static Patch scan(BlockGetter level, Vector3dc point, Vector3dc facing) {
		double x = point.x(), y = point.y(), z = point.z();
		double fx = facing.x(), fy = facing.y(), fz = facing.z();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(), beside = new BlockPos.MutableBlockPos();
		double[] faces = new double[FACE * 64];
		int count = 0;
		double sumX = 0, sumY = 0, sumZ = 0, total = 0;
		for (int blockX = Mth.floor(x - RADIUS); blockX <= Mth.floor(x + RADIUS); blockX++) {
			for (int blockY = Mth.floor(y - RADIUS); blockY <= Mth.floor(y + RADIUS); blockY++) {
				for (int blockZ = Mth.floor(z - RADIUS); blockZ <= Mth.floor(z + RADIUS); blockZ++) {
					VoxelShape shape = shape(level, pos.set(blockX, blockY, blockZ));
					if (shape.isEmpty()) {
						continue;
					}
					for (AABB box : shape.toAabbs()) {
						for (Direction side : SIDES) {
							double stepX = side.getStepX(), stepY = side.getStepY(), stepZ = side.getStepZ();
							double faced = smooth((stepX * fx + stepY * fy + stepZ * fz - FACING_LEAST) / (FACING_ALL - FACING_LEAST));
							if (faced <= 0) {
								continue;
							}
							// The face, as a box with no depth to it, from the point.
							double minX = blockX + box.minX - x, maxX = blockX + box.maxX - x;
							double minY = blockY + box.minY - y, maxY = blockY + box.maxY - y;
							double minZ = blockZ + box.minZ - z, maxZ = blockZ + box.maxZ - z;
							switch (side) {
								case EAST -> minX = maxX;
								case WEST -> maxX = minX;
								case UP -> minY = maxY;
								case DOWN -> maxY = minY;
								case SOUTH -> minZ = maxZ;
								case NORTH -> maxZ = minZ;
							}
							double area = side.getAxis() == Direction.Axis.X ? (maxY - minY) * (maxZ - minZ)
									: side.getAxis() == Direction.Axis.Y ? (maxX - minX) * (maxZ - minZ) : (maxX - minX) * (maxY - minY);
							if (area < 1.0E-4) {
								continue;
							}
							double nearX = Mth.clamp(0, minX, maxX), nearY = Mth.clamp(0, minY, maxY), nearZ = Mth.clamp(0, minZ, maxZ);
							double far = nearX * nearX + nearY * nearY + nearZ * nearZ;
							if (far >= RADIUS * RADIUS || Math.abs(nearX * fx + nearY * fy + nearZ * fz) > BAND) {
								continue;
							}
							// Covered by what is next to it, it is inside the ground and not on it.
							if (solid(level, beside, x + (minX + maxX) / 2 + stepX * 1.0E-3, y + (minY + maxY) / 2 + stepY * 1.0E-3, z + (minZ + maxZ) / 2 + stepZ * 1.0E-3)) {
								continue;
							}
							double near = 1 - far / (RADIUS * RADIUS), weight = area * near * near * faced;
							sumX += weight * stepX;
							sumY += weight * stepY;
							sumZ += weight * stepZ;
							total += weight;
							if (count * FACE == faces.length) {
								faces = Arrays.copyOf(faces, faces.length * 2);
							}
							int at = count++ * FACE;
							faces[at] = weight;
							faces[at + 1] = side.ordinal();
							faces[at + 2] = minX;
							faces[at + 3] = maxX;
							faces[at + 4] = minY;
							faces[at + 5] = maxY;
							faces[at + 6] = minZ;
							faces[at + 7] = maxZ;
						}
					}
				}
			}
		}
		double length = Math.sqrt(sumX * sumX + sumY * sumY + sumZ * sumZ);
		if (total < LEAST || length < TOGETHER * total) {
			return Patch.NONE;
		}
		double nx = sumX / length, ny = sumY / length, nz = sumZ / length;
		// Through the outermost corner of each face, on the whole: the edges of steps, which are what is ridden on.
		double offset = 0;
		for (int face = 0; face < count; face++) {
			int at = face * FACE;
			offset += faces[at] * (Math.max(faces[at + 2] * nx, faces[at + 3] * nx) + Math.max(faces[at + 4] * ny, faces[at + 5] * ny)
					+ Math.max(faces[at + 6] * nz, faces[at + 7] * nz));
		}
		offset /= total;
		// The point on it nearest to the point fitted about, and how far that is from anything there.
		double onX = nx * offset, onY = ny * offset, onZ = nz * offset, nearest = Double.POSITIVE_INFINITY;
		for (int face = 0; face < count; face++) {
			int at = face * FACE;
			double dx = Mth.clamp(onX, faces[at + 2], faces[at + 3]) - onX, dy = Mth.clamp(onY, faces[at + 4], faces[at + 5]) - onY,
					dz = Mth.clamp(onZ, faces[at + 6], faces[at + 7]) - onZ;
			nearest = Math.min(nearest, dx * dx + dy * dy + dz * dz);
		}
		return new Patch(true, new Vector3d(nx, ny, nz), offset + x * nx + y * ny + z * nz, Math.sqrt(nearest));
	}

	/** What of a block is in the way of skis: what is in the way of anyone, and all of powder snow, which skis ride on. */
	private static VoxelShape shape(BlockGetter level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir()) {
			return Shapes.empty();
		}
		return state.is(Blocks.POWDER_SNOW) ? Shapes.block() : state.getCollisionShape(level, pos);
	}

	/** Whether a point is inside something in the way of skis. */
	private static boolean solid(BlockGetter level, BlockPos.MutableBlockPos pos, double x, double y, double z) {
		VoxelShape shape = shape(level, pos.set(Mth.floor(x), Mth.floor(y), Mth.floor(z)));
		if (shape.isEmpty()) {
			return false;
		}
		double localX = x - pos.getX(), localY = y - pos.getY(), localZ = z - pos.getZ();
		for (AABB box : shape.toAabbs()) {
			if (localX > box.minX && localX < box.maxX && localY > box.minY && localY < box.maxY && localZ > box.minZ && localZ < box.maxZ) {
				return true;
			}
		}
		return false;
	}

	private static double smooth(double t) {
		return t <= 0 ? 0 : t >= 1 ? 1 : t * t * (3 - 2 * t);
	}
}
