package dev.ski.client.render;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.texture.OverlayTexture;

/** Cached binding geometry in boot coordinates: toe towards -z, sole at y=0. */
final class BindingModel {
	private static final int FRAME = 0, PAD = 1, RUBBER = 2, METAL = 3, EDGE = 4, ACCENT = 5;
	static final BindingModel SKI = ski(), BOARD = board();
	private record Corner(Vector3f position, Vector3f normal, int material) {}
	private final List<Corner> corners = new ArrayList<>();

	private static BindingModel board() {
		BindingModel mesh = new BindingModel();
		mesh.plate(2.65F, 3.25F, -0.15F, 0.52F, 0.65F, FRAME);
		mesh.footbed(2.25F, 2.8F);
		// Side rails leave the boot cavity open; the toe and ankle bands wrap around its front.
		for (int side : new int[] {-1, 1}) {
			mesh.bevelBox(side * 2.53F, -0.45F, 0, 0.4F, 0.95F, 4.8F, 0.09F, FRAME);
			for (float z : new float[] {-1.85F, 1.8F}) mesh.screw(new Vector3f(side * 2.55F, -0.96F, z), new Vector3f(0, -1, 0), 0.15F);
			mesh.ratchet(side, -1.9F, -1.75F, 0.8F);
			mesh.ratchet(side, -0.85F, -2.4F, 0.57F);
			mesh.screw(new Vector3f(side * 2.79F, -0.6F, 2.25F), new Vector3f(side, 0, 0), 0.24F);
		}
		mesh.strap(2.75F, -2.8F, 0.65F, -1.25F, -2.45F, 0.85F, 0.3F, PAD);
		mesh.strap(2.65F, -3.1F, -1.2F, -0.55F, -1.05F, 0.55F, 0.26F, RUBBER);
		List<Vector3f> heel = bandPath(2.78F, -3.2F, -1.2F, -0.45F, -0.9F);
		for (Vector3f p : heel) p.z = -p.z;
		mesh.sweepBand(heel, 0.42F, 0.24F, 0, 0, FRAME);
		mesh.highback();
		return mesh;
	}

	private static BindingModel ski() {
		BindingModel mesh = new BindingModel();
		mesh.plate(2.3F, 3.65F, -0.15F, 0.46F, 0.5F, FRAME);
		mesh.footbed(2.15F, 2.3F);
		// Two mounting pads and separate toe/heel jaws, with room for the player's boot between them.
		mesh.box(0, 0.04F, -2.7F, 3.7F, 0.12F, 1.35F, METAL);
		mesh.box(0, 0.04F, 2.7F, 3.7F, 0.12F, 1.35F, METAL);
		mesh.bevelBox(0, -0.7F, -3.04F, 4.65F, 1.45F, 1.38F, 0.2F, FRAME);
		mesh.bevelBox(0, -1.48F, -3.05F, 2.8F, 0.35F, 0.9F, 0.1F, METAL);
		for (int side : new int[] {-1, 1}) {
			mesh.bevelBox(side * 2.57F, -0.55F, -2.2F, 0.6F, 1.1F, 1.15F, 0.09F, METAL);
			mesh.bevelBox(side * 2.57F, -0.7F, 2.15F, 0.6F, 1.45F, 1.15F, 0.09F, FRAME);
			mesh.screw(new Vector3f(side * 2.89F, -0.6F, -2.2F), new Vector3f(side, 0, 0), 0.22F);
			mesh.screw(new Vector3f(side * 2.89F, -0.85F, 2.15F), new Vector3f(side, 0, 0), 0.22F);
		}
		mesh.bevelBox(0, -0.8F, 3.12F, 4.65F, 1.65F, 1.42F, 0.22F, FRAME);
		mesh.bevelBox(0, -1.65F, 3.1F, 2.8F, 0.35F, 0.85F, 0.1F, METAL);
		mesh.bevelBox(0, -0.48F, 4.15F, 2.25F, 0.5F, 1.35F, 0.14F, RUBBER);
		for (int i = 0; i < 4; i++) mesh.box(0, -0.742F, 3.76F + i * 0.24F, 1.7F, 0.06F, 0.09F, EDGE);
		mesh.bevelBox(0, -1.28F, 3.81F, 1.05F, 0.35F, 0.62F, 0.1F, ACCENT);
		for (float z : new float[] {-3.79F, 3.88F}) {
			mesh.cylinder(new Vector3f(0, -0.76F, z), new Vector3f(0, 0, 1), 0.28F, 0.14F, METAL);
			mesh.box(0, -0.76F, z - 0.08F, 0.27F, 0.055F, 0.045F, RUBBER);
			for (int i = 0; i < 4; i++) mesh.box(-1.2F + i * 0.8F, -0.53F, z, 0.16F, 0.55F, 0.09F, EDGE);
		}
		return mesh;
	}

