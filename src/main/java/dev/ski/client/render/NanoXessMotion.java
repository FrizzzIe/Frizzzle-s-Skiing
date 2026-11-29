package dev.ski.client.render;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import org.joml.Matrix4fc;

import com.mojang.blaze3d.vertex.PoseStack;

import dev.ski.Ski;
import net.minecraft.world.entity.Entity;

/** Optional Nano XeSS tracking for gear drawn without vanilla ModelPart cuboids. */
final class NanoXessMotion {
	private static final Link LINK = link(NanoXessMotion.class.getClassLoader());

	private NanoXessMotion() {}

	static Link link(ClassLoader loader) {
		try {
			Class<?> tracker = Class.forName("dev.nano.xess.EntityVelocityTracker", false, loader);
			MethodHandles.Lookup lookup = MethodHandles.publicLookup();
			return new Link(
					lookup.findStatic(tracker, "isTrackingParts", MethodType.methodType(boolean.class)),
					lookup.findStatic(tracker, "beginPartRender", MethodType.methodType(void.class, Object.class, Matrix4fc.class)),
					lookup.findStatic(tracker, "endPartRender", MethodType.methodType(void.class)),
					lookup.findStatic(tracker, "beginEntityRender", MethodType.methodType(void.class, Entity.class,
							double.class, double.class, double.class, float.class, Matrix4fc.class)),
					lookup.findStatic(tracker, "endEntityRender", MethodType.methodType(void.class)));
		} catch (ClassNotFoundException missing) {
			return null;
		} catch (ReflectiveOperationException | LinkageError incompatible) {
			Ski.LOGGER.warn("Nano XeSS gear motion tracking is unavailable", incompatible);
			return null;
		}
	}

	/** The key is stable per gear piece, rather than the shared deck mesh or its temporary pose. */
	static boolean begin(Object key, PoseStack pose) {
		if (LINK == null) return false;
		try {
			if (!(boolean) LINK.tracking.invokeExact()) return false;
			LINK.beginPart.invokeExact(key, (Matrix4fc) pose.last().pose());
			return true;
		} catch (Throwable failure) {
			throw new IllegalStateException("Could not track ski gear motion", failure);
		}
	}

	static void end(boolean began) {
		if (!began) return;
		try {
			LINK.endPart.invokeExact();
		} catch (Throwable failure) {
			throw new IllegalStateException("Could not restore ski gear motion context", failure);
		}
	}

	/** The standalone first-person pass runs outside EntityRenderDispatcher; its pose is already scene-relative. */
	static boolean beginFirstPerson(Entity player, float partialTick) {
		if (LINK == null) return false;
		try {
			LINK.beginEntity.invokeExact(player, Double.NaN, Double.NaN, Double.NaN, partialTick, (Matrix4fc) null);
			return true;
		} catch (Throwable failure) {
			throw new IllegalStateException("Could not track first-person ski gear", failure);
		}
	}

	static void endFirstPerson(boolean began) {
		if (!began) return;
		try {
			LINK.endEntity.invokeExact();
		} catch (Throwable failure) {
			throw new IllegalStateException("Could not restore first-person ski motion context", failure);
		}
	}

	record Link(MethodHandle tracking, MethodHandle beginPart, MethodHandle endPart, MethodHandle beginEntity, MethodHandle endEntity) {}
}
