package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

class SkiTrackSurfaceTest {
	private static final int Y = 64;
	private static final BlockPos POS = new BlockPos(-3, Y, -7);
	private static SnowTerrain carrier, legacy;
	private static final BooleanProperty SNOW = BooleanProperty.create("snow");

	@BeforeAll static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		carrier = Registry.register(BuiltInRegistries.BLOCK, ResourceLocation.fromNamespaceAndPath("octant", "ski_test_carrier"), new SnowTerrain(false));
		legacy = Registry.register(BuiltInRegistries.BLOCK, ResourceLocation.fromNamespaceAndPath("octant", "ski_test_legacy"), new SnowTerrain(true));
	}

	/** Like sidecar storage, this can change geometry without changing BlockState. */
	private static final class World implements BlockGetter {
		BlockState state = carrier.defaultBlockState().setValue(SNOW, true);
		VoxelShape visible = Shapes.empty(), terrain = Shapes.empty();
		BlockState cover = Blocks.AIR.defaultBlockState();
		@Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
		@Override public BlockState getBlockState(BlockPos pos) {
			if (pos.equals(POS)) return state;
			return pos.equals(POS.above()) ? cover : Blocks.AIR.defaultBlockState();
		}
		@Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
		@Override public int getHeight() { return 384; }
		@Override public int getMinBuildHeight() { return -64; }
	}

	private static final class SnowTerrain extends Block {
		private final boolean legacy;
		SnowTerrain(boolean legacy) {
			super(BlockBehaviour.Properties.of().dynamicShape());
			this.legacy = legacy;
		}
		@Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(SNOW); }
		@Override protected VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
			return legacy ? ((World) world).terrain : ((World) world).visible;
		}
		@Override protected VoxelShape getOcclusionShape(BlockState state, BlockGetter world, BlockPos pos) { return ((World) world).visible; }
	}

	private static SkiTrackSurface sample(World world) {
		SkiTrackSurface surface = new SkiTrackSurface();
		surface.sample(world, POS.getX(), POS.getZ(), Y + 0.75);
		return surface;
	}

	private static VoxelShape column(int cell, double high) {
		double x = (cell % 4) * 0.25, z = (cell / 4) * 0.25;
		return Shapes.box(x, 0, z, x + 0.25, high, z + 0.25);
	}

	@Test void samplesAllSixteenColumnsWithoutAddingSnowTwice() {
		World world = new World();
		for (int cell = 0; cell < 16; cell++) world.visible = Shapes.or(world.visible, column(cell, (cell % 5) * 0.25 + 0.125));
		SkiTrackSurface surface = sample(world);
		for (int cell = 0; cell < 16; cell++) {
			assertEquals(Y + (cell % 5) * 0.25 + 0.125, surface.heights[cell], 1e-9, "cell " + cell);
			assertEquals(Y, surface.levels[cell]);
		}
	}

	@Test void emptyColumnsHaveNoFloatingSnowAndSupportedFloorSnowIsKept() {
		World world = new World();
		world.visible = Shapes.or(column(0, 0.625), column(5, 0.125));
		SkiTrackSurface surface = sample(world);
		assertEquals(Y + 0.625, surface.heights[0]);
		assertEquals(Y + 0.125, surface.heights[5]);
		for (int cell = 0; cell < 16; cell++) if (cell != 0 && cell != 5) assertTrue(Double.isNaN(surface.heights[cell]));
	}

	@Test void legacyDecorativeSnowUsesItsVisibleTopIncludingEmptyQuarters() {
		World world = new World();
		world.state = legacy.defaultBlockState().setValue(SNOW, true);
		world.terrain = Shapes.box(0, 0, 0, 0.5, 0.5, 1);
		world.visible = Shapes.or(Shapes.box(0, 0, 0, 0.5, 0.625, 1), Shapes.box(0.5, 0, 0, 1, 0.125, 1));
		SkiTrackSurface surface = sample(world);
		for (int cell = 0; cell < 16; cell++) assertEquals(Y + (cell % 4 < 2 ? 0.625 : 0.125), surface.heights[cell]);
	}

	@Test void vanillaSnowLayersAndPowderUseTheirVisibleShapes() {
		World world = new World();
		world.state = Blocks.POWDER_SNOW.defaultBlockState();
		for (double height : sample(world).heights) assertEquals(Y + 1, height);
		for (int layers = 1; layers <= 8; layers++) {
			BlockState snow = Blocks.SNOW.defaultBlockState().setValue(BlockStateProperties.LAYERS, layers);
			assertEquals(layers * 0.125, SkiTrackSurface.shape(snow, world, POS).max(net.minecraft.core.Direction.Axis.Y));
		}
		assertEquals(1, SkiTrackSurface.shape(Blocks.SNOW_BLOCK.defaultBlockState(), world, POS).max(net.minecraft.core.Direction.Axis.Y));
	}

	@Test void nonSnowCoverStopsTracksOnSnowBelow() {
		World world = new World();
		world.visible = Shapes.block();
		world.cover = Blocks.STONE.defaultBlockState();
		for (double height : sample(world).heights) assertTrue(Double.isNaN(height));
	}

	@Test void geometryChangesInvalidateTracksWithTheSameBlockState() {
		World world = new World();
		world.visible = Shapes.or(column(0, 0.625), column(1, 0.875));
		VoxelShape before = SkiTrackSurface.shape(world.state, world, POS);
		assertTrue(SkiTrackSurface.unchanged(world, POS, world.state, before));
		world.visible = Shapes.or(column(1, 0.875), column(0, 0.625));
		assertTrue(SkiTrackSurface.unchanged(world, POS, world.state, before), "equivalent rebuilt shape");
		world.visible = Shapes.or(column(0, 0.375), column(1, 0.875));
		assertFalse(SkiTrackSurface.unchanged(world, POS, world.state, before));
		world.state = Blocks.AIR.defaultBlockState();
		assertFalse(SkiTrackSurface.unchanged(world, POS, carrier.defaultBlockState().setValue(SNOW, true), before));
	}

	@Test void mergesFlatSnowButNeverBridgesStepsOrHoles() {
		World world = new World();
		world.visible = Shapes.box(0, 0, 0, 1, 0.625, 1);
		List<double[]> patches = new ArrayList<>();
		sample(world).patches((x, z, xx, zz, cell) -> patches.add(new double[]{x, z, xx, zz}));
		assertEquals(1, patches.size());
		assertArrayEquals(new double[]{0, 0, 1, 1}, patches.getFirst());
		world.visible = Shapes.or(column(0, 0.625), column(1, 0.875), column(5, 0.875), column(15, 1.125));
		SkiTrackSurface surface = sample(world);
		int[] covered = new int[16];
		surface.patches((x, z, xx, zz, first) -> {
			for (int row = (int) (z * 4); row < (int) (zz * 4); row++) for (int col = (int) (x * 4); col < (int) (xx * 4); col++) {
				int cell = row * 4 + col;
				assertEquals(surface.heights[first], surface.heights[cell]);
				covered[cell]++;
			}
		});
		for (int cell = 0; cell < 16; cell++) assertEquals(Double.isNaN(surface.heights[cell]) ? 0 : 1, covered[cell]);
	}

	@Test void releasedOctantGeometryMatchesAllColumnHeightsAndFloorSupport() throws Exception {
		Assumptions.assumeTrue(Boolean.getBoolean("ski.octant.contract"));
		var withSnow = Class.forName("dev.octant.geometry.QuarterVoxelShapes").getMethod("withSnow", long.class, int.class);
		World world = new World();
		for (int pattern = 0; pattern < 5; pattern++) {
			long mask = 0;
			int support = 0x5555;
			for (int cell = 0; cell < 16; cell++) {
				int height = (cell + pattern) % 5;
				for (int y = 0; y < height; y++) mask |= 1L << (cell % 4 | cell / 4 << 2 | y << 4);
			}
			world.visible = (VoxelShape) withSnow.invoke(null, mask, support);
			SkiTrackSurface surface = sample(world);
			for (int cell = 0; cell < 16; cell++) {
				int height = (cell + pattern) % 5;
				if (height == 0 && (support & 1 << cell) == 0) assertTrue(Double.isNaN(surface.heights[cell]));
				else assertEquals(Y + height * 0.25 + 0.125, surface.heights[cell], 1e-9, "released Octant cell " + cell);
			}
		}
	}
}