	/** Segmented foam and shallow rubber grooves remain below the boot's sole clearance. */
	private void footbed(float halfWidth, float halfLength) {
		for (int section = -1; section <= 1; section++) {
			float z = section * halfLength * 0.64F;
			translatedPlate(0, z, halfWidth, halfLength * 0.3F, -0.22F, -0.12F, 0.28F, PAD);
		}
		for (int i = -4; i <= 4; i++) box(0, -0.231F, i * halfLength / 5, halfWidth * 1.65F, 0.026F, 0.085F, RUBBER);
		for (int side : new int[] {-1, 1}) for (int end : new int[] {-1, 1}) {
			screw(new Vector3f(side * (halfWidth - 0.3F), -0.232F, end * (halfLength + 0.12F)), new Vector3f(0, -1, 0), 0.15F);
		}
	}

	private void translatedPlate(float x, float z, float halfWidth, float halfLength, float top, float bottom, float radius, int material) {
		int first = corners.size();
		plate(halfWidth, halfLength, top, bottom, radius, material);
		for (int i = first; i < corners.size(); i++) corners.get(i).position.add(x / 16, 0, z / 16);
	}

	/** An open ratchet frame, separate release paddle, axle and raised ladder teeth. */
	private void ratchet(int side, float y, float z, float size) {
		float x = side * 2.94F;
		for (int end : new int[] {-1, 1}) {
			bevelBox(x, y + end * size * 0.37F, z, 0.46F, size * 0.2F, size * 1.45F, 0.045F, METAL);
			bevelBox(x, y, z + end * size * 0.64F, 0.46F, size * 0.65F, size * 0.18F, 0.04F, METAL);
		}
		bevelBox(side * 3.12F, y - size * 0.08F, z + size * 0.12F, 0.24F, size * 0.22F, size * 0.85F, 0.04F, FRAME);
		bevelBox(side * 3.25F, y - size * 0.1F, z - size * 0.14F, 0.14F, size * 0.24F, size * 0.32F, 0.035F, ACCENT);
		screw(new Vector3f(side * 3.19F, y, z + size * 0.42F), new Vector3f(side, 0, 0), size * 0.12F);
		for (int i = 0; i < 5; i++) box(side * 2.97F, y + size * 0.52F + i * 0.14F, z - size * 0.16F, 0.19F, 0.065F, size * 0.42F, EDGE);
	}

	/** A rounded baseplate with a closed underside. */
	private void plate(float halfWidth, float halfLength, float top, float bottom, float radius, int material) {
		List<Vector3f> outline = new ArrayList<>();
		for (int corner = 0; corner < 4; corner++) {
			float centerX = (corner == 0 || corner == 3 ? 1 : -1) * (halfWidth - radius);
			float centerZ = (corner < 2 ? 1 : -1) * (halfLength - radius);
			for (int step = 0; step <= 4; step++) {
				double angle = (corner * 90 + step * 22.5) * Math.PI / 180;
				outline.add(new Vector3f(centerX + radius * (float) Math.cos(angle), top, centerZ + radius * (float) Math.sin(angle)));
			}
		}
		for (int i = 0; i < outline.size(); i++) {
			Vector3f a = outline.get(i), b = outline.get((i + 1) % outline.size());
			Vector3f c = new Vector3f(b.x, bottom, b.z), d = new Vector3f(a.x, bottom, a.z);
			face(new Vector3f(0, top, 0), a, b, b, material);
			face(new Vector3f(0, bottom, 0), c, d, d, material);
			face(a, d, c, b, material);
		}
	}

	private void box(float x, float y, float z, float width, float height, float length, int material) {
		Vector3f[] p = new Vector3f[8];
		for (int i = 0; i < 8; i++) p[i] = new Vector3f(x + ((i & 1) == 0 ? -width : width) / 2,
				y + ((i & 2) == 0 ? -height : height) / 2, z + ((i & 4) == 0 ? -length : length) / 2);
		for (int[] f : new int[][] {{0, 1, 5, 4}, {2, 6, 7, 3}, {0, 2, 3, 1}, {4, 5, 7, 6}, {0, 4, 6, 2}, {1, 3, 7, 5}}) {
			face(p[f[0]], p[f[1]], p[f[2]], p[f[3]], material);
		}
	}

