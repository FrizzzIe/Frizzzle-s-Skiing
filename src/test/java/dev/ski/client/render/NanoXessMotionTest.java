package dev.ski.client.render;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import dev.nano.xess.EntityVelocityTracker;
import dev.nano.xess.EntityVelocityTracker.Part;
import dev.ski.client.config.ClientConfig;
import net.minecraft.world.entity.Entity;

class NanoXessMotionTest {
	private record Vertex(Vector3f position, Part part) {}
	private boolean savedXessMotion;

	@BeforeEach
	void enableAndReset() {
		savedXessMotion = ClientConfig.xessMotion;
		ClientConfig.xessMotion = true;
		NanoXessMotion.resetForTest();
		EntityVelocityTracker.reset();
	}

	@AfterEach
	void restore() {
		ClientConfig.xessMotion = savedXessMotion;
		NanoXessMotion.resetForTest();
		EntityVelocityTracker.reset();
	}

	private static VertexConsumer into(List<Vertex> vertices, boolean fail) {
		return (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
				new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
					if (method.getName().equals("addVertex")) {
						if (fail) throw new IllegalArgumentException("vertex failure");
						vertices.add(new Vertex(new Vector3f((float) args[0], (float) args[1], (float) args[2]), EntityVelocityTracker.current()));
					}
					return method.getReturnType() == VertexConsumer.class ? proxy : null;
				});
	}

	private static List<Vertex> draw(int piece, float phase, boolean custom) {
		PoseStack pose = new PoseStack();
		pose.translate(phase * 0.2, -1.6 + phase * 0.1, -0.5);
		pose.mulPose(Axis.YP.rotation(phase * 0.4F));
		pose.scale(-0.9375F, -0.9375F, 0.9375F);
		List<Vertex> vertices = new ArrayList<>();
		VertexConsumer consumer = into(vertices, false);
		if (piece == 2) {
			GearModel.renderBoard(pose, consumer, 0, new Vector3f(-2, 23 + phase, 1), new Vector3f(2, 24 + phase, -1), phase * 0.3F, custom);
		} else {
			float side = piece == 0 ? 1 : -1;
			GearModel.render(pose, consumer, 0, side * RiderPose.HIP_X, 12 + phase, 0,
					phase * 0.15F, 0, side * phase * 0.05F, side * phase * 0.2F, phase * 0.3F, custom);
		}
		assertNull(EntityVelocityTracker.current(), "gear must restore its parent's vertex tag");
		return vertices;
	}

	@Test
	void everyDeckAndBindingVertexUsesItsOwnStableTransformAcrossFrames() {
		EntityVelocityTracker.tracking = true;
		List<Object> identities = new ArrayList<>();
		for (boolean custom : new boolean[] {false, true}) {
			for (int piece = 0; piece < 3; piece++) {
				List<Vertex> previous = draw(piece, -0.4F, custom), current = draw(piece, 0.7F, custom);
				assertEquals(previous.size(), current.size());
				assertTrue(current.size() > 100, "exercise the production deck and detailed bindings");
				Part prev = previous.getFirst().part(), curr = current.getFirst().part();
				assertNotNull(prev, "custom meshes must participate in part tracking");
				assertSame(prev.key(), curr.key(), "a piece needs the same history key in the next frame");
				if (!custom) identities.add(curr.key());
				else assertSame(identities.get(piece), curr.key(), "texture changes must preserve motion history");
				Matrix4f toPrevious = new Matrix4f(prev.transform()).mul(new Matrix4f(curr.transform()).invert());
				for (int i = 0; i < current.size(); i++) {
					assertSame(prev, previous.get(i).part(), "the bindings must keep the deck's motion tag");
					assertSame(curr, current.get(i).part());
					Vector3f reprojected = toPrevious.transformPosition(new Vector3f(current.get(i).position()));
					assertEquals(0, reprojected.distance(previous.get(i).position()), 2E-5F);
				}
			}
		}
		assertNotSame(identities.get(0), identities.get(1), "left and right reuse DeckMesh.SKI but must never share its history");
		assertNotSame(identities.get(0), identities.get(2));
		assertNotSame(identities.get(1), identities.get(2));
	}

	@Test
	void standaloneFirstPersonStartsAndRestoresAnEntityContextWithSceneRelativePose() {
		boolean motion = NanoXessMotion.beginFirstPerson(null, 0.75F);
		try {
			assertTrue(motion);
			assertEquals(1, EntityVelocityTracker.entityBegins);
			assertTrue(Double.isNaN(EntityVelocityTracker.entityX));
			assertTrue(Double.isNaN(EntityVelocityTracker.entityY));
			assertTrue(Double.isNaN(EntityVelocityTracker.entityZ));
			assertEquals(0.75F, EntityVelocityTracker.partialTick);
			assertNull(EntityVelocityTracker.entityBase, "do not remove the already scene-relative gear transform");
			assertNotNull(draw(0, 0, false).getFirst().part());
		} finally {
			NanoXessMotion.endFirstPerson(motion);
		}
		assertFalse(EntityVelocityTracker.tracking);
		assertEquals(1, EntityVelocityTracker.entityEnds);
	}

	@Test
	void vertexFailureRestoresMotionAndPose() {
		EntityVelocityTracker.tracking = true;
		PoseStack pose = new PoseStack();
		Matrix4f original = new Matrix4f(pose.last().pose());
		assertThrows(IllegalArgumentException.class, () -> GearModel.render(pose, into(new ArrayList<>(), true), 0,
				RiderPose.HIP_X, 12, 0, 0, 0, 0, 0.1F, 0.2F));
		assertTrue(original.equals(pose.last().pose(), 1E-6F));
		assertNull(EntityVelocityTracker.current());
	}

	@Test
	void inactiveTrackingLeavesAllVerticesUntagged() {
		assertTrue(draw(0, 0, false).stream().allMatch(v -> v.part() == null));
		assertTrue(EntityVelocityTracker.parts.isEmpty());
	}

	@Test
	void nanoXessIsAnOptionalRuntimeDependency() {
		ClassLoader withoutNano = new ClassLoader(getClass().getClassLoader()) {
			@Override
			protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
				if (name.startsWith("dev.nano.xess.")) throw new ClassNotFoundException(name);
				return super.loadClass(name, resolve);
			}
		};
		assertNull(NanoXessMotion.link(withoutNano));
	}

	@Test
	void disabledExperimentalOptionSkipsMotionTracking() {
		ClientConfig.xessMotion = false;
		EntityVelocityTracker.tracking = true;
		assertFalse(NanoXessMotion.beginFirstPerson(null, 0.5F));
		assertTrue(draw(0, 0, false).stream().allMatch(v -> v.part() == null));
		assertEquals(0, EntityVelocityTracker.entityBegins);
		assertTrue(EntityVelocityTracker.parts.isEmpty());
	}

	private static boolean alwaysTracking() { return true; }
	private static void failingBeginPart(Object key, Matrix4fc matrix) { throw new RuntimeException("simulated Nano XeSS incompatibility"); }
	private static void noop() {}
	private static void failingBeginEntity(Entity entity, double x, double y, double z, float pt, Matrix4fc base) {
		throw new NoSuchMethodError("simulated ABI mismatch");
	}

	@Test
	void runtimeFailureDisablesLinkWithoutCrashingRenderLoop() throws Throwable {
		MethodHandles.Lookup lookup = MethodHandles.lookup();
		NanoXessMotion.Link broken = new NanoXessMotion.Link(
				lookup.findStatic(NanoXessMotionTest.class, "alwaysTracking", MethodType.methodType(boolean.class)),
				lookup.findStatic(NanoXessMotionTest.class, "failingBeginPart", MethodType.methodType(void.class, Object.class, Matrix4fc.class)),
				lookup.findStatic(NanoXessMotionTest.class, "noop", MethodType.methodType(void.class)),
				lookup.findStatic(NanoXessMotionTest.class, "failingBeginEntity", MethodType.methodType(void.class, Entity.class,
						double.class, double.class, double.class, float.class, Matrix4fc.class)),
				lookup.findStatic(NanoXessMotionTest.class, "noop", MethodType.methodType(void.class)));
		NanoXessMotion.overrideForTest(broken);
		assertTrue(NanoXessMotion.available());
		assertFalse(NanoXessMotion.begin("key", new PoseStack()));
		assertFalse(NanoXessMotion.available(), "failing bridge must disable itself permanently for the session");
		assertDoesNotThrow(() -> NanoXessMotion.end(true));
		assertFalse(NanoXessMotion.beginFirstPerson(null, 0.5F));
		assertDoesNotThrow(() -> NanoXessMotion.endFirstPerson(true));
	}
}
