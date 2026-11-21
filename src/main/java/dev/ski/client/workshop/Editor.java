package dev.ski.client.workshop;

import dev.ski.core.workshop.BoardDesign;
import dev.ski.core.workshop.BoardDesign.*;
import dev.ski.core.workshop.BoardRaster;
import dev.ski.core.workshop.MarkShape;

import java.io.IOException;
import java.util.*;
import java.util.function.*;

/**
 * The workshop's document, tools, selection and history. It knows nothing of Minecraft, so the
 * screen only translates input and draws, and every editing rule here can be unit tested.
 */
final class Editor {
	/** What a press on the canvas does. */
	enum Mode {
		SELECT(0, 'V', 0, 0, 0, 0),
		PEN(1, 'N', 2, 1, 16, 255),
		BRUSH(2, 'B', 8, 1, 64, 255),
		SPRAY(3, 'A', 14, 2, 64, 150),
		ERASER(4, 'E', 8, 1, 64, 255),
		FILL(5, 'G', 0, 0, 0, 255),
		GRADIENT(6, 'D', 0, 0, 0, 255),
		SHAPE(7, 'U', 3, 1, 32, 255),
		STENCIL(8, 'K', 28, 4, 100, 255),
		TEXT(9, 'T', 16, 6, 64, 255),
		TAPE(10, 'M', 0, 0, 0, 0),
		EYEDROPPER(11, 'I', 0, 0, 0, 0);

		final int icon, size, min, max, opacity;
		final char key;

		Mode(int icon, char key, int size, int min, int max, int opacity) {
			this.icon = icon;
			this.key = key;
			this.size = size;
			this.min = min;
			this.max = max;
			this.opacity = opacity;
		}

		boolean sized() {
			return max > 0;
		}

		boolean tinted() {
			return opacity > 0;
		}

		/** Painting modes honour the mirror toggles. */
		boolean mirrored() {
			return this != SELECT && this != FILL && this != EYEDROPPER;
		}

		String id() {
			return name().toLowerCase(Locale.ROOT);
		}
	}

	static final int UNDO_LIMIT = 60, RECENT = 8;