	/** Four octagonal rings form a chamfered housing with sloped upper and lower rims. */
	private void bevelBox(float x, float y, float z, float width, float height, float length, float bevel, int material) {
		float b = Math.min(bevel, Math.min(height, Math.min(width, length)) * 0.3F);
		float[][] outline = {{-width / 2 + b, -length / 2}, {width / 2 - b, -length / 2},
				{width / 2, -length / 2 + b}, {width / 2, length / 2 - b},
				{width / 2 - b, length / 2}, {-width / 2 + b, length / 2},
				{-width / 2, length / 2 - b}, {-width / 2, -length / 2 + b}};
		Vector3f[][] rings = new Vector3f[4][8];
		for (int ring = 0; ring < 4; ring++) for (int i = 0; i < 8; i++) {
			boolean inset = ring == 0 || ring == 3;
			float ry = y + (ring < 2 ? -height / 2 : height / 2) + (ring == 1 ? b : ring == 2 ? -b : 0);
			rings[ring][i] = new Vector3f(x + outline[i][0] * (inset ? 1 - 2 * b / width : 1), ry,
					z + outline[i][1] * (inset ? 1 - 2 * b / length : 1));
		}
		for (int i = 0; i < 8; i++) {
			int j = (i + 1) % 8;
			face(new Vector3f(x, y - height / 2, z), rings[0][i], rings[0][j], rings[0][j], material);
			face(new Vector3f(x, y + height / 2, z), rings[3][j], rings[3][i], rings[3][i], material);
			for (int ring = 1; ring < 4; ring++) face(rings[ring - 1][i], rings[ring][i], rings[ring][j], rings[ring - 1][j], material);
		}
	}

