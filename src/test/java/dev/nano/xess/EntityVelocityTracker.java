package dev.nano.xess;

import java.util.ArrayList;
import java.util.List;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import net.minecraft.world.entity.Entity;

/** Test-only endpoint for the optional cross-mod calls; no Iris/OpenGL or native bridge is loaded. */
public final class EntityVelocityTracker {
	public record Part(Object key, Matrix4f transform) {}
	public static boolean tracking;
	public static final List<Part> parts = new ArrayList<>();
	public static final List<Part> stack = new ArrayList<>();
	public static int entityBegins, entityEnds;
	public static Matrix4fc entityBase;
	public static double entityX, entityY, entityZ;
	public static float partialTick;
	private static boolean savedTracking;

	public static void reset() {
		tracking = false;
		parts.clear();
		stack.clear();
		entityBegins = entityEnds = 0;
	}

	public static boolean isTrackingParts() { return tracking; }

	public static void beginPartRender(Object key, Matrix4fc transform) {
		Part part = new Part(key, new Matrix4f(transform));
		parts.add(part);
		stack.add(part);
	}

	public static void endPartRender() { stack.removeLast(); }

	public static Part current() { return stack.isEmpty() ? null : stack.getLast(); }

	public static void beginEntityRender(Entity player, double x, double y, double z, float tick, Matrix4fc base) {
		entityBegins++;
		entityX = x;
		entityY = y;
		entityZ = z;
		partialTick = tick;
		entityBase = base;
		savedTracking = tracking;
		tracking = true;
	}

	public static void endEntityRender() {
		entityEnds++;
		tracking = savedTracking;
	}
}
