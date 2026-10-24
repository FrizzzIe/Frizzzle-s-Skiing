package dev.ski.rider;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.terrain.Terrain;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SkimTest {
	/** How high a sea stands in its topmost block, and where that block is. */
	private static final double FULL = 8 / 9F;
	private static final int SEA = 62, BED = 59;

	@BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

	/** A sea of the given fluid over a bed of stone, with a shore of stone to the east of x = 8 that is as high as the sea is. */
	private static BlockGetter sea(BlockState fluid) {
		return new BlockGetter() {
			@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
			@Override public BlockState getBlockState(BlockPos pos) {
				if (pos.getY() > SEA) return Blocks.AIR.defaultBlockState();
				return pos.getY() <= BED || pos.getX() >= 8 ? Blocks.STONE.defaultBlockState() : fluid;
			}
			@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
			@Override public int getHeight() { return 384; }
			@Override public int getMinBuildHeight() { return -64; }
		};
	}

	private static AABB standing(double x, double feet, double z) {
		return new AABB(x - 0.3, feet, z - 0.3, x + 0.3, feet + 1.8, z + 0.3);
	}

	@Test void waterAndLavaAreSkiedOnButAreNoPartOfAMap() {
		assertEquals(Terrain.Surface.NONE.ordinal() + 1, Terrain.Surface.LAND);
		assertEquals(5, Terrain.Surface.LAND, "maps that are kept and sent pack the surface with this");
		for (Terrain.Surface surface : Terrain.Surface.values()) {
			assertEquals(surface == Terrain.Surface.WATER || surface == Terrain.Surface.LAVA, surface.fluid());
			assertEquals(surface.fluid(), surface.ordinal() >= Terrain.Surface.LAND);
		}
		assertTrue(Terrain.Surface.WATER.skiable());
		assertTrue(Terrain.Surface.LAVA.skiable());
		assertFalse(Terrain.surface(Blocks.WATER.defaultBlockState()).fluid());
		assertFalse(Terrain.surface(Blocks.LAVA.defaultBlockState()).fluid());
		// Nothing pushes a skier along on it, and it slows them more than any snow does: so they do not get far.
		assertEquals(0, Terrain.Surface.WATER.push);
		assertEquals(0, Terrain.Surface.LAVA.stroke);
		assertTrue(Terrain.Surface.WATER.friction > 10 * Terrain.Surface.SNOW.friction);
		assertTrue(Terrain.Surface.LAVA.friction > Terrain.Surface.WATER.friction);
	}

	@Test void aSkierIsOnWaterOnlyOnTheTopOfIt() {
		BlockGetter water = sea(Blocks.WATER.defaultBlockState()), lava = sea(Blocks.LAVA.defaultBlockState());
		BlockPos top = new BlockPos(0, SEA, 0);
		assertEquals(Terrain.Surface.WATER, Terrain.afloat(water, top, SEA + FULL));
		assertEquals(Terrain.Surface.LAVA, Terrain.afloat(lava, top, SEA + FULL));
		assertEquals(Terrain.Surface.NONE, Terrain.afloat(water, top, SEA + FULL - 0.2), "sunk into it");
		assertEquals(Terrain.Surface.NONE, Terrain.afloat(water, top, SEA + 0.99), "over it");
		assertEquals(Terrain.Surface.NONE, Terrain.afloat(water, top.above(), SEA + 1.0), "in the air");
		assertEquals(Terrain.Surface.NONE, Terrain.afloat(water, new BlockPos(9, SEA, 0), SEA + 1.0), "on the shore");
	}

	@Test void waterHoldsUpWhoIsOverItAndNotWhoIsInIt() {
		BlockPos pos = new BlockPos(0, SEA, 0);
		VoxelShape over = Terrain.filled(Shapes.empty(), FULL, pos, standing(0.5, SEA + FULL, 0.5));
		assertEquals(FULL, over.max(Direction.Axis.Y), 1.0E-9);
		assertEquals(0, over.min(Direction.Axis.X), 1.0E-9);
		assertEquals(1, over.max(Direction.Axis.Z), 1.0E-9);
		assertSame(over, Terrain.filled(Shapes.empty(), FULL, pos, standing(0.5, SEA + 3, 0.5)), "one shape does for every block that is as full");

		assertTrue(Terrain.filled(Shapes.empty(), FULL, pos, standing(0.5, SEA + 0.3, 0.5)).isEmpty(), "who is in it is not thrown out of it");
		// From a block of it that is lower, as water that flows is, a skier comes up on to it as up a step.
		assertFalse(Terrain.filled(Shapes.empty(), FULL, pos, standing(-0.5, SEA + FULL - 0.2, 0.5)).isEmpty());
		// But the side of water that stands a block high is no wall to run into.
		assertTrue(Terrain.filled(Shapes.empty(), 1, pos, standing(-0.5, SEA, 0.5)).isEmpty());
	}

	@Test void whatStandsInWaterStaysInTheWay() {
		BlockPos pos = new BlockPos(0, SEA, 0);
		VoxelShape post = Shapes.box(0.375, 0, 0.375, 0.625, 1.5, 0.625), low = Shapes.box(0, 0, 0, 1, 0.5, 1);
		VoxelShape both = Terrain.filled(post, FULL, pos, standing(0.5, SEA + 2, 0.5));
		assertEquals(1.5, both.max(Direction.Axis.Y), 1.0E-9);
		assertEquals(FULL, both.max(Direction.Axis.Y, 0.1, 0.1), 1.0E-9);
		assertEquals(FULL, Terrain.filled(low, FULL, pos, standing(0.5, SEA + 2, 0.5)).max(Direction.Axis.Y), 1.0E-9, "what is under water is covered by it");
		assertSame(post, Terrain.filled(post, FULL, pos, standing(0.5, SEA + 0.3, 0.5)));
	}

	@Test void theGroundOfASkierWhoIsFastEnoughIsTheTopOfTheWater() {
		BlockGetter water = sea(Blocks.WATER.defaultBlockState());
		Terrain.Fit wet = Terrain.fit(water, 0.5, SEA + FULL, 0.5, true);
		assertTrue(wet.valid());
		assertEquals(SEA + FULL, wet.height(), 1.0E-6);
		assertEquals(0, wet.gradX(), 1.0E-6);
		assertEquals(0, wet.gradZ(), 1.0E-6);

		// To anyone slower there is nothing there, and the ground is the bed of it, if that is near enough to be any.
		Terrain.Fit dry = Terrain.fit(water, 0.5, SEA + FULL, 0.5, false);
		assertFalse(dry.valid() && dry.height() > BED + 1.5);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		assertEquals(SEA + FULL, Terrain.height(water, 0.5, SEA + FULL, 0.5, 0.75, 2.5, pos, true), 1.0E-9);
		assertTrue(Double.isNaN(Terrain.height(water, 0.5, SEA + FULL, 0.5, 0.75, 2.5, pos, false)));
		// Off the water and on to the shore, which is a little higher than it.
		assertEquals(SEA + 1, Terrain.height(water, 8.5, SEA + FULL, 0.5, 0.75, 2.5, pos, true), 1.0E-9);
	}
}
