package dev.ski.compat.microvoxel;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import dev.ski.Ski;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;

/**
 * The deep snow of Microvoxel, where it is there: the snow of its terrain is powder, that skis go down into, but
 * where it is wind slab, that holds them up, or crust over the powder, that holds them up until it breaks, see
 * {@link #kind}. The trench that they leave in it is drawn into the snow by Microvoxel, on each client: nothing of
 * the world is changed for it.
 * See Microvoxel's {@code dev.microvoxel.api.MicrovoxelSnow}, and {@code docs/realistic-snow.md} there.
 *
 * <p>Nothing of Microvoxel is linked: it is looked for once, and without it, or with one that has no deep snow, there
 * is no powder anywhere.
 */
public final class DeepSnow {
	/** Less deep than this, in blocks, a trench is none. */
	public static final double TRENCHED = 0.05;
	/** How deep a trench is drawn into the snow for how deep the skis are in it, and the deepest, in blocks. */
	private static final double DRAWN = 0.9, DRAWN_MOST = 0.5;

	/** What sort of snow there is at a point, as {@link #kind} has it: as Microvoxel's {@code MicrovoxelSnow} numbers them. */
	public static final int NONE = 0, POWDER = 1, WIND = 2, CRUST = 3;

	private static volatile boolean looked;
	private static MethodHandle fresh, trench, kind;

	private DeepSnow() {
	}

	/** How deep the powder is under a point, in blocks, up to one; zero where there is none. */
	public static double fresh(BlockGetter level, double x, double y, double z) {
		MethodHandle handle = find() ? fresh : null;
		if (handle == null) return 0;
		try {
			return (double) handle.invokeExact(level, x, y, z);
		} catch (Throwable failure) {
			lost(failure);
			return 0;
		}
	}

	/**
	 * What sort of snow there is at a point: {@link #POWDER}, {@link #WIND}, which {@link #fresh} is none of, or
	 * {@link #CRUST} over powder that {@link #fresh} is the depth of; {@link #NONE} where there is no snow or no
	 * Microvoxel. With one older than wind slab and crust, all the snow that there is powder of is powder.
	 */
	public static int kind(BlockGetter level, double x, double y, double z) {
		if (!find()) return NONE;
		MethodHandle handle = kind;
		if (handle == null) return fresh(level, x, y, z) > 0 ? POWDER : NONE;
		try {
			return (int) handle.invokeExact(level, x, y, z);
		} catch (Throwable failure) {
			Ski.LOGGER.warn("Microvoxel's sorts of snow failed, and are left alone from now on", failure);
			kind = null;
			return fresh(level, x, y, z) > 0 ? POWDER : NONE;
		}
	}

	/**
	 * Has Microvoxel draw a trench into the snow along a stretch, on this client, as wide and as deep as it is in the
	 * middle; or answers false if it draws none there, as one that has no such trenches does.
	 */
	public static boolean trench(Level level, double fromX, double fromZ, double toX, double toZ, double y, double width, double depth) {
		MethodHandle handle = find() ? trench : null;
		if (handle == null) return false;
		try {
			return (boolean) handle.invokeExact(level, fromX, fromZ, toX, toZ, y, width, depth);
		} catch (Throwable failure) {
			Ski.LOGGER.warn("Microvoxel's trenches failed, and are left alone from now on", failure);
			trench = null;
			return false;
		}
	}

	/**
	 * How deep the trench that Microvoxel draws is, in the middle, for how deep the skis are in it: which is where they
	 * are seen to be, at the bottom of it. Zero for none, or a Microvoxel that draws none.
	 */
	public static double drawn(double dug) {
		return dug > TRENCHED && find() && trench != null ? Math.min(dug * DRAWN, DRAWN_MOST) : 0;
	}

	private static boolean find() {
		if (looked) return fresh != null;
		synchronized (DeepSnow.class) {
			if (!looked) {
				try {
					Class<?> api = Class.forName("dev.microvoxel.api.MicrovoxelApi");
					Object snow = api.getMethod("snow").invoke(null);
					Class<?> type = Class.forName("dev.microvoxel.api.MicrovoxelSnow");
					MethodType reading = MethodType.methodType(double.class, BlockGetter.class, double.class, double.class, double.class);
					fresh = MethodHandles.publicLookup().findVirtual(type, "fresh", reading).bindTo(snow).asType(reading);
					try {
						MethodType drawing = MethodType.methodType(boolean.class, Level.class, double.class, double.class, double.class, double.class, double.class, double.class, double.class);
						trench = MethodHandles.publicLookup().findVirtual(type, "trench", drawing).bindTo(snow).asType(drawing);
					} catch (NoSuchMethodException older) {
						trench = null;
					}
					try {
						MethodType sorting = MethodType.methodType(int.class, BlockGetter.class, double.class, double.class, double.class);
						kind = MethodHandles.publicLookup().findVirtual(type, "kind", sorting).bindTo(snow).asType(sorting);
					} catch (NoSuchMethodException older) {
						kind = null;
					}
					Ski.LOGGER.info("Microvoxel deep snow found");
				} catch (ClassNotFoundException absent) {
					fresh = null;
				} catch (Throwable failure) {
					// An older Microvoxel, without deep snow.
					fresh = null;
					Ski.LOGGER.info("Microvoxel has no deep snow: {}", failure.toString());
				}
				looked = true;
			}
		}
		return fresh != null;
	}

	private static void lost(Throwable failure) {
		Ski.LOGGER.warn("Microvoxel deep snow failed, and is left alone from now on", failure);
		synchronized (DeepSnow.class) {
			fresh = null;
			trench = null;
			kind = null;
			looked = true;
		}
	}
}
