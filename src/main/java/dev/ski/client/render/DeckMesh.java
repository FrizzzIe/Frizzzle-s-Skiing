package dev.ski.client.render;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.ski.core.workshop.BoardDesign;
import dev.ski.core.workshop.BoardRaster;

import net.minecraft.client.renderer.texture.OverlayTexture;

/** A closed, continuous deck with a sidecut, rounded ends and smoothly rising tips. */
final class DeckMesh {
	static final DeckMesh SKI = new DeckMesh(false, 48, -15, 15, 1.35F, 1.65F, 1.65F, 0.65F);
	static final DeckMesh BOARD = new DeckMesh(true, 64, -15, 15, 3.2F, 3.65F, 3.65F, 0.65F);

	private record Corner(float x, float y, float z, float u, float v, Vector3f normal) {}
	private final List<Corner> corners = new ArrayList<>();
	private final boolean board;
	private final float start, end, waist, noseWidth, tailWidth, thickness;

	private DeckMesh(boolean board, int segments, float start, float end, float waist, float noseWidth, float tailWidth, float thickness) {
		this.board = board;
		this.start = start;
		this.end = end;
		this.waist = waist;
		this.noseWidth = noseWidth;
		this.tailWidth = tailWidth;
		this.thickness = thickness;
		// Cosine spacing puts more vertices around the tightly curved ends.
		float previous = start;
		for (int i = 1; i <= segments; i++) {
			float next = i == segments ? end : (float) (start + (end - start) * (0.5 - 0.5 * Math.cos(Math.PI * i / segments)));
			// The top, base and two edges share exactly the same outline. There are no internal end faces.
			face(previous, next, -1, 1, 0);
			face(next, previous, -1, 1, 1);
			face(previous, next, 1, 1, 2);
			face(next, previous, -1, -1, 2);
			previous = next;
		}
	}

	private float capStart() {
		return board ? 11.5F : 13.2F;
	}

	private float width(float z) {
		float distance = Math.abs(z), shoulder = capStart(), tip = z < 0 ? -start : end;
		float wide = z < 0 ? noseWidth : tailWidth;
		if (distance <= shoulder) {
			float t = distance / shoulder;
			return waist + (wide - waist) * (2 * t * t - t * t * t * t);
		}
		float t = Math.min(1, (distance - shoulder) / (tip - shoulder));
		return wide * (float) Math.sqrt(Math.max(0, 1 - t * t));
	}

	private float height(float z) {
		float contact = board ? GearModel.BINDING : 8;
		if (Math.abs(z) < contact) {
			float t = z / contact, arch = 1 - t * t;
			return -(board ? 0.18F : 0.12F) * arch * arch;
		}
		float flat = 10;
		float tip = z < 0 ? -start : end;
		float t = Math.max(0, (Math.abs(z) - flat) / (tip - flat));
		float rise = 1.7F;
		return -rise * t * t;
	}

	private Vector3f normal(float z, int side, int surface) {
		if (surface == 2 && (z == start || z == end)) {
			return new Vector3f(0, 0, Math.signum(z));
		}
		float lo = Math.max(start, z - 0.001F), hi = Math.min(end, z + 0.001F);
		if (surface == 2) {
			return new Vector3f(side, 0, -(width(hi) - width(lo)) / (hi - lo)).normalize();
		}
		Vector3f normal = new Vector3f(0, -1, (height(hi) - height(lo)) / (hi - lo)).normalize();
		return surface == 1 ? normal.negate() : normal;
	}

	private void face(float a, float b, int left, int right, int surface) {
		if (surface == 2) {
			corner(a, left, false, surface);
			corner(a, left, true, surface);
			corner(b, right, true, surface);
			corner(b, right, false, surface);
		} else {
			corner(a, left, surface == 1, surface);
			corner(a, right, surface == 1, surface);
			corner(b, right, surface == 1, surface);
			corner(b, left, surface == 1, surface);
		}
	}

	private void corner(float z, int side, boolean bottom, int surface) {
		float x = side * width(z), y = height(z) + (bottom ? thickness : 0);
		float along = (z - start) / (end - start);
		float u, v;
		if (surface == 2) {
			u = board ? 36.5F : 1.5F;
			v = board ? 2.5F : 26.5F;
		} else {
			float across = 0.5F + x / (2 * Math.max(noseWidth, tailWidth));
			u = board ? (bottom ? 18 : 1) + across * 14 : (bottom ? 29 : 26) + across * 3;
			v = board ? 1 + along * 30 : along * 26;
		}
		corners.add(new Corner(x / 16, y / 16, z / 16, u / 64, v / 64, normal(z, side, surface)));
	}

	void render(PoseStack pose, VertexConsumer consumer, int light) {
		render(pose, consumer, light, false);
	}

	void render(PoseStack pose, VertexConsumer consumer, int light, boolean custom) {
		PoseStack.Pose transform = pose.last();
		Vector3f position = new Vector3f(), normal = new Vector3f();
		for (Corner corner : corners) {
			transform.pose().transformPosition(corner.x, corner.y, corner.z, position);
			transform.transformNormal(corner.normal, normal);
			float u = corner.u, v = corner.v;
			if (custom) {
				if (Math.abs(corner.normal.y) < 0.01F) { u = 0.75F; v = 0.25F; }
				else {
					// A painted ski uses only the middle strip of its canvas, so its pixels stay square.
					float span = (float) (BoardRaster.halfSpan(board) / BoardDesign.WIDTH);
					float across = 0.5F + corner.x * 16 / Math.max(noseWidth, tailWidth) * span;
					u = (corner.normal.y > 0 ? 0.25F : 0) + across * 0.25F;
					v = (corner.z * 16 - start) / (end - start) * 0.5F;
				}
			}
			consumer.addVertex(position.x, position.y, position.z).setColor(255, 255, 255, 255)
					.setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
					.setNormal(normal.x, normal.y, normal.z);
		}
	}
}
