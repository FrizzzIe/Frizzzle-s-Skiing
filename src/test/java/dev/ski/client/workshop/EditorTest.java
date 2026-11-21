package dev.ski.client.workshop;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.client.workshop.Editor.Mode;
import dev.ski.core.workshop.BoardDesign;
import dev.ski.core.workshop.BoardDesign.*;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class EditorTest {
	private static Editor editor() {
		BoardDesign d = new BoardDesign();
		Editor e = new Editor(d, d.copy(), true);
		e.surface = 0;
		e.ensureLayer();
		return e;
	}

	private static void paint(Editor e, int... xy) {
		assertTrue(e.stroke(xy[0], xy[1]));
		for (int i = 2; i < xy.length; i += 2) e.drag(xy[i], xy[i + 1], false);
		e.finish();
	}

	@Test
	void aStrokeIsOneUndoStepAndMarksTheDesignUnsaved() {
		Editor e = editor();
		assertFalse(e.dirty);
		e.mode(Mode.BRUSH);
		paint(e, 30, 100, 40, 110, 50, 120);
		assertTrue(e.dirty);
		assertEquals(1, e.layer().marks.size());
		assertEquals(6, e.layer().marks.getFirst().points().length);
		e.undo();
		assertEquals(0, e.layer().marks.size());
		assertFalse(e.dirty);
		e.redo();
		assertEquals(1, e.layer().marks.size());
	}

	@Test
	void selectingAMarkSwitchesToItsLayerAndSkipsLockedOnes() {
		Editor e = editor();
		int bottom = e.layer;
		e.mode(Mode.BRUSH);
		paint(e, 60, 200, 70, 200);
		e.addLayer();
		int top = e.layer;
		assertNotEquals(bottom, top);
		paint(e, 60, 200, 70, 200);
		e.chooseLayer(bottom);
		e.mode(Mode.SELECT);
		int[] hit = e.pick(65, 200, 1);
		assertArrayEquals(new int[] {top, 0}, hit);
		e.select(hit[0], hit[1]);
		assertEquals(top, e.layer);
		e.toggleLock(top);
		assertArrayEquals(new int[] {bottom, 0}, e.pick(65, 200, 1));
	}

	@Test
	void draggingASelectionMovesItInOneUndoStep() {
		Editor e = editor();
		e.mode(Mode.BRUSH);
		paint(e, 20, 100, 30, 100);
		Mark before = e.layer().marks.getFirst();
		e.mode(Mode.SELECT);
		e.select(e.layer, 0);
		assertTrue(e.grab());
		e.transform(2, 3, 1, 0);
		e.transform(5, -4, 1, 0);
		e.release();
		assertArrayEquals(before.moved(5, -4, 1, 0).points(), e.layer().marks.getFirst().points());
		e.undo();
		assertArrayEquals(before.points(), e.layer().marks.getFirst().points());
		// Only the original stroke is left to undo.
		assertEquals(1, e.undo.size());
	}

	@Test
	void theEyedropperHandsBackTheToolInUse() {
		Editor e = editor();
		e.mode(Mode.SPRAY);
		e.mode(Mode.EYEDROPPER);
		e.picked(0xff123456);
		assertEquals(Mode.SPRAY, e.mode);
		assertEquals(0xff123456, e.primary);
		assertEquals(0xff123456, e.recent.getFirst());
	}

	@Test
	void placedTextStaysSelectedSoTypingEditsIt() {
		Editor e = editor();
		e.mode(Mode.TEXT);
		e.text("SNOW");
		assertTrue(e.stroke(64, 120));
		e.finish();
		Mark placed = e.selected();
		assertNotNull(placed);
		assertEquals("SNOW", placed.text());
		e.text("SNOWY");
		assertEquals("SNOWY", e.selected().text());
		assertEquals(1, e.layer().marks.size());
		// Clicking elsewhere places a fresh mark instead of moving the old one.
		e.deselect();
		e.text("SKI");
		assertTrue(e.stroke(64, 300));
		e.finish();
		assertEquals(2, e.layer().marks.size());
	}

	@Test
	void sliderDragsMergeIntoOneStepUntilSealed() {
		Editor e = editor();
		e.mode(Mode.BRUSH);
		paint(e, 20, 100, 30, 100);
		e.mode(Mode.SELECT);
		e.select(e.layer, 0);
		int steps = e.undo.size();
		for (int v = 200; v >= 100; v -= 20) e.opacity(v);
		assertEquals(steps + 1, e.undo.size());
		e.seal();
		e.opacity(50);
		assertEquals(steps + 2, e.undo.size());
	}

	@Test
	void lockedLayersRefuseNewPaint() {
		Editor e = editor();
		List<String> notices = new ArrayList<>();
		e.notice = notices::add;
		e.toggleLock(e.layer);
		e.mode(Mode.BRUSH);
		assertFalse(e.stroke(40, 40));
		assertEquals(List.of("locked"), notices);
		assertEquals(0, e.layer().marks.size());
	}
}
