package dev.ski.client.render;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.ImageIO;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

class BindingModelTest {
	private static final class Vertex {
		final Vector3f position;
		Vector3f normal;
		float u, v;
		Vertex(float x, float y, float z) { position = new Vector3f(x, y, z); }
	}

	private interface Draw { void render(PoseStack pose, VertexConsumer consumer); }

	private static List<Vertex> draw(Draw render) {
		List<Vertex> vertices = new ArrayList<>();
		VertexConsumer consumer = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
				new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
					switch (method.getName()) {
						case "addVertex" -> vertices.add(new Vertex((float) args[0], (float) args[1], (float) args[2]));
						case "setNormal" -> vertices.getLast().normal = new Vector3f((float) args[0], (float) args[1], (float) args[2]);
						case "setUv" -> { vertices.getLast().u = (float) args[0]; vertices.getLast().v = (float) args[1]; }
					}
					return method.getReturnType() == VertexConsumer.class ? proxy : null;
				});
		render.render(new PoseStack(), consumer);
		return vertices;
	}

	private static String key(Vector3f p) {
		return Math.round(p.x * 1_000_000) + "," + Math.round(p.y * 1_000_000) + "," + Math.round(p.z * 1_000_000);
	}

	private static int root(int[] parents, int face) {
		while (parents[face] != face) face = parents[face];
		return face;
	}

	@Test
	void everyBindingPartIsClosedWithOutwardWindingAndFiniteNormals() {
		for (BindingModel binding : List.of(BindingModel.SKI, BindingModel.BOARD)) {
			List<Vertex> vertices = draw((pose, consumer) -> binding.render(pose, consumer, 0));
			int[] parents = new int[vertices.size() / 4];
			for (int i = 0; i < parents.length; i++) parents[i] = i;
			Map<String, List<Integer>> faces = new HashMap<>();
			Map<String, Integer> orientation = new HashMap<>();
			for (int i = 0; i < vertices.size(); i += 4) {
				for (int j = 0; j < 4; j++) {
					Vertex a = vertices.get(i + j), b = vertices.get(i + (j + 1) % 4);
					assertTrue(a.position.isFinite());
					assertTrue(a.normal.isFinite());
					assertEquals(1, a.normal.length(), 1.0E-5F);
					String from = key(a.position), to = key(b.position);
					if (from.equals(to)) continue;
					boolean forward = from.compareTo(to) < 0;
					String edge = forward ? from + ":" + to : to + ":" + from;
					faces.computeIfAbsent(edge, ignored -> new ArrayList<>()).add(i / 4);
					orientation.merge(edge, forward ? 1 : -1, Integer::sum);
				}
			}
			for (var shared : faces.values()) {
				assertEquals(2, shared.size(), "each edge is shared by two faces");
				parents[root(parents, shared.get(0))] = root(parents, shared.get(1));
			}
			assertTrue(orientation.values().stream().allMatch(sum -> sum == 0));
			Map<Integer, Double> volumes = new HashMap<>();
			for (int i = 0; i < vertices.size(); i += 4) {
				Vector3f a = vertices.get(i).position, b = vertices.get(i + 1).position,
						c = vertices.get(i + 2).position, d = vertices.get(i + 3).position;
				double volume = a.dot(new Vector3f(b).cross(c)) / 6.0 + a.dot(new Vector3f(c).cross(d)) / 6.0;
				volumes.merge(root(parents, i / 4), volume, Double::sum);
			}
			assertTrue(volumes.values().stream().allMatch(v -> v > 1.0E-8), "every closed part faces outwards");
		}
	}

	@Test
	void strapsJawsAndHighbackLeaveTheBootCavityOpen() {
		for (BindingModel binding : List.of(BindingModel.SKI, BindingModel.BOARD)) {
			List<Vertex> vertices = draw((pose, consumer) -> binding.render(pose, consumer, 0));
			for (int i = 0; i < vertices.size(); i += 4) {
				for (float u : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
					for (float v : new float[] {0, 0.25F, 0.5F, 0.75F, 1}) {
						Vector3f front = new Vector3f(vertices.get(i).position).lerp(vertices.get(i + 1).position, u);
						Vector3f back = new Vector3f(vertices.get(i + 3).position).lerp(vertices.get(i + 2).position, u);
						Vector3f p = front.lerp(back, v).mul(16);
						assertFalse(p.y < -0.25F && p.y > -3.5F && Math.abs(p.x) < 2.25F && Math.abs(p.z) < 2.25F,
								"binding crosses the boot space at " + p);
					}
				}
			}
		}
	}

	@Test
	void highbackSlotsPassThroughTheShellWhileItsCenterAndSideRibsRemainSolid() {
		List<Vertex> vertices = draw((pose, consumer) -> BindingModel.BOARD.render(pose, consumer, 0));
		assertFalse(hitsHighback(vertices, -1.25F));
		assertFalse(hitsHighback(vertices, 1.25F));
		assertTrue(hitsHighback(vertices, 0));
		assertTrue(hitsHighback(vertices, -2.08F));
		assertTrue(hitsHighback(vertices, 2.08F));
	}

	/** A z-directed probe in model units, through the middle of the highback. */
	private static boolean hitsHighback(List<Vertex> vertices, float x) {
		float y = -2.35F;
		for (int i = 0; i < vertices.size(); i += 4) for (int[] triangle : new int[][] {{0, 1, 2}, {0, 2, 3}}) {
			Vector3f a = new Vector3f(vertices.get(i + triangle[0]).position).mul(16),
					b = new Vector3f(vertices.get(i + triangle[1]).position).mul(16),
					c = new Vector3f(vertices.get(i + triangle[2]).position).mul(16);
			float denominator = (b.y - c.y) * (a.x - c.x) + (c.x - b.x) * (a.y - c.y);
			if (Math.abs(denominator) < 1.0E-6F) continue;
			float u = ((b.y - c.y) * (x - c.x) + (c.x - b.x) * (y - c.y)) / denominator,
					v = ((c.y - a.y) * (x - c.x) + (a.x - c.x) * (y - c.y)) / denominator, w = 1 - u - v;
			float z = u * a.z + v * b.z + w * c.z;
			if (u >= 0 && v >= 0 && w >= 0 && z >= 2.4F && z <= 5.5F) return true;
		}
		return false;
	}

	@Test
	void bindingMaterialsUseOpaqueSwatchesInsideTheWorkshopTintRegion() throws Exception {
		for (boolean board : List.of(false, true)) {
			try (var in = getClass().getResourceAsStream("/assets/ski/textures/entity/" + (board ? "snowboard" : "skis") + ".png")) {
				var image = ImageIO.read(in);
				Set<Integer> colors = new HashSet<>();
				BindingModel binding = board ? BindingModel.BOARD : BindingModel.SKI;
				for (Vertex vertex : draw((pose, consumer) -> binding.render(pose, consumer, 0))) {
					assertTrue(vertex.u < 9F / 64 && vertex.v >= 40F / 64 && vertex.v < 48F / 64);
					int color = image.getRGB((int) (vertex.u * image.getWidth()), (int) (vertex.v * image.getHeight()));
					assertEquals(255, color >>> 24);
					colors.add(color);
				}
				assertEquals(6, colors.size());
			}
		}
	}

	@Test
	void theWorkshopCanHideBindingsOnEitherGearWithEitherTextureMode() {
		for (boolean board : List.of(false, true)) for (boolean custom : List.of(false, true)) {
			List<Vertex> full = draw((pose, consumer) -> {
				if (board) GearModel.renderLooseBoard(pose, consumer, 0, custom, false);
				else GearModel.renderLooseSki(pose, consumer, 0, custom, false);
			});
			List<Vertex> deck = draw((pose, consumer) -> {
				if (board) GearModel.renderLooseBoard(pose, consumer, 0, custom, true);
				else GearModel.renderLooseSki(pose, consumer, 0, custom, true);
			});
			List<Vertex> binding = draw((pose, consumer) -> {
				if (board) BindingModel.renderBoard(pose, consumer, 0);
				else BindingModel.SKI.render(pose, consumer, 0);
			});
			assertEquals(deck.size() + binding.size(), full.size());
			for (int i = 0; i < deck.size(); i++) assertEquals(0, full.get(i).position.distance(deck.get(i).position), 1.0E-6F);
			for (int i = 0; i < binding.size(); i++) {
				Vertex vertex = full.get(deck.size() + i), expected = binding.get(i);
				assertEquals(0, vertex.position.distance(expected.position), 1.0E-6F);
				assertEquals(expected.u, vertex.u);
				assertEquals(expected.v, vertex.v);
			}
		}
	}
}