	BoardDesign design, baseline;
	private byte[] saved;
	final boolean board;
	int surface, layer;
	Mode mode = Mode.BRUSH, previous = Mode.BRUSH;
	Tool shape = Tool.RECTANGLE;
	int primary = 0xff26b9cc, secondary = 0xffa776e6;
	private final EnumMap<Mode, Integer> sizes = new EnumMap<>(Mode.class),
			opacities = new EnumMap<>(Mode.class);
	boolean mirrorX, mirrorY;
	String stencil = "star", text = "SKI";
	int selLayer = -1, selMark = -1;
	final ArrayDeque<byte[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
	private String coalesce;
	boolean dirty;
	/** Bumped on every document change, so the screen knows when to repaint. */
	int version;
	final List<Integer> recent = new ArrayList<>();
	Consumer<String> notice = s -> {};
	IntFunction<String> layerName = Integer::toString;

	private byte[] liveBefore;
	private int liveLayer = -1, liveMark = -1;
	private Mark liveOrigin;
	private int anchorX, anchorY;

	Editor(BoardDesign design, BoardDesign baseline, boolean board) {
		this.design = design;
		this.baseline = baseline;
		this.board = board;
		saved = bytes(baseline);
		for (Mode m : Mode.values()) {
			sizes.put(m, m.size);
			opacities.put(m, m.opacity);
		}
		ensureLayer();
		dirty = !Arrays.equals(bytes(design), saved);
	}

	private static byte[] bytes(BoardDesign d) {
		try {
			return d.encode();
		} catch (IOException ex) {
			return null;
		}
	}

	// ---- layers and surfaces ----

	Layer layer() {
		return design.layers.get(layer);
	}

	Layer layer(int index) {
		return design.layers.get(index);
	}

	/** The current surface's layer indices, bottom first. */
	List<Integer> layers() {
		List<Integer> out = new ArrayList<>();
		for (int i = 0; i < design.layers.size(); i++)
			if (design.layers.get(i).surface == surface) out.add(i);
		return out;
	}

	void ensureLayer() {
		if (layer >= 0 && layer < design.layers.size() && layer().surface == surface) return;
		List<Integer> own = layers();
		if (!own.isEmpty()) layer = own.getLast();
		else if (design.layers.size() < BoardDesign.MAX_LAYERS) {
			design.layers.add(new Layer(layerName.apply(1), surface));
			layer = design.layers.size() - 1;
		} else {
			surface = design.layers.getFirst().surface;
			layer = 0;
		}
	}

	void surface(int next) {
		if (live() || next == surface) return;
		surface = next;
		deselect();
		ensureLayer();
		version++;
	}

	void chooseLayer(int index) {
		if (index == layer) return;
		layer = index;
		deselect();
	}

	// ---- tool settings ----

	void mode(Mode next) {
		if (live()) return;
		if (next == Mode.EYEDROPPER && mode != Mode.EYEDROPPER) previous = mode;
		mode = next;
		Mark s = selected();
		boolean keep =
				s != null
						&& (next == Mode.SELECT
								|| next == Mode.EYEDROPPER
								|| next == Mode.TEXT && s.tool() == Tool.TEXT
								|| next == Mode.STENCIL && s.tool() == Tool.STENCIL);
		if (!keep) deselect();
	}

	/** The size the options bar edits: the selected mark's, or the active tool's. */
	int size() {
		Mark s = selected();
		if (s != null && sizedMark(s)) return s.radius();
		return sizes.get(mode);
	}

	Mode sizeRange() {
		Mark s = selected();
		if (s != null && sizedMark(s))
			return switch (s.tool()) {
				case TEXT -> Mode.TEXT;
				case STENCIL -> Mode.STENCIL;
				case PEN -> Mode.PEN;
				case SPRAY -> Mode.SPRAY;
				case LINE -> Mode.SHAPE;
				default -> Mode.BRUSH;
			};
		return mode;
	}

	static boolean sizedMark(Mark m) {
		return switch (m.tool()) {
			case PEN, BRUSH, SPRAY, LINE, STENCIL, TEXT -> true;
			default -> false;
		};
	}

	void size(int value) {
		Mode range = sizeRange();
		int v = BoardDesign.clamp(value, range.min, range.max);
		Mark s = selected();
		// The tool keeps the size too, so the next decal placed matches the one just adjusted.
		sizes.put(range, v);
		if (s != null && sizedMark(s)) replaceSelected("resize", with(s, s.color(), v, s.opacity(), s.text()));
	}

	int sizeOf(Mode m) {
		return sizes.get(m);
	}

	int opacityOf(Mode m) {
		return opacities.get(m);
	}

	int opacity() {
		Mark s = selected();
		if (s != null) return s.opacity();
		return opacities.get(mode);
	}

	void opacity(int value) {
		int v = BoardDesign.clamp(value, 1, 255);
		Mark s = selected();
		if (s != null) {
			replaceSelected("opacity", with(s, s.color(), s.radius(), v, s.text()));
			return;
		}
		if (mode.tinted()) opacities.put(mode, v);
	}

	/** Picking a colour also recolours the selection, so one click restyles a placed decal. */
	void color(int c) {
		primary = c | 0xff000000;
		Mark s = selected();
		if (s != null && s.tool() != Tool.GRADIENT)
			replaceSelected("recolor", with(s, primary, s.radius(), s.opacity(), s.text()));
	}

	void swapColors() {
		int c = primary;
		primary = secondary;
		secondary = c;
	}

	void text(String value) {
		Mark s = selected();
		if (s != null && s.tool() == Tool.TEXT) {
			if (value.isEmpty()) return;
			replaceSelected("retext", with(s, s.color(), s.radius(), s.opacity(), value));
		} else text = value;
	}

	void stencil(String name) {
		stencil = name;
		Mark s = selected();
		if (s != null && s.tool() == Tool.STENCIL)
			replaceSelected(null, with(s, s.color(), s.radius(), s.opacity(), name));
	}

	/** Eyedropper result: sets the colour, then hands back the tool the person was using. */
	void picked(int c) {
		color(c);
		if (mode == Mode.EYEDROPPER) mode = previous == Mode.EYEDROPPER ? Mode.BRUSH : previous;
		remember(primary);
	}

	void remember(int c) {
		recent.remove((Integer) c);
		recent.addFirst(c);
		while (recent.size() > RECENT) recent.removeLast();
	}

	private static Mark with(Mark m, int color, int radius, int opacity, String text) {
		return new Mark(m.tool(), color, m.second(), radius, opacity, m.angle(), text, m.points());
	}

	// ---- selection ----

	Mark selected() {
		if (selLayer < 0 || selLayer >= design.layers.size()) return null;
		Layer l = design.layers.get(selLayer);
		if (l.surface != surface || selMark < 0 || selMark >= l.marks.size()) return null;
		return l.marks.get(selMark);
	}

	void select(int layerIndex, int markIndex) {
		selLayer = layerIndex;
		selMark = markIndex;
		layer = layerIndex;
		coalesce = null;
		Mark s = selected();
		if (s != null && s.tool() == Tool.STENCIL) stencil = s.text();
	}

	void deselect() {
		selLayer = selMark = -1;
		coalesce = null;
	}

	/** The topmost selectable mark under a canvas point, skipping hidden and locked layers. */
	int[] pick(double x, double y, double pad) {
		List<Integer> own = layers();
		for (int i = own.size() - 1; i >= 0; i--) {
			Layer l = design.layers.get(own.get(i));
			if (!l.visible || l.locked) continue;
			for (int j = l.marks.size() - 1; j >= 0; j--)
				if (MarkShape.hit(l.marks.get(j), x, y, pad)) return new int[] {own.get(i), j};
		}
		return null;
	}

	private void replaceSelected(String key, Mark next) {
		int l = selLayer, m = selMark;
		edit(
				key,
				() -> {
					if (design.layers.get(l).locked) throw new IllegalStateException("locked");
					BoardDesign.validateMark(next);
					design.layers.get(l).marks.set(m, next);
				});
	}

	void rotateSelected(int degrees) {
		Mark s = selected();
		if (s != null) replaceSelected("rotate", s.moved(0, 0, 1, degrees));
	}

	void scaleSelected(double scale) {
		Mark s = selected();
		if (s != null) replaceSelected("scale", s.moved(0, 0, scale, 0));
	}

	void nudgeSelected(int dx, int dy) {
		Mark s = selected();
		if (s != null) replaceSelected("nudge", s.moved(dx, dy, 1, 0));
	}

	/** Moves the selection one step up (toward the viewer) or down within its layer. */
	void orderSelected(boolean up) {
		Mark s = selected();
		if (s == null) return;
		List<Mark> marks = design.layers.get(selLayer).marks;
		int other = selMark + (up ? 1 : -1);
		if (other < 0 || other >= marks.size()) return;
		int from = selMark;
		if (edit(null, () -> Collections.swap(marks, from, other))) selMark = other;
	}

	void deleteSelected() {
		Mark s = selected();
		if (s == null) return;
		int l = selLayer, m = selMark;
		if (edit(
				null,
				() -> {
					if (design.layers.get(l).locked) throw new IllegalStateException("locked");
					design.layers.get(l).marks.remove(m);
				})) deselect();
	}

	// ---- continuous interactions: strokes and drags commit as one undo step ----

	boolean live() {
		return liveBefore != null;
	}

	private boolean begin() {
		if (design == null || live()) return false;
		liveBefore = bytes(design);
		coalesce = null;
		return liveBefore != null;
	}

	private void end() {
		if (!live()) return;
		byte[] before = liveBefore;
		liveBefore = null;
		try {
			byte[] after = design.encode();
			if (!Arrays.equals(before, after)) {
				push(before);
				touched(after);
			}
		} catch (IOException | IllegalArgumentException ex) {
			restore(before);
			notice.accept("capacity");
		}
	}

	void cancel() {
		if (!live()) return;
		restore(liveBefore);
		liveBefore = null;
		liveMark = -1;
		version++;
	}

	private Tool tool() {
		return switch (mode) {
			case PEN -> Tool.PEN;
			case BRUSH -> Tool.BRUSH;
			case SPRAY -> Tool.SPRAY;
			case ERASER -> Tool.ERASER;
			case FILL -> Tool.FILL;
			case GRADIENT -> Tool.GRADIENT;
			case SHAPE -> shape;
			case STENCIL -> Tool.STENCIL;
			case TEXT -> Tool.TEXT;
			case TAPE -> Tool.TAPE;
			default -> null;
		};
	}

	/** Starts painting at a canvas pixel. Returns whether a stroke is now in progress. */
	boolean stroke(int x, int y) {
		Tool t = tool();
		if (t == null || design == null) return false;
		Layer l = layer();
		if (l.locked) {
			notice.accept("locked");
			return false;
		}
		if (t == Tool.TEXT && text.isBlank()) {
			notice.accept("text_empty");
			return false;
		}
		if (!begin()) return false;
		// Painting onto a hidden layer would look like nothing happened.
		l.visible = true;
		int radius = mode.sized() ? sizes.get(mode) : 1;
		if (t == Tool.RECTANGLE || t == Tool.ELLIPSE) radius = 1;
		int alpha = mode.tinted() ? opacities.get(mode) : 255;
		String label = t == Tool.TEXT ? text : t == Tool.STENCIL ? stencil : "";
		boolean box = t == Tool.LINE || t == Tool.RECTANGLE || t == Tool.ELLIPSE || t == Tool.TAPE;
		Mark m =
				t == Tool.GRADIENT
						? gradient(x, y, x, y, alpha)
						: new Mark(
								t, primary, secondary, radius, alpha, 0, label,
								box ? new int[] {x, y, x, y} : new int[] {x, y});
		try {
			design.add(l, m);
		} catch (IllegalStateException | IllegalArgumentException ex) {
			cancel();
			notice.accept("capacity");
			return false;
		}
		liveLayer = layer;
		liveMark = l.marks.size() - 1;
		liveOrigin = m;
		anchorX = x;
		anchorY = y;
		version++;
		if (t == Tool.FILL) finish();
		return true;
	}

	boolean stroking() {
		return live() && liveOrigin != null && liveMark >= 0 && liveOrigin.tool() != null && !transforming;
	}

	private boolean transforming;

	/** Continues the stroke; {@code constrain} is Shift: straight lines, squares, 45° gradients. */
	void drag(int x, int y, boolean constrain) {
		if (!stroking()) return;
		List<Mark> marks = design.layers.get(liveLayer).marks;
		Mark cur = marks.get(liveMark);
		int[] p = cur.points();
		Mark next;
		switch (cur.tool()) {
			case PEN, BRUSH, SPRAY, ERASER -> {
				if (constrain && p.length >= 2) {
					// Shift draws a straight segment from where the stroke began.
					next = withPoints(cur, new int[] {anchorX, anchorY, x, y});
				} else {
					if (p[p.length - 2] == x && p[p.length - 1] == y) return;
					if (p.length >= 2048 || design.points() >= BoardDesign.MAX_POINTS) {
						notice.accept("capacity");
						finish();
						return;
					}
					int[] grown = Arrays.copyOf(p, p.length + 2);
					grown[grown.length - 2] = x;
					grown[grown.length - 1] = y;
					next = withPoints(cur, grown);
				}
			}
			case LINE -> {
				int[] e = constrain ? snap(anchorX, anchorY, x, y) : new int[] {x, y};
				next = withPoints(cur, new int[] {anchorX, anchorY, e[0], e[1]});
			}
			case RECTANGLE, ELLIPSE, TAPE -> {
				int ex = x, ey = y;
				if (constrain) {
					int side = Math.max(Math.abs(x - anchorX), Math.abs(y - anchorY));
					ex = anchorX + (x >= anchorX ? side : -side);
					ey = anchorY + (y >= anchorY ? side : -side);
				}
				next = withPoints(cur, new int[] {anchorX, anchorY, ex, ey});
			}
			case GRADIENT -> {
				int[] e = constrain ? snap(anchorX, anchorY, x, y) : new int[] {x, y};
				next = gradient(anchorX, anchorY, e[0], e[1], cur.opacity());
			}
			case STENCIL, TEXT -> next = withPoints(cur, new int[] {x, y});
			default -> {
				return;
			}
		}
		marks.set(liveMark, next);
		version++;
	}

	/** Spray keeps building up while the button is held still. */
	void dwell() {
		if (!stroking()) return;
		List<Mark> marks = design.layers.get(liveLayer).marks;
		Mark cur = marks.get(liveMark);
		if (cur.tool() != Tool.SPRAY) return;
		int[] p = cur.points();
		if (p.length >= 2048 || design.points() >= BoardDesign.MAX_POINTS) return;
		int[] grown = Arrays.copyOf(p, p.length + 2);
		grown[grown.length - 2] = p[p.length - 2];
		grown[grown.length - 1] = p[p.length - 1];
		marks.set(liveMark, withPoints(cur, grown));
		version++;
	}

	/** Ends the stroke: adds mirror copies, commits one undo step, selects placed decals. */
	void finish() {
		if (!stroking()) return;
		int l = liveLayer, index = liveMark;
		Mark m = design.layers.get(l).marks.get(index);
		if (mode.mirrored())
			for (Mark copy : mirrors(m))
				try {
					design.add(design.layers.get(l), copy);
				} catch (IllegalStateException | IllegalArgumentException ex) {
					notice.accept("capacity");
					break;
				}
		liveMark = -1;
		liveOrigin = null;
		end();
		if (m.tool() != Tool.ERASER && m.tool() != Tool.TAPE) remember(m.color());
		if ((m.tool() == Tool.TEXT || m.tool() == Tool.STENCIL)
				&& l < design.layers.size()
				&& index < design.layers.get(l).marks.size()) select(l, index);
	}

	List<Mark> mirrors(Mark m) {
		List<Mark> out = new ArrayList<>();
		if (mirrorX) out.add(mirror(m, true, false));
		if (mirrorY) out.add(mirror(m, false, true));
		if (mirrorX && mirrorY) out.add(mirror(m, true, true));
		return out;
	}

	static Mark mirror(Mark m, boolean x, boolean y) {
		int[] p = m.points().clone();
		int angle = m.angle();
		for (int i = 0; i < p.length; i += 2) {
			if (x) p[i] = BoardDesign.WIDTH - 1 - p[i];
			if (y) p[i + 1] = BoardDesign.HEIGHT - 1 - p[i + 1];
		}
		if (x) angle = -angle;
		// A gradient's direction must turn round; decals keep reading the right way up.
		if (y) angle = m.tool() == Tool.GRADIENT ? 180 - angle : -angle;
		return new Mark(m.tool(), m.color(), m.second(), m.radius(), m.opacity(),
				Math.floorMod(angle, 360), m.text(), p);
	}

	/** Snaps an end point to the nearest 45° from the anchor. */
	static int[] snap(int ax, int ay, int x, int y) {
		double dx = x - ax, dy = y - ay, len = Math.hypot(dx, dy);
		double a = Math.round(Math.atan2(dy, dx) / (Math.PI / 4)) * (Math.PI / 4);
		return new int[] {
			BoardDesign.clamp((int) Math.round(ax + Math.cos(a) * len), 0, BoardDesign.WIDTH - 1),
			BoardDesign.clamp((int) Math.round(ay + Math.sin(a) * len), 0, BoardDesign.HEIGHT - 1)
		};
	}

	/**
	 * A gradient from the primary colour at A to the secondary at B, spanning the whole board
	 * across the drag: a box whose local y axis runs from A to B.
	 */
	Mark gradient(int ax, int ay, int bx, int by, int alpha) {
		double dx = bx - ax, dy = by - ay, len = Math.hypot(dx, dy);
		int angle = len < 0.5 ? 0 : Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(-dx, dy))), 360);
		int cx = (int) Math.round((ax + bx) / 2.0), cy = (int) Math.round((ay + by) / 2.0);
		int hx = Math.min(cx + 512, 640 - cx), hy = Math.max(1, (int) Math.round(len / 2));
		hy = Math.min(hy, Math.min(cy + 512, 1024 - cy));
		return new Mark(Tool.GRADIENT, primary, secondary, 1, alpha, angle, "",
				new int[] {cx - hx, cy - hy, cx + hx, cy + hy});
	}

	private static Mark withPoints(Mark m, int[] p) {
		return new Mark(m.tool(), m.color(), m.second(), m.radius(), m.opacity(), m.angle(), m.text(), p);
	}

	/** Starts moving, scaling or rotating the selection. */
	boolean grab() {
		Mark s = selected();
		if (s == null) return false;
		if (design.layers.get(selLayer).locked) {
			notice.accept("locked");
			return false;
		}
		if (!begin()) return false;
		liveLayer = selLayer;
		liveMark = selMark;
		liveOrigin = s;
		transforming = true;
		return true;
	}

	boolean grabbing() {
		return live() && transforming;
	}

	/** The selection as it was when the drag began. */
	Mark grabbed() {
		return transforming ? liveOrigin : null;
	}

	void transform(int dx, int dy, double scale, int rotation) {
		if (!grabbing()) return;
		design.layers.get(liveLayer).marks.set(liveMark, liveOrigin.moved(dx, dy, scale, rotation));
		version++;
	}

	void release() {
		if (!grabbing()) return;
		transforming = false;
		liveMark = -1;
		liveOrigin = null;
		end();
	}

	// ---- one-shot edits ----

	/**
	 * Applies a change as one undo step, or rolls it back and reports why. Edits sharing a
	 * {@code key} in a row (a slider drag, typing a name) merge into a single step.
	 */
	boolean edit(String key, Runnable change) {
		if (design == null || live()) return false;
		byte[] before = bytes(design);
		if (before == null) return false;
		try {
			change.run();
			byte[] after = design.encode();
			if (Arrays.equals(before, after)) return true;
			if (key == null || !key.equals(coalesce)) push(before);
			coalesce = key;
			touched(after);
			return true;
		} catch (IllegalStateException | IllegalArgumentException | IOException ex) {
			restore(before);
			notice.accept(ex instanceof IllegalStateException && ex.getMessage() != null ? ex.getMessage() : "capacity");
			return false;
		}
	}

	/** Ends merging, so the next edit starts its own undo step. */
	void seal() {
		coalesce = null;
	}

	private void push(byte[] before) {
		undo.addLast(before);
		while (undo.size() > UNDO_LIMIT) undo.removeFirst();
		redo.clear();
	}

	private void touched(byte[] now) {
		dirty = !Arrays.equals(now, saved);
		version++;
	}

	private void restore(byte[] data) {
		try {
			design = BoardDesign.decode(data);
		} catch (IOException ignored) {
		}
		ensureLayer();
		if (selected() == null) deselect();
		version++;
	}

	boolean canUndo() {
		return !undo.isEmpty() && !live();
	}

	boolean canRedo() {
		return !redo.isEmpty() && !live();
	}

	void undo() {
		history(undo, redo);
	}

	void redo() {
		history(redo, undo);
	}

	private void history(Deque<byte[]> from, Deque<byte[]> to) {
		if (live() || from.isEmpty()) return;
		byte[] now = bytes(design);
		if (now == null) return;
		to.addLast(now);
		byte[] then = from.removeLast();
		coalesce = null;
		deselect();
		restore(then);
		touched(then);
	}

	int cost() {
		return BoardDesign.pigmentCost(baseline, design);
	}

	/** The server accepted the design: it becomes the clean state. */
	void saved(String author) {
		design.author = author;
		baseline = design.copy();
		saved = bytes(baseline);
		dirty = false;
		version++;
	}

	void discard() {
		edit(null, () -> design = baseline.copy());
		ensureLayer();
		deselect();
	}

	/** Peels every piece of tape on the current layer, so paint sprayed later covers that area again. */
	void untape() {
		Layer l = layer();
		edit(null, () -> design.add(l, new Mark(Tool.UNTAPE, 0, 0, 1, 255, 0, "", new int[] {0, 0})));
	}

	/** Whether the current layer has tape still stuck down. */
	boolean taped() {
		List<Mark> marks = layer().marks;
		for (int i = marks.size() - 1; i >= 0; i--) {
			if (marks.get(i).tool() == Tool.UNTAPE) return false;
			if (marks.get(i).tool() == Tool.TAPE) return true;
		}
		return false;
	}

	void title(String value) {
		edit("title", () -> design.title = value);
	}

	void addLayer() {
		int above = layer + 1;
		int n = layers().size() + 1;
		if (edit(
				null,
				() -> {
					if (design.layers.size() >= BoardDesign.MAX_LAYERS) throw new IllegalStateException("capacity");
					design.layers.add(above, new Layer(layerName.apply(n), surface));
				})) {
			layer = above;
			deselect();
		}
	}

	void removeLayer(int index) {
		if (layers().size() <= 1) {
			notice.accept("last_layer");
			return;
		}
		if (edit(null, () -> design.layers.remove(index))) {
			if (layer >= index) layer--;
			layer = Math.max(0, layer);
			deselect();
			ensureLayer();
		}
	}

	/** Swaps a layer with its neighbour on this surface; up means drawn later, on top. */
	void moveLayer(int index, boolean up) {
		List<Integer> own = layers();
		int at = own.indexOf(index), other = at + (up ? 1 : -1);
		if (at < 0 || other < 0 || other >= own.size()) return;
		int target = own.get(other);
		if (edit(null, () -> Collections.swap(design.layers, index, target))) {
			if (layer == index) layer = target;
			else if (layer == target) layer = index;
			deselect();
		}
	}

	void toggleVisible(int index) {
		edit(null, () -> design.layers.get(index).visible ^= true);
		if (selected() == null) deselect();
	}

	void toggleLock(int index) {
		edit(null, () -> design.layers.get(index).locked ^= true);
		if (selLayer == index) deselect();
	}

	void rename(int index, String name) {
		edit("rename" + index, () -> design.layers.get(index).name = name);
	}

	void layerOpacity(int index, int value) {
		edit("layer_opacity" + index, () -> design.layers.get(index).opacity = BoardDesign.clamp(value, 0, 255));
	}

	void base(int c) {
		int s = surface;
		edit("base" + s, () -> design.base[s] = c | 0xff000000);
	}

	void edge(int c) {
		edit("edge", () -> design.edge = c | 0xff000000);
	}

	void binding(int c) {
		edit("binding", () -> design.binding = c | 0xff000000);
	}

	void finish(Finish f) {
		edit(null, () -> design.finish = f);
	}

	/** Copying goes to the other face; mirroring goes to the other ski, or a board's other face. */
	int copyTarget(boolean mirror) {
		return mirror && !board ? surface ^ 2 : surface ^ 1;
	}

	void copyFace(boolean mirror) {
		int from = surface, target = copyTarget(mirror);
		edit(
				null,
				() -> {
					List<Layer> copies = new ArrayList<>();
					for (Layer l : design.layers)
						if (l.surface == from) {
							Layer next = new Layer(l.name, target);
							next.visible = l.visible;
							next.opacity = l.opacity;
							next.locked = l.locked;
							for (Mark m : l.marks) next.marks.add(mirror ? mirror(m, true, false) : m);
							copies.add(next);
						}
					design.layers.removeIf(l -> l.surface == target);
					design.layers.addAll(copies);
					design.base[target] = design.base[from];
				});
		ensureLayer();
	}

	/** Ready-made looks, each added as its own layer above the current one. */
	void preset(int kind) {
		int above = layer + 1;
		if (edit(
				null,
				() -> {
					if (design.layers.size() >= BoardDesign.MAX_LAYERS) throw new IllegalStateException("capacity");
					Layer l = new Layer(layerName.apply(layers().size() + 1), surface);
					design.layers.add(above, l);
					for (Mark m : preset(kind, board)) design.add(l, m);
				})) {
			layer = above;
			deselect();
		}
	}

	static List<Mark> preset(int kind, boolean board) {
		return List.of(
				new Mark(Tool.GRADIENT,
						kind == 0 ? 0xff203c5b : kind == 1 ? 0xffe44d5c : 0xff172b53,
						kind == 0 ? 0xff8ed9d5 : kind == 1 ? 0xffffc051 : 0xff27e6ac,
						1, 255, 0, "", new int[] {0, 0, 127, 511}),
				new Mark(Tool.STENCIL, 0xfff1fafb, 0, board ? 50 : 22, 220, kind == 1 ? 25 : 0,
						kind == 0 ? "mountain" : kind == 1 ? "stripes" : "wave", new int[] {64, 230}),
				new Mark(Tool.TEXT, 0xfff1fafb, 0, 16, 255, 0, "SKI", new int[] {64, 400}));
	}

	/** A one-layer design of {@code marks} on a clear base, for previews of presets and stencils. */
	static BoardDesign sample(List<Mark> marks, int surface, int base) {
		BoardDesign d = new BoardDesign();
		d.layers.clear();
		Layer l = new Layer("", surface);
		l.marks.addAll(marks);
		d.layers.add(l);
		d.base[surface] = base;
		return d;
	}

	static boolean onBoard(int x, int y, boolean board) {
		return BoardRaster.inside(x, y, board);
	}
}
