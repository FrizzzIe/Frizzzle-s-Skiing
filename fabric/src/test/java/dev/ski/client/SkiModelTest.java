package dev.ski.client;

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

class SkiModelTest {
	private static List<Vector3f> draw(PoseStack pose, float hipX, float yaw, float pitch) {
		List<Vector3f> vertices = new ArrayList<>();
		VertexConsumer consumer = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
				new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
					if (method.getName().equals("addVertex")) {
						vertices.add(new Vector3f((float) args[0], (float) args[1], (float) args[2]));
					}
					return method.getReturnType() == VertexConsumer.class ? proxy : null;
				});
		SkiModel.render(pose, consumer, 0, hipX, 12, 0, 0, 0, 0, yaw, pitch);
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
				List<Vector3f> right = draw(pose, SkiPose.HIP_X, 0, pitch);
				assertTrue(original.equals(pose.last().pose(), 1.0E-6F));
				List<Vector3f> left = draw(pose, -SkiPose.HIP_X, 0, pitch);
				assertTrue(original.equals(pose.last().pose(), 1.0E-6F));
				assertEquals(72, right.size());
				assertEquals(72, left.size());
				for (int i = 0; i < right.size(); i++) {
					Vector3f r = inverse.transformPosition(new Vector3f(right.get(i)));
					Vector3f l = inverse.transformPosition(new Vector3f(left.get(i)));
					assertEquals(-2 * SkiPose.HIP_X / 16, l.x - r.x, 1.0E-5F);
					assertEquals(r.y, l.y, 1.0E-5F);
					assertEquals(r.z, l.z, 1.0E-5F);
				}
				List<Vector3f> local = right.stream().map(v -> inverse.transformPosition(new Vector3f(v))
						.sub(SkiPose.HIP_X / 16, 24F / 16, 0).rotateX(-pitch)).toList();
				double tail = local.stream().mapToDouble(v -> v.z).max().orElseThrow();
				double front = -local.stream().mapToDouble(v -> v.z).min().orElseThrow();
				assertEquals(13F / 16, tail, 1.0E-5F);
				assertTrue(front > 13F / 16);
				assertTrue(tail >= 0.75 * front, "the binding leaves a substantial tail behind the foot");
			}
		}
	}

	@Test
	void eachSkiTurnsAboutItsOwnFootWithoutMovingTheOtherSki() {
		PoseStack pose = new PoseStack();
		List<Vector3f> straight = draw(pose, SkiPose.HIP_X, 0, 0);
		List<Vector3f> turned = draw(pose, SkiPose.HIP_X, -0.2F, 0.3F);
		Vector3f foot = new Vector3f(SkiPose.HIP_X / 16, 24F / 16, 0);
		for (int i = 0; i < straight.size(); i++) {
			Vector3f expected = new Vector3f(straight.get(i)).sub(foot).rotateX(0.3F).rotateY(-0.2F).add(foot);
			assertEquals(0, expected.distance(turned.get(i)), 1.0E-5F);
		}
		assertTrue(new Matrix4f().equals(pose.last().pose(), 1.0E-6F));
	}
}
