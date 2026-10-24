package dev.ski.client.render;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

class DeckMeshTest {
	private static final class Vertex {
		final Vector3f position;
		Vector3f normal;
		float u, v;
		Vertex(float x, float y, float z) { position = new Vector3f(x, y, z); }
	}

	private static List<Vertex> draw(DeckMesh deck) {
		List<Vertex> vertices = new ArrayList<>();
		VertexConsumer consumer = (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
				new Class<?>[] {VertexConsumer.class}, (proxy, method, args) -> {
					if (method.getName().equals("addVertex")) {
						vertices.add(new Vertex((float) args[0], (float) args[1], (float) args[2]));
					} else if (method.getName().equals("setNormal")) {
						vertices.getLast().normal = new Vector3f((float) args[0], (float) args[1], (float) args[2]);
					} else if (method.getName().equals("setUv")) {
						vertices.getLast().u = (float) args[0];
						vertices.getLast().v = (float) args[1];
					}
					return method.getReturnType() == VertexConsumer.class ? proxy : null;
				});
		deck.render(new PoseStack(), consumer, 0);
		return vertices;
	}

	private static String key(Vector3f v) {
		return Math.round(v.x * 1_000_000) + "," + Math.round(v.y * 1_000_000) + "," + Math.round(v.z * 1_000_000);
	}

	@Test
	void decksAreClosedWithOutwardFacesAndSmoothFiniteNormals() {
		for (DeckMesh deck : List.of(DeckMesh.SKI, DeckMesh.BOARD)) {
			List<Vertex> vertices = draw(deck);
			Map<String, Integer> edges = new HashMap<>(), orientations = new HashMap<>();
			for (int i = 0; i < vertices.size(); i += 4) {
				Vector3f area = new Vector3f(), averageNormal = new Vector3f();
				for (int j = 0; j < 4; j++) {
					Vertex a = vertices.get(i + j), b = vertices.get(i + (j + 1) % 4);
					assertTrue(a.position.isFinite());
					assertTrue(a.normal.isFinite());
					assertEquals(1, a.normal.length(), 1.0E-5F);
					area.add(new Vector3f(a.position).cross(b.position));
					averageNormal.add(a.normal);
					String from = key(a.position), to = key(b.position);
					if (from.equals(to)) continue; // A round tip ends in a triangle packed into a quad.
					boolean forward = from.compareTo(to) < 0;
					String edge = forward ? from + ":" + to : to + ":" + from;
					edges.merge(edge, 1, Integer::sum);
					orientations.merge(edge, forward ? 1 : -1, Integer::sum);
				}
				assertTrue(area.dot(averageNormal) > 0, "surface winding follows its outward lighting normals");
			}
			assertTrue(edges.values().stream().allMatch(count -> count == 2), "every edge has exactly two adjoining faces");
			assertTrue(orientations.values().stream().allMatch(sum -> sum == 0), "shared edges have opposite winding");
		}
	}

	@Test
	void boardHasRoundedSymmetricTipsAFlatBindingAreaAndAShallowCamber() {
		List<Vertex> vertices = draw(DeckMesh.BOARD);
		for (Vertex vertex : vertices) {
			Vector3f p = vertex.position;
			assertTrue(vertices.stream().anyMatch(other -> other.position.distance(new Vector3f(-p.x, p.y, -p.z)) < 1.0E-6F));
			if (Math.abs(p.z) > 14.99F / 16) assertEquals(0, p.x, 1.0E-6F);
			if (Math.abs(p.z) > 5.2F / 16 && Math.abs(p.z) < 9.9F / 16 && vertex.normal.y < -0.5F) {
				assertEquals(0, p.y, 1.0E-6F);
			}
		}
		assertEquals(-0.18F / 16, vertices.stream().filter(v -> Math.abs(v.position.z) < 1.0E-6F)
				.mapToDouble(v -> v.position.y).min().orElseThrow(), 1.0E-6);
		assertEquals(-1.7F / 16, vertices.stream().mapToDouble(v -> v.position.y).min().orElseThrow(), 1.0E-6);
		// At the old three-piece joints, the top normals now turn gradually instead of jumping.
		List<Vertex> top = vertices.stream().filter(v -> v.normal.y < -0.5F && v.position.x <= 0).toList();
		for (int i = 1; i < top.size(); i++) {
			assertTrue(top.get(i).normal.dot(top.get(i - 1).normal) > 0.99F);
		}
	}

	@Test
	void skisHaveEqualLengthWidthAndRiseAtBothEndsWithMatchingNormals() {
		List<Vertex> vertices = draw(DeckMesh.SKI);
		for (Vertex vertex : vertices) {
			Vector3f reflectedPosition = new Vector3f(vertex.position.x, vertex.position.y, -vertex.position.z);
			Vector3f reflectedNormal = new Vector3f(vertex.normal.x, vertex.normal.y, -vertex.normal.z);
			assertTrue(vertices.stream().anyMatch(other -> other.position.distance(reflectedPosition) < 1.0E-6F
					&& other.normal.distance(reflectedNormal) < 1.0E-4F), "every vertex and normal has a matching rear/front reflection");
		}
		for (int side : new int[] {-1, 1}) {
			List<Vertex> half = vertices.stream().filter(v -> v.position.z * side >= 0).toList();
			assertEquals(15F / 16, half.stream().mapToDouble(v -> v.position.z * side).max().orElseThrow(), 1.0E-6);
			assertEquals(-1.7F / 16, half.stream().mapToDouble(v -> v.position.y).min().orElseThrow(), 1.0E-6);
			assertTrue(half.stream().filter(v -> Math.abs(v.position.z) > 14.99F / 16)
					.allMatch(v -> Math.abs(v.position.x) < 1.0E-6F), "both ends round to the centerline");
		}
		assertEquals(-0.12F / 16, vertices.stream().filter(v -> Math.abs(v.position.z) < 1.0E-6F)
				.mapToDouble(v -> v.position.y).min().orElseThrow(), 1.0E-6);
	}

	@Test
	void everyDeckUvSamplesAnOpaqueTexelIncludingTheRoundedTips() throws Exception {
		for (boolean board : List.of(false, true)) {
			try (var stream = getClass().getResourceAsStream("/assets/ski/textures/entity/" + (board ? "snowboard" : "skis") + ".png")) {
				BufferedImage texture = ImageIO.read(stream);
				for (Vertex vertex : draw(board ? DeckMesh.BOARD : DeckMesh.SKI)) {
					int x = (int) (vertex.u * texture.getWidth()), y = (int) (vertex.v * texture.getHeight());
					assertEquals(255, texture.getRGB(x, y) >>> 24, "transparent atlas texel at " + x + "," + y);
				}
			}
		}
	}
}
