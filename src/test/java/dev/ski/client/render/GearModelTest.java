package dev.ski.client.render;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

class GearModelTest {
	/** Something to draw with that keeps where each corner was put. */
	private static VertexConsumer into(List<Vector3f> vertices) {
		return (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
				new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
					if (method.getName().equals("addVertex")) {
						vertices.add(new Vector3f((float) args[0], (float) args[1], (float) args[2]));
					}
					return method.getReturnType() == VertexConsumer.class ? proxy : null;
				});
	}

	private static List<Vector3f> draw(PoseStack pose, float hipX, float yaw, float pitch) {
		List<Vector3f> vertices = new ArrayList<>();
		GearModel.render(pose, into(vertices), 0, hipX, 12, 0, 0, 0, 0, yaw, pitch);
		return vertices;
	}

	private static List<Vector3f> drawBoard(PoseStack pose, float spread, float pitch) {
		List<Vector3f> vertices = new ArrayList<>();
		GearModel.renderBoard(pose, into(vertices), 0, RiderPose.HIP_X, 12, 12, 0, 0, 0, spread, pitch);
		return vertices;
	}

	@Test
	void bothSkisHaveDistinctBindingsAndACompleteTailAfterWorldRotation() {
		for (float heading : new float[] {0, 45, 90, 180, 270}) {
			for (float pitch : new float[] {-0.6F, 0, 0.6F}) {
				PoseStack pose = new PoseStack();
				pose.mulPose(Axis.YP.rotationDegrees(heading));
				pose.scale(-0.9375F, -0.9375F, 0.9375F);
				Matrix4f original = new Matrix4f(pose.last().pose());
				Matrix4f inverse = new Matrix4f(original).invert();
				List<Vector3f> right = draw(pose, RiderPose.HIP_X, 0, pitch);
				assertTrue(original.equals(pose.last().pose(), 1.0E-6F));
				List<Vector3f> left = draw(pose, -RiderPose.HIP_X, 0, pitch);
				assertTrue(original.equals(pose.last().pose(), 1.0E-6F));
				assertTrue(right.size() > 24);
				assertEquals(right.size(), left.size());
				for (int i = 0; i < right.size(); i++) {
					Vector3f r = inverse.transformPosition(new Vector3f(right.get(i)));
					Vector3f l = inverse.transformPosition(new Vector3f(left.get(i)));
					assertEquals(-2 * RiderPose.HIP_X / 16, l.x - r.x, 1.0E-5F);
					assertEquals(r.y, l.y, 1.0E-5F);
					assertEquals(r.z, l.z, 1.0E-5F);
				}
				List<Vector3f> local = right.stream().map(v -> inverse.transformPosition(new Vector3f(v))
						.sub(RiderPose.HIP_X / 16, 24F / 16, 0).rotateX(-pitch)).toList();
				double tail = local.stream().mapToDouble(v -> v.z).max().orElseThrow();
				double front = -local.stream().mapToDouble(v -> v.z).min().orElseThrow();
				assertEquals(15F / 16, tail, 1.0E-5F);
				assertEquals(tail, front, 1.0E-5F, "the binding is centered between equal-length tips");
			}
		}
	}

	@Test
	void eachSkiTurnsAboutItsOwnFootWithoutMovingTheOtherSki() {
		PoseStack pose = new PoseStack();
		List<Vector3f> straight = draw(pose, RiderPose.HIP_X, 0, 0);
		List<Vector3f> turned = draw(pose, RiderPose.HIP_X, -0.2F, 0.3F);
		Vector3f foot = new Vector3f(RiderPose.HIP_X / 16, 24F / 16, 0);
		for (int i = 0; i < straight.size(); i++) {
			Vector3f expected = new Vector3f(straight.get(i)).sub(foot).rotateX(0.3F).rotateY(-0.2F).add(foot);
			assertEquals(0, expected.distance(turned.get(i)), 1.0E-5F);
		}
		assertTrue(new Matrix4f().equals(pose.last().pose(), 1.0E-6F));
	}

	@Test
	void oneBoardLiesUnderBothFeetAcrossTheRiderWithABindingForEach() {
		float spread = 0.25F, wide = -RiderPose.HIP_X + RiderPose.LEG * (float) Math.sin(spread), sole = 12 + RiderPose.LEG * (float) Math.cos(spread);
		PoseStack pose = new PoseStack();
		List<Vector3f> board = drawBoard(pose, spread, 0);
		assertTrue(new Matrix4f().equals(pose.last().pose(), 1.0E-6F));
		// A continuous curved deck and two bindings.
		assertTrue(board.size() > 48);
		double left = board.stream().mapToDouble(v -> v.x).max().orElseThrow(), right = board.stream().mapToDouble(v -> v.x).min().orElseThrow();
		double front = board.stream().mapToDouble(v -> v.z).min().orElseThrow(), back = board.stream().mapToDouble(v -> v.z).max().orElseThrow();
		// It reaches equally far past both feet; the bindings sit across the deck, with a raised heel support.
		assertEquals(left, -right, 1.0E-5);
		assertTrue(left > (wide + 8) / 16 && left < 1);
		assertTrue(back >= 3.2F / 16);
		assertTrue(front <= -3.2F / 16);
		// Its deck has a shallow camber and a thin base, with both ends rising above the soles.
		assertEquals((sole + 0.65F) / 16, board.stream().mapToDouble(v -> v.y).max().orElseThrow(), 1.0E-5);
		assertTrue(board.stream().anyMatch(v -> Math.abs(v.x) > 14F / 16 && v.y < (sole - 0.5F) / 16));
		// The bindings stand on it, over where each foot comes down.
		assertEquals(GearModel.BINDING, wide, 0.2F);
		for (int side = -1; side <= 1; side += 2) {
			int at = side;
			List<Vector3f> base = board.stream().filter(v -> Math.abs(v.y - (sole - 0.15F) / 16) < 1.0E-5 && v.x * at > 0).toList();
			assertTrue(base.size() > 12);
			assertEquals(GearModel.BINDING / 16, base.stream().mapToDouble(v -> v.x * at).average().orElseThrow(), 1.0E-5);
		}
	}

	@Test
	void theNoseOfABoardIsToTheLeftFootAndGoesDownWithItsPitch() {
		PoseStack pose = new PoseStack();
		List<Vector3f> flat = drawBoard(pose, 0.2F, 0), down = drawBoard(pose, 0.2F, 0.3F);
		Vector3f middle = new Vector3f(0, (12 + RiderPose.LEG * (float) Math.cos(0.2F)) / 16, 0);
		for (int i = 0; i < flat.size(); i++) {
			// About the line across it that is between the feet: in the model that is z, y is down, and the left is where x is more than nothing.
			Vector3f expected = new Vector3f(flat.get(i)).sub(middle).rotateZ(0.3F).add(middle);
			assertEquals(0, expected.distance(down.get(i)), 1.0E-5F);
			if (flat.get(i).x > 0.5F) {
				assertTrue(down.get(i).y > flat.get(i).y);
			}
		}
	}
}
