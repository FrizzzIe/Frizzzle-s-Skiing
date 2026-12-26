package dev.ski.compat.microvoxel;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import dev.ski.Ski;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.jetbrains.annotations.Nullable;

/**
 * Optional bridge to Microvoxel's {@code dev.microvoxel.api.MicrovoxelTerrain} API for carrier block queries,
 * such as detecting snow-covered octant carriers across both Microvoxel and third-party namespaces (e.g. Alpine).
 *
 * <p>Falls back cleanly on older Microvoxel builds that do not yet expose {@code isSnowCovered} / {@code isCarrier}
 * on {@code MicrovoxelTerrain}.
 */
public final class MicrovoxelBridge {
	private static final String SNOW_PROPERTY = "snow";
	private static final String LEGACY_NAMESPACE = "microvoxel";
	private static final String CARRIER_DOT_SUFFIX = ".TerrainCarrierBlock";
	private static final String CARRIER_INNER_SUFFIX = "$TerrainCarrierBlock";

	private static volatile boolean looked;
	@Nullable private static MethodHandle isSnowCoveredHandle;
	@Nullable private static MethodHandle isCarrierHandle;

	private MicrovoxelBridge() {
	}

	/** Whether {@code state} is a Microvoxel carrier block with a snow sheet lying on its octant quarters. */
	public static boolean isSnowCovered(BlockState state) {
		if (state == null) return false;
		MethodHandle handle = find() ? isSnowCoveredHandle : null;
		if (handle != null) {
			try {
				return (boolean) handle.invokeExact(state);
			} catch (Throwable failure) {
				Ski.LOGGER.warn("MicrovoxelTerrain.isSnowCovered failed; falling back to carrier inspection", failure);
				isSnowCoveredHandle = null;
			}
		}
		return isSnowCoveredFallback(state);
	}

	/** Whether {@code state} is any Microvoxel terrain carrier block. */
	public static boolean isCarrier(BlockState state) {
		if (state == null) return false;
		MethodHandle handle = find() ? isCarrierHandle : null;
		if (handle != null) {
			try {
				return (boolean) handle.invokeExact(state);
			} catch (Throwable failure) {
				Ski.LOGGER.warn("MicrovoxelTerrain.isCarrier failed; falling back to carrier inspection", failure);
				isCarrierHandle = null;
			}
		}
		return isCarrierFallback(state);
	}

	/** Fallback for older Microvoxel builds without {@code MicrovoxelTerrain.isSnowCovered}. */
	static boolean isSnowCoveredFallback(BlockState state) {
		return isCarrierFallback(state)
				&& state.getBlock().getStateDefinition().getProperty(SNOW_PROPERTY) instanceof BooleanProperty lying
				&& state.getValue(lying);
	}

	static boolean isCarrierFallback(BlockState state) {
		Block block = state.getBlock();
		for (Class<?> c = block.getClass(); c != null && c != Block.class && c != Object.class; c = c.getSuperclass()) {
			String name = c.getName();
			if (name.endsWith(CARRIER_DOT_SUFFIX) || name.endsWith(CARRIER_INNER_SUFFIX)) {
				return true;
			}
		}
		var holder = block.builtInRegistryHolder();
		return holder.isBound() && holder.key().location().getNamespace().equals(LEGACY_NAMESPACE);
	}

	/** Resolves {@code isSnowCovered(BlockState)} against a {@code MicrovoxelTerrain}-shaped instance. */
	@Nullable
	static MethodHandle resolveSnowCovered(Class<?> terrainType, Object terrainInstance) throws ReflectiveOperationException {
		MethodType sig = MethodType.methodType(boolean.class, BlockState.class);
		return MethodHandles.publicLookup().findVirtual(terrainType, "isSnowCovered", sig).bindTo(terrainInstance).asType(sig);
	}

	/** Resolves {@code isCarrier(BlockState)} against a {@code MicrovoxelTerrain}-shaped instance. */
	@Nullable
	static MethodHandle resolveCarrier(Class<?> terrainType, Object terrainInstance) throws ReflectiveOperationException {
		MethodType sig = MethodType.methodType(boolean.class, BlockState.class);
		return MethodHandles.publicLookup().findVirtual(terrainType, "isCarrier", sig).bindTo(terrainInstance).asType(sig);
	}

	private static boolean find() {
		if (looked) return isSnowCoveredHandle != null || isCarrierHandle != null;
		synchronized (MicrovoxelBridge.class) {
			if (!looked) {
				try {
					Class<?> api = Class.forName("dev.microvoxel.api.MicrovoxelApi");
					Object terrain = api.getMethod("terrain").invoke(null);
					if (terrain != null) {
						Class<?> type = Class.forName("dev.microvoxel.api.MicrovoxelTerrain");
						try {
							isSnowCoveredHandle = resolveSnowCovered(type, terrain);
						} catch (NoSuchMethodException older) {
							isSnowCoveredHandle = null;
						}
						try {
							isCarrierHandle = resolveCarrier(type, terrain);
						} catch (NoSuchMethodException older) {
							isCarrierHandle = null;
						}
					}
				} catch (ClassNotFoundException absent) {
					isSnowCoveredHandle = null;
					isCarrierHandle = null;
				} catch (Throwable failure) {
					isSnowCoveredHandle = null;
					isCarrierHandle = null;
					Ski.LOGGER.info("MicrovoxelTerrain carrier API unavailable; using fallback: {}", failure.toString());
				}
				looked = true;
			}
		}
		return isSnowCoveredHandle != null || isCarrierHandle != null;
	}
}