	private void cylinder(Vector3f center, Vector3f axis, float radius, float length, int material) {
		Vector3f u = new Vector3f(axis).cross(Math.abs(axis.y) > 0.9F ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0)).normalize();
		Vector3f v = new Vector3f(axis).cross(u).normalize();
		Vector3f a = new Vector3f(center).sub(new Vector3f(axis).mul(length / 2)), b = new Vector3f(center).add(new Vector3f(axis).mul(length / 2));
		Vector3f[][] p = new Vector3f[2][10];
		for (int end = 0; end < 2; end++) for (int i = 0; i < 10; i++) {
			double angle = i * Math.PI * 2 / 10;
			p[end][i] = new Vector3f(end == 0 ? a : b).add(new Vector3f(u).mul(radius * (float) Math.cos(angle)))
					.add(new Vector3f(v).mul(radius * (float) Math.sin(angle)));
		}
		for (int i = 0; i < 10; i++) {
			int j = (i + 1) % 10;
			face(a, p[0][j], p[0][i], p[0][i], material);
			face(b, p[1][i], p[1][j], p[1][j], material);
			face(p[0][i], p[0][j], p[1][j], p[1][i], material);
		}
	}

	private void screw(Vector3f center, Vector3f axis, float radius) {
		cylinder(center, axis, radius, 0.075F, METAL);
		Vector3f slot = new Vector3f(center).add(new Vector3f(axis).mul(0.041F));
		box(slot.x, slot.y, slot.z, axis.x == 0 ? radius * 1.35F : 0.027F,
				axis.y == 0 ? radius * 0.3F : 0.027F, axis.x == 0 ? radius * 0.3F : radius * 1.35F, RUBBER);
	}

	/** Sweeps a solid band around the front and sides of the boot instead of through its leg. */
	private static List<Vector3f> bandPath(float sideX, float frontZ, float rearZ, float sideY, float frontY) {
		float radius = 0.6F, cornerZ = frontZ + radius, cornerX = sideX - radius;
		List<Vector3f> path = new ArrayList<>();
		path.add(new Vector3f(-sideX, sideY, rearZ));
		path.add(new Vector3f(-sideX, frontY, cornerZ));
		for (int i = 1; i <= 6; i++) {
			double angle = Math.PI + Math.PI / 2 * i / 6;
			path.add(new Vector3f(-cornerX + radius * (float) Math.cos(angle), frontY, cornerZ + radius * (float) Math.sin(angle)));
		}
		for (int i = 1; i <= 6; i++) {
			float x = -cornerX + 2 * cornerX * i / 6;
			path.add(new Vector3f(x, frontY - 0.15F * (1 - x * x / (cornerX * cornerX)), frontZ));
		}
		for (int i = 1; i <= 6; i++) {
			double angle = -Math.PI / 2 + Math.PI / 2 * i / 6;
			path.add(new Vector3f(cornerX + radius * (float) Math.cos(angle), frontY, cornerZ + radius * (float) Math.sin(angle)));
		}
		path.add(new Vector3f(sideX, sideY, rearZ));
		return path;
	}

	private void strap(float sideX, float frontZ, float rearZ, float sideY, float frontY, float width, float thickness, int material) {
		List<Vector3f> path = bandPath(sideX, frontZ, rearZ, sideY, frontY);
		sweepBand(path, width, thickness, 0, 0, material);
		// Raised piping follows the strap, including its rounded corners and sloped side sections.
		for (int edge : new int[] {-1, 1}) sweepBand(path, 0.055F, 0.065F, edge * (width / 2 - 0.085F), -thickness / 2, EDGE);
		float cornerX = sideX - 0.6F;
		for (int i = -5; i <= 5; i++) {
			float x = i * cornerX / 6, y = frontY - 0.15F * (1 - x * x / (cornerX * cornerX));
			for (int edge : new int[] {-1, 1}) box(x, y + edge * (width / 2 - 0.16F), frontZ - thickness / 2 - 0.012F,
					0.095F, 0.032F, 0.028F, METAL);
		}
		bevelBox(0, frontY - 0.15F, frontZ - thickness / 2 - 0.03F, width * 0.75F, width * 0.38F, 0.065F, 0.02F, FRAME);
		box(0, frontY - 0.15F, frontZ - thickness / 2 - 0.07F, width * 0.35F, 0.06F, 0.03F, ACCENT);
	}

	private void sweepBand(List<Vector3f> path, float width, float thickness, float verticalOffset, float outerOffset, int material) {
		float h = thickness / 2, w = width / 2, bevel = Math.min(width, thickness) * 0.22F;
		float[][] section = {{-h + bevel, -w}, {h - bevel, -w}, {h, -w + bevel}, {h, w - bevel},
				{h - bevel, w}, {-h + bevel, w}, {-h, w - bevel}, {-h, -w + bevel}};
		Vector3f[][] rings = new Vector3f[path.size()][8];
		for (int i = 0; i < path.size(); i++) {
			Vector3f tangent = new Vector3f(path.get(Math.min(path.size() - 1, i + 1))).sub(path.get(Math.max(0, i - 1))).normalize();
			Vector3f outer = new Vector3f(tangent).cross(0, 1, 0).normalize();
			Vector3f vertical = new Vector3f(tangent).cross(outer).normalize();
			for (int j = 0; j < 8; j++) rings[i][j] = new Vector3f(path.get(i))
					.add(new Vector3f(outer).mul(section[j][0] + outerOffset))
					.add(new Vector3f(vertical).mul(section[j][1] + verticalOffset));
		}
		// Triangular fans preserve the same winding as the swept sides.
		for (int j = 1; j < 7; j++) {
			face(rings[0][0], rings[0][j + 1], rings[0][j], rings[0][j], material);
			Vector3f[] last = rings[rings.length - 1];
			face(last[0], last[j], last[j + 1], last[j + 1], material);
		}
		for (int i = 1; i < rings.length; i++) for (int j = 0; j < 8; j++) {
			int k = (j + 1) % 8;
			face(rings[i - 1][j], rings[i - 1][k], rings[i][k], rings[i][j], material);
		}
	}

	/** A curved shell with real through-slots and closed walls around every opening. */
	private void highback() {
		int columns = 12, rows = 6;
		Vector3f[][][] p = new Vector3f[2][rows + 1][columns + 1];
		for (int side = 0; side < 2; side++) for (int row = 0; row <= rows; row++) for (int col = 0; col <= columns; col++) {
			float t = (float) row / rows, x = -1 + 2F * col / columns;
			p[side][row][col] = new Vector3f(x * (2.65F - 0.28F * t * t), -(4.25F - 0.7F * x * x * x * x) * t,
					2.8F + 1.4F * t - 0.35F * x * x + side * 0.27F);
		}
		for (int row = 0; row < rows; row++) for (int col = 0; col < columns; col++) {
			if (!solidHighback(row, col)) continue;
			int cushion = row == 0 || row == rows - 1 || col < 2 || col > 9 ? FRAME : PAD;
			face(p[0][row][col + 1], p[0][row + 1][col + 1], p[0][row + 1][col], p[0][row][col], cushion);
			face(p[1][row][col], p[1][row + 1][col], p[1][row + 1][col + 1], p[1][row][col + 1], FRAME);
			if (!solidHighback(row - 1, col)) face(p[0][row][col], p[1][row][col], p[1][row][col + 1], p[0][row][col + 1], FRAME);
			if (!solidHighback(row + 1, col)) face(p[0][row + 1][col + 1], p[1][row + 1][col + 1], p[1][row + 1][col], p[0][row + 1][col], EDGE);
			if (!solidHighback(row, col - 1)) face(p[0][row + 1][col], p[1][row + 1][col], p[1][row][col], p[0][row][col], FRAME);
			if (!solidHighback(row, col + 1)) face(p[0][row][col + 1], p[1][row][col + 1], p[1][row + 1][col + 1], p[0][row + 1][col + 1], FRAME);
		}
		// Raised center spine and rear adjustment block follow the shell's lean.
		sweepBand(List.of(new Vector3f(0, -0.68F, 2.94F), new Vector3f(0, -3.5F, 3.87F)), 0.18F, 1.28F, 0, 0, PAD);
		for (int side : new int[] {-1, 1}) sweepBand(List.of(new Vector3f(side * 0.58F, -0.74F, 2.88F),
				new Vector3f(side * 0.58F, -3.45F, 3.78F)), 0.055F, 0.055F, 0, 0, RUBBER);
		for (int i = 0; i < 5; i++) {
			float y = -1.02F - i * 0.43F, z = 2.62F - y * 1.4F / 4.25F;
			bevelBox(0, y, z, 1.02F, 0.055F, 0.055F, 0.015F, EDGE);
		}
		List<Vector3f> spine = List.of(new Vector3f(0, -0.8F, 3.39F), new Vector3f(0, -3.7F, 4.35F));
		sweepBand(spine, 0.35F, 0.16F, 0, 0, EDGE);
		bevelBox(0, -1.28F, 3.6F, 0.85F, 0.65F, 0.45F, 0.1F, FRAME);
		bevelBox(0, -1.31F, 3.87F, 0.5F, 0.22F, 0.12F, 0.04F, ACCENT);
		for (int side : new int[] {-1, 1}) screw(new Vector3f(side * 2.31F, -0.6F, 2.65F), new Vector3f(0, 0, -1), 0.19F);
		bevelBox(0, -3.72F, 3.99F, 0.68F, 0.21F, 0.12F, 0.035F, ACCENT);
	}

	private static boolean solidHighback(int row, int col) {
		if (row < 0 || row >= 6 || col < 0 || col >= 12) return false;
		return !(row >= 2 && row <= 4 && (col == 2 || col == 3 || col == 8 || col == 9));
	}

	private void face(Vector3f a, Vector3f b, Vector3f c, Vector3f d, int material) {
		Vector3f normal = new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).normalize();
		for (Vector3f point : new Vector3f[] {a, b, c, d}) corners.add(new Corner(new Vector3f(point).div(16), normal, material));
	}

	void render(PoseStack pose, VertexConsumer consumer, int light) {
		Vector3f position = new Vector3f(), normal = new Vector3f();
		for (Corner corner : corners) {
			pose.last().pose().transformPosition(corner.position, position);
			pose.last().transformNormal(corner.normal, normal);
			// These swatches remain inside the workshop's recolorable binding area in both atlases.
			consumer.addVertex(position.x, position.y, position.z).setColor(255, 255, 255, 255)
					.setUv((1.5F + 2 * (corner.material % 4)) / 64, (44.5F + 2 * (corner.material / 4)) / 64).setOverlay(OverlayTexture.NO_OVERLAY)
					.setLight(light).setNormal(normal.x, normal.y, normal.z);
		}
	}

	static void renderBoard(PoseStack pose, VertexConsumer consumer, int light) {
		for (int side : new int[] {-1, 1}) {
			pose.pushPose();
			pose.translate(0, 0, side * GearModel.BINDING / 16);
			pose.mulPose(Axis.YP.rotationDegrees(90));
			BOARD.render(pose, consumer, light);
			pose.popPose();
		}
	}
}
