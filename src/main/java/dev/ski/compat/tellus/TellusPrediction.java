package dev.ski.compat.tellus;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import dev.ski.Ski;
import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;
import dev.ski.core.route.Route;
import dev.ski.core.terrain.Surface;
import dev.ski.terrain.Terrain;
import org.jetbrains.annotations.Nullable;

import net.minecraft.world.level.block.state.BlockState;

/** Optional Tellus 0.8.3 bridge. Its public LOD methods share the generator's DEM and water settings. */
public final class TellusPrediction extends Guess {
	private static final String GENERATOR = "com.yucareux.tellus.worldgen.EarthChunkGenerator";
	private final MethodHandle cover, water, material, hasWater, terrainSurface, waterSurface;
	private final double worldScale;
	private final int bottom, top;
	private final AtomicBoolean failed = new AtomicBoolean();

	public static boolean supports(Object generator) {
		return generator.getClass().getName().equals(GENERATOR);
	}

	@Nullable
	public static TellusPrediction of(Object generator, int bottom, int top) {
		try {
			return new TellusPrediction(generator, bottom, top);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
			Ski.LOGGER.warn("Tellus terrain prediction unavailable: incompatible sampling API", failure);
			return null;
		}
	}

	private TellusPrediction(TellusPrediction shared) {
		this.cover = shared.cover;
		this.water = shared.water;
		this.material = shared.material;
		this.hasWater = shared.hasWater;
		this.terrainSurface = shared.terrainSurface;
		this.waterSurface = shared.waterSurface;
		this.worldScale = shared.worldScale;
		this.bottom = shared.bottom;
		this.top = shared.top;
	}

	@Override
	public Guess forTask() {
		return new TellusPrediction(this);
	}

	public TellusPrediction(Object generator, int bottom, int top) throws ReflectiveOperationException {
		this.bottom = bottom;
		this.top = top;
		Class<?> type = generator.getClass();
		Object settings = type.getMethod("settings").invoke(generator);
		worldScale = ((Number) settings.getClass().getMethod("worldScale").invoke(settings)).doubleValue();
		if (!(worldScale > 0) || !Double.isFinite(worldScale)) throw new IllegalArgumentException("Invalid Tellus world scale");
		MethodHandles.Lookup lookup = MethodHandles.lookup();
		Method coverM = type.getMethod("sampleCoverClass", int.class, int.class, double.class);
		Method waterM = type.getMethod("resolveLodWaterColumn", int.class, int.class, int.class, boolean.class, double.class);
		Method materialM = type.getMethod("resolveLodSurfaceBlock", int.class, int.class, int.class, boolean.class);
		cover = lookup.unreflect(coverM).bindTo(generator);
		water = lookup.unreflect(waterM).bindTo(generator);
		material = lookup.unreflect(materialM).bindTo(generator);
		Class<?> column = waterM.getReturnType();
		hasWater = lookup.unreflect(column.getMethod("hasWater"));
		terrainSurface = lookup.unreflect(column.getMethod("terrainSurface"));
		waterSurface = lookup.unreflect(column.getMethod("waterSurface"));
	}

	@Override
	public boolean exact() {
		return true;
	}

	/** Tellus reads elevation and cover tiles by region; keep wide maps to the area they could always reach. */
	@Override
	public int reach() {
		return FAR;
	}

	@Override
	public void map(Ground country) {
		// Every cell gets Tellus's native terrain data, including small gullies missed by a 4-block preview.
		country.guess(this);
	}

	@Override
	public void at(Ground country, int cell, int x, int z) {
		if (failed.get() || country.kind[cell] != Route.UNSEEN) return;
		try {
			// Scale is meters per Minecraft block. Keep Tellus's native DEM resolution for route accuracy.
			int coverClass = (int) cover.invoke(x, z, worldScale);
			Object column = water.invoke(x, z, coverClass, true, worldScale);
			int ground = (int) terrainSurface.invoke(column);
			boolean wet = (boolean) hasWater.invoke(column);
			int high = (wet ? Math.max(ground, (int) waterSurface.invoke(column)) : ground) + 1;
			if (high <= bottom || high > top) return;
			// Tellus's surface is the occupied block's Y; ski stores the top of that block.
			Surface surface = Surface.NONE;
			if (!wet) surface = Terrain.surface((BlockState) material.invoke(x, z, ground, false));
			country.height[cell] = high;
			country.surface[cell] = (byte) surface.ordinal();
			// ESA tree cover and mangroves indicate a forest, without inventing individual trunks.
			country.kind[cell] = wet ? Route.WET : coverClass == 10 || coverClass == 95 ? Route.WOODED : Route.OPEN;
		} catch (Throwable failure) {
			if (failure instanceof Error err && !(err instanceof LinkageError)) throw err;
			if (failed.compareAndSet(false, true)) {
				Ski.LOGGER.warn("Tellus terrain prediction failed; remaining cells will stay unknown", failure);
			}
		}
	}
}
