package dev.ski.rider;

import static org.junit.jupiter.api.Assertions.*;

import java.util.function.BiPredicate;

import dev.ski.core.rider.Forces;
import dev.ski.terrain.WallSurface;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

class WallTest {
	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	/** Snow wherever {@code solid} says of a block, by its x and y, all along z. */
	private static BlockGetter world(BiPredicate<Integer, Integer> solid) {
		return new BlockGetter() {
			@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
			@Override public BlockState getBlockState(BlockPos pos) {
				return solid.test(pos.getX(), pos.getY()) ? Blocks.SNOW_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
			}
			@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
			@Override public int getHeight() { return 384; }
			@Override public int getMinBuildHeight() { return -64; }
		};
	}

	private static Vector3d way(double x, double y) {
		return new Vector3d(x, y, 0).normalize();
	}

	private static double degrees(Vector3dc a, Vector3dc b) {
		return Math.toDegrees(Wall.angle(a, b));
	}

	@Test void aStairOfBlocksFacesTheWayTheSlopeThatItMakesDoes() {
		// One up for one along, falling to the east: the slope is 45°, and the skis ride on the edges of the steps.
		WallSurface.Patch stair = WallSurface.fit(world((x, y) -> y < -x), new Vector3d(0.5, 0.5, 0.5), way(1, 1));
		assertTrue(stair.valid());
		assertEquals(0, degrees(stair.normal(), way(1, 1)), 2, "45°");
		assertEquals(0, stair.distance(new Vector3d(0.5, 0.5, 0.5)), 0.05, "through the edges of the steps");
		// Two up for one along: 63°, steeper than the heightfield goes.
		WallSurface.Patch steep = WallSurface.fit(world((x, y) -> y < -2 * x), new Vector3d(0.5, 0.5, 0.5), way(2, 1));
		assertTrue(steep.valid());
		// The point is not where the steps repeat about, and so it is a few degrees off.
		assertEquals(0, degrees(steep.normal(), way(2, 1)), 5, "63°");
		assertTrue(steep.near() <= Wall.SUPPORT);
	}

	@Test void aWallFacesOutOfItsSideAndAnOverhangDownward() {
		WallSurface.Patch wall = WallSurface.fit(world((x, y) -> x < 0), new Vector3d(0, 10, 0.5), way(1, 0.3));
		assertTrue(wall.valid());
		assertEquals(0, degrees(wall.normal(), way(1, 0)), 1, "straight up");
		assertEquals(0, wall.distance(new Vector3d(0, 10, 0.5)), 1.0E-6);
		// Leaning out over the skier by 45°: the ground faces down as much as it faces out.
		WallSurface.Patch over = WallSurface.fit(world((x, y) -> x + y >= 0), new Vector3d(-0.5, -0.5, 0.5), way(-1, -1));
		assertTrue(over.valid());
		assertEquals(0, degrees(over.normal(), way(-1, -1)), 2, "over");
		assertTrue(over.normal().y() < 0);
	}

	@Test void aQuarterPipeTurnsSmoothlyAllTheWayUp() {
		// The inside of a circle of eight blocks, from flat at the foot to straight up at the lip: which is rounded
		// off by the deck at the top of it, as what is felt of the ground is, and so is left out.
		double radius = 8;
		BlockGetter pipe = world((x, y) -> {
			double cx = x + 0.5, cy = y + 0.5;
			return cy < 0 || cy < radius && cx > 0 && cx * cx + (cy - radius) * (cy - radius) > radius * radius;
		});
		Vector3d before = null;
		for (double turned = 0; turned <= 77.5; turned += 2.5) {
			double at = Math.toRadians(turned);
			Vector3d on = new Vector3d(radius * Math.sin(at), radius - radius * Math.cos(at), 0.5), facing = way(-Math.sin(at), Math.cos(at));
			WallSurface.Patch patch = WallSurface.fit(pipe, on, before == null ? facing : before);
			assertTrue(patch.valid(), "valid at " + turned);
			assertTrue(patch.near() <= Wall.SUPPORT, "held up at " + turned);
			// As near as blocks a block high and wide come to a circle.
			assertEquals(0, degrees(patch.normal(), facing), 12, "facing at " + turned);
			if (before != null) {
				assertTrue(degrees(patch.normal(), before) < 10, "a kink at " + turned);
			}
			before = new Vector3d(patch.normal());
		}
		assertTrue(before.y < Math.cos(Math.toRadians(75)), "up at the lip: " + before);
	}

	/** A quarter pipe of so many blocks' radius, rising to the east of x = 0, straight up for three blocks more above that. */
	private static BlockGetter pipe(double radius) {
		return world((x, y) -> {
			double cx = x + 0.5, cy = y + 0.5;
			return cy < 0 || cx > 0 && (cy < radius && cx * cx + (cy - radius) * (cy - radius) > radius * radius || cx > radius && cy < radius + 3);
		});
	}

