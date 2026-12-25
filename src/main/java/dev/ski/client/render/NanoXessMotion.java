package dev.ski.client.render;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;

import com.mojang.blaze3d.vertex.PoseStack;

import dev.ski.Ski;
import dev.ski.client.config.ClientConfig;
import net.minecraft.world.entity.Entity;

/** Optional Nano XeSS tracking for gear drawn without vanilla ModelPart cuboids. */
public final class NanoXessMotion {
	private static final Link DEFAULT_LINK = link(NanoXessMotion.class.getClassLoader());
	@Nullable
	private static volatile Link activeLink = DEFAULT_LINK;
	private static volatile boolean failed;

	private NanoXessMotion() {}

	/** Whether a compatible Nano XeSS tracker is present and has not failed at runtime. */
	public static boolean available() {
		return activeLink != null && !failed;
	}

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

	static void overrideForTest(@Nullable Link link) {
		activeLink = link;
		failed = false;
	}

	static void resetForTest() {
		activeLink = DEFAULT_LINK;
		failed = false;
	}

	private static void disableAfterFailure(String action, Throwable failure) {
		if (failure instanceof VirtualMachineError vmError) throw vmError;
		boolean first = !failed;
		failed = true;
		activeLink = null;
		if (first) {
			Ski.LOGGER.warn("Disabling Nano XeSS gear motion tracking after failure while {}", action, failure);
		}
	}

	/** The key is stable per gear piece, rather than the shared deck mesh or its temporary pose. */
	static boolean begin(Object key, PoseStack pose) {
		Link link = activeLink;
		if (link == null || failed || !ClientConfig.xessMotion) return false;
		try {
			if (!(boolean) link.tracking.invokeExact()) return false;
			link.beginPart.invokeExact(key, (Matrix4fc) pose.last().pose());
			return true;
		} catch (Throwable failure) {
			disableAfterFailure("starting part motion tracking", failure);
			return false;
		}
	}

	static void end(boolean began) {
		if (!began) return;
		Link link = activeLink;
		if (link == null) return;
		try {
			link.endPart.invokeExact();
		} catch (Throwable failure) {
			disableAfterFailure("restoring part motion tracking", failure);
		}
	}

	/** The standalone first-person pass runs outside EntityRenderDispatcher; its pose is already scene-relative. */
	static boolean beginFirstPerson(Entity player, float partialTick) {
		Link link = activeLink;
		if (link == null || failed || !ClientConfig.xessMotion) return false;
		try {
			link.beginEntity.invokeExact(player, Double.NaN, Double.NaN, Double.NaN, partialTick, (Matrix4fc) null);
			return true;
		} catch (Throwable failure) {
			disableAfterFailure("starting first-person motion tracking", failure);
			return false;
		}
	}

	static void endFirstPerson(boolean began) {
		if (!began) return;
		Link link = activeLink;
		if (link == null) return;
		try {
			link.endEntity.invokeExact();
		} catch (Throwable failure) {
			disableAfterFailure("restoring first-person motion tracking", failure);
		}
	}

	record Link(MethodHandle tracking, MethodHandle beginPart, MethodHandle endPart, MethodHandle beginEntity, MethodHandle endEntity) {}
}
