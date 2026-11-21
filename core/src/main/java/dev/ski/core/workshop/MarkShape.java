package dev.ski.core.workshop;

import dev.ski.core.workshop.BoardDesign.*;

/** Where a mark sits on the canvas, matching how {@link BoardRaster} paints it, for picking and handles. */
public final class MarkShape {
	private MarkShape() {}

	/**
	 * An oriented box in canvas pixels. Local (u, v) maps to the canvas by rotating {@code angle}
	 * degrees about the centre, the same frame the raster uses for shapes, stencils and lettering.
	 */
	public record Box(double cx, double cy, double hx, double hy, int angle) {
		public boolean contains(double x, double y, double pad) {
			double a = Math.toRadians(angle), co = Math.cos(a), si = Math.sin(a);
			double dx = x - cx, dy = y - cy;
			double u = dx * co + dy * si, v = -dx * si + dy * co;
			return Math.abs(u) <= hx + pad && Math.abs(v) <= hy + pad;
		}

		/** The canvas point at local offset (u, v) from the centre. */
		public double[] at(double u, double v) {
			double a = Math.toRadians(angle), co = Math.cos(a), si = Math.sin(a);
			return new double[] {cx + u * co - v * si, cy + u * si + v * co};
		}

		/** Corners clockwise from the local top left. */
		public double[][] corners() {
			return new double[][] {at(-hx, -hy), at(hx, -hy), at(hx, hy), at(-hx, hy)};
		}
	}

	public static boolean path(Tool t) {
		return t == Tool.PEN || t == Tool.BRUSH || t == Tool.SPRAY || t == Tool.ERASER || t == Tool.LINE;
	}

	/** Marks a person can pick and transform; erasing, filling and masking act on pixels instead. */
	public static boolean selectable(Mark m) {
		return switch (m.tool()) {
			case FILL, UNTAPE, ERASER, TAPE -> false;
			case TEXT -> !m.text().isEmpty();
			default -> true;
		};
	}

	private static int reach(Mark m) {
		return m.tool() == Tool.PEN ? Math.max(1, m.radius() / 2) : m.radius();
	}

	public static Box box(Mark m) {
		int[] p = m.points();
		switch (m.tool()) {
			case RECTANGLE, ELLIPSE, TAPE, GRADIENT -> {
				int x = p[0], y = p[1], ex = p.length > 2 ? p[p.length - 2] : x, ey = p.length > 2 ? p[p.length - 1] : y;
				return new Box(
						(x + ex) / 2.0,
						(y + ey) / 2.0,
						Math.max(0.5, Math.abs(x - ex) / 2.0),
						Math.max(0.5, Math.abs(y - ey) / 2.0),
						m.angle());
			}
			case STENCIL -> {
				return new Box(p[0], p[1], m.radius(), m.radius() * 2.0, m.angle());
			}
			case TEXT -> {
				double w = m.text().length() * m.radius() * 0.6, h = m.radius();
				if (BoardRaster.lettering != null && !m.text().isEmpty()) {
					int[] glyph = BoardRaster.lettering.render(m.text(), m.radius());
					if (glyph.length >= 2) {
						w = glyph[0];
						h = glyph[1];
					}
				}
				return new Box(p[0], p[1], Math.max(1, w / 2), Math.max(1, h / 2), m.angle());
			}
			default -> {
				int minX = p[0], maxX = p[0], minY = p[1], maxY = p[1];
				for (int i = 2; i < p.length; i += 2) {
					minX = Math.min(minX, p[i]);
					maxX = Math.max(maxX, p[i]);
					minY = Math.min(minY, p[i + 1]);
					maxY = Math.max(maxY, p[i + 1]);
				}
				int r = reach(m);
				return new Box((minX + maxX) / 2.0, (minY + maxY) / 2.0, (maxX - minX) / 2.0 + r, (maxY - minY) / 2.0 + r, 0);
			}
		}
	}

	/** Whether canvas point (x, y) lands on the mark, allowing {@code pad} pixels of slack. */
	public static boolean hit(Mark m, double x, double y, double pad) {
		if (!selectable(m)) return false;
		if (path(m.tool())) {
			int[] p = m.points();
			double limit = reach(m) + pad;
			if (p.length == 2) return Math.hypot(x - p[0], y - p[1]) <= limit;
			for (int i = 2; i < p.length; i += 2)
				if (segment(x, y, p[i - 2], p[i - 1], p[i], p[i + 1]) <= limit) return true;
			return false;
		}
		return box(m).contains(x, y, pad);
	}

	static double segment(double x, double y, double ax, double ay, double bx, double by) {
		double dx = bx - ax, dy = by - ay, len = dx * dx + dy * dy;
		double t = len == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / len));
		return Math.hypot(x - (ax + t * dx), y - (ay + t * dy));
	}
}