	@Test void aSkierGoesUpAQuarterPipeToStraightUpAndFliesOffItWithTheSpeedForIt() {
		BlockGetter pipe = pipe(8);
		Vector3d at = new Vector3d(-3, 0, 0.5), normal = new Vector3d(0, 1, 0), v = new Vector3d(1.2, 0, 0);
		double steepest = 0;
		int ticks = 0;
		boolean off = false;
		for (; ticks < 200 && !off; ticks++) {
			off = Wall.glide(pipe, at, normal, v) < 0;
			steepest = Math.max(steepest, Math.toDegrees(Math.acos(Math.min(1, normal.y))));
		}
		assertTrue(off, "still on it after " + ticks);
		assertTrue(steepest > 80, "steepest " + steepest);
		assertTrue(v.y > 0.3 && Math.abs(v.x) < 0.25, "straight up: " + v);
		// What the blocks are of a circle costs a little, and that is all.
		double given = 0.5 * 1.2 * 1.2, kept = 0.5 * v.lengthSquared() + Forces.SLIDE * at.y;
		assertTrue(kept > 0.85 * given && kept < 1.01 * given, "kept " + kept / given);
	}

	@Test void aCornerIsNoTransition() {
		// Flat to straight up at once: the surface found at the foot of it is too much of a turn from the floor to be ridden on to.
		BlockGetter corner = world((x, y) -> y < 0 || x >= 0);
		WallSurface.Patch patch = WallSurface.fit(corner, new Vector3d(0, 0.3, 0.5), way(-1, 0.5));
		assertTrue(Wall.angle(new Vector3d(0, 1, 0), patch.normal()) > Wall.KINK + Math.toRadians(5), "turned " + degrees(new Vector3d(0, 1, 0), patch.normal()));
		// A slope of ten degrees into it is no better.
		WallSurface.Patch tilted = WallSurface.fit(world((x, y) -> y < 0.18 * x || x >= 0), new Vector3d(0, 0.3, 0.5), way(-1, 0.5));
		assertTrue(Wall.angle(new Vector3d(-Math.sin(0.17), Math.cos(0.17), 0), tilted.normal()) > Wall.KINK, "turned " + degrees(new Vector3d(-Math.sin(0.17), Math.cos(0.17), 0), tilted.normal()));
	}

	@Test void pastTheLipThereIsNothingUnderTheSkis() {
		// Going straight up a wall to the top of it, and on: the lip is rounded off, but not so far that it is ridden over.
		BlockGetter wall = world((x, y) -> x < 0 && y < 0);
		Vector3d facing = way(1, 0);
		double left = Double.NaN;
		for (double up = -1.5; up <= 1.5; up += 0.05) {
			Vector3d at = new Vector3d(0, up, 0.5);
			WallSurface.Patch patch = WallSurface.fit(wall, at, facing);
			if (!patch.valid() || patch.near() > Wall.SUPPORT || patch.distance(at) > Physics.LEGS) {
				left = up;
				break;
			}
			if (up < -1) {
				assertEquals(0, degrees(patch.normal(), facing), 10, "on the wall");
			}
			facing = new Vector3d(patch.normal());
		}
		assertTrue(left > -0.5 && left < 1, "left at " + left);
	}

	@Test void aCurveCostsNothingAndACornerCostsAsMuchAsItIsSharper() {
		// A bend of a tenth of a radian, gone round over half a block: well within one of a block's radius.
		Vector3d smooth = new Vector3d(1, 0, 0);
		Vector3d slope = new Vector3d(-Math.sin(0.1), Math.cos(0.1), 0);
		Wall.follow(smooth, slope, 0.5);
		assertEquals(1, smooth.length(), 1.0E-9);
		assertEquals(0, smooth.dot(slope), 1.0E-9);
		// Sixty degrees at once is a corner: more is lost than for a curve, and less than for a wall run into flat.
		Vector3d sharp = new Vector3d(1, 0, 0);
		Vector3d corner = new Vector3d(-Math.sin(Math.PI / 3), Math.cos(Math.PI / 3), 0);
		Wall.follow(sharp, corner, 0.2);
		assertEquals(0, sharp.dot(corner), 1.0E-9);
		assertTrue(sharp.length() < 0.8 && sharp.length() > Math.cos(Math.PI / 3), "kept " + sharp.length());
		// Going away from the surface it is not touched.
		Vector3d away = new Vector3d(0, 1, 0);
		Wall.follow(away, slope, 0.5);
		assertEquals(new Vector3d(0, 1, 0), away);
	}

	@Test void theSkisLieAlongTheWall() {
		Vector3d forward = new Vector3d(0, 0.2, 1);
		Wall.along(forward, way(1, 0), new Vector3d());
		assertEquals(1, forward.length(), 1.0E-9);
		assertEquals(0, forward.x, 1.0E-9);
		// Pointing straight into it, they go the way the skier does.
		Vector3d into = new Vector3d(-1, 0, 0);
		Wall.along(into, way(1, 0), new Vector3d(0, 1, 0));
		assertEquals(new Vector3d(0, 1, 0), into);
	}
}
