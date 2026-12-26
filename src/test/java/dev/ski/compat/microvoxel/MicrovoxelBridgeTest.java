package dev.ski.compat.microvoxel;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.invoke.MethodHandle;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class MicrovoxelBridgeTest {
	private static final BooleanProperty SNOW = BooleanProperty.create("snow");

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** Mirrors Microvoxel's TerrainCarrierBlock class name without depending on the microvoxel namespace. */
	public static class TerrainCarrierBlock extends Block {
		public TerrainCarrierBlock() {
			super(BlockBehaviour.Properties.of());
			registerDefaultState(stateDefinition.any().setValue(SNOW, false));
		}

		@Override
		protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
			builder.add(SNOW);
		}
	}

	/** Mirrors an external mod (e.g. Frizzzle's Dream alpine:terrain_*) subclassing TerrainCarrierBlock. */
	public static final class AlpineCarrierSubclass extends TerrainCarrierBlock {}

	/** Unrelated block that happens to carry a boolean "snow" property. */
	public static final class OrdinarySnowPropBlock extends Block {
		public OrdinarySnowPropBlock() {
			super(BlockBehaviour.Properties.of());
			registerDefaultState(stateDefinition.any().setValue(SNOW, true));
		}

		@Override
		protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
			builder.add(SNOW);
		}
	}

	public interface MockMicrovoxelTerrain {
		boolean isCarrier(BlockState state);
		boolean isSnowCovered(BlockState state);
	}

	@Test
	void fallbackRecognizesTerrainCarrierAndSubclassesRegardlessOfNamespace() {
		TerrainCarrierBlock carrier = new TerrainCarrierBlock();
		AlpineCarrierSubclass alpineCarrier = new AlpineCarrierSubclass();
		OrdinarySnowPropBlock unrelated = new OrdinarySnowPropBlock();

		assertTrue(MicrovoxelBridge.isCarrierFallback(carrier.defaultBlockState()));
		assertFalse(MicrovoxelBridge.isSnowCoveredFallback(carrier.defaultBlockState().setValue(SNOW, false)));
		assertTrue(MicrovoxelBridge.isSnowCoveredFallback(carrier.defaultBlockState().setValue(SNOW, true)));

		assertTrue(MicrovoxelBridge.isCarrierFallback(alpineCarrier.defaultBlockState()));
		assertTrue(MicrovoxelBridge.isSnowCoveredFallback(alpineCarrier.defaultBlockState().setValue(SNOW, true)));
		assertFalse(MicrovoxelBridge.isSnowCoveredFallback(alpineCarrier.defaultBlockState().setValue(SNOW, false)));

		assertFalse(MicrovoxelBridge.isCarrierFallback(unrelated.defaultBlockState()));
		assertFalse(MicrovoxelBridge.isSnowCoveredFallback(unrelated.defaultBlockState()));
		assertFalse(MicrovoxelBridge.isSnowCoveredFallback(Blocks.SNOW_BLOCK.defaultBlockState()));
	}

	@Test
	void methodHandlesResolveMicrovoxelTerrainApiContract() throws Throwable {
		TerrainCarrierBlock carrier = new TerrainCarrierBlock();
		BlockState snowOn = carrier.defaultBlockState().setValue(SNOW, true);
		BlockState snowOff = carrier.defaultBlockState().setValue(SNOW, false);
		MockMicrovoxelTerrain api = new MockMicrovoxelTerrain() {
			@Override public boolean isCarrier(BlockState state) { return state.getBlock() instanceof TerrainCarrierBlock; }
			@Override public boolean isSnowCovered(BlockState state) { return isCarrier(state) && state.getValue(SNOW); }
		};
		MethodHandle isCarrier = MicrovoxelBridge.resolveCarrier(MockMicrovoxelTerrain.class, api);
		MethodHandle isSnowCovered = MicrovoxelBridge.resolveSnowCovered(MockMicrovoxelTerrain.class, api);
		assertTrue((boolean) isCarrier.invokeExact(snowOn));
		assertTrue((boolean) isCarrier.invokeExact(snowOff));
		assertFalse((boolean) isCarrier.invokeExact(Blocks.STONE.defaultBlockState()));
		assertTrue((boolean) isSnowCovered.invokeExact(snowOn));
		assertFalse((boolean) isSnowCovered.invokeExact(snowOff));
	}
}
