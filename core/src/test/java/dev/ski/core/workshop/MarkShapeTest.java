package dev.ski.core.workshop;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.core.workshop.BoardDesign.*;

import org.junit.jupiter.api.Test;

class MarkShapeTest {
	private static Mark mark(Tool tool, int radius, int angle, String text, int... xy) {
		return new Mark(tool, 0xffffffff, 0xff000000, radius, 255, angle, text, xy);
	}

	@Test
	void strokesAreHitAlongTheirPathWithinTheBrushReach() {
		Mark brush = mark(Tool.BRUSH, 4, 0, "", 10, 10, 50, 10);
		assertTrue(MarkShape.hit(brush, 30, 13, 0));
		assertFalse(MarkShape.hit(brush, 30, 16, 0));
		assertTrue(MarkShape.hit(brush, 30, 16, 2));
		// A pen's radius is its width, so it reaches half as far.
		Mark pen = mark(Tool.PEN, 4, 0, "", 10, 10, 50, 10);
		assertFalse(MarkShape.hit(pen, 30, 13, 0));
		assertTrue(MarkShape.hit(pen, 30, 12, 0));
	}

	@Test
	void rotatedShapesAreHitInTheirOwnFrame() {
		Mark rect = mark(Tool.RECTANGLE, 1, 90, "", 40, 90, 80, 110);
		MarkShape.Box box = MarkShape.box(rect);
		assertEquals(60, box.cx());
		assertEquals(100, box.cy());
		// Turned a quarter, the 40×20 rectangle stands 20 wide and 40 tall.
		assertTrue(MarkShape.hit(rect, 60, 118, 0));
		assertFalse(MarkShape.hit(rect, 78, 100, 0));
	}

	@Test
	void pixelOperationsCannotBeSelected() {
		assertFalse(MarkShape.selectable(mark(Tool.FILL, 1, 0, "", 5, 5)));
		assertFalse(MarkShape.selectable(mark(Tool.ERASER, 6, 0, "", 5, 5, 9, 9)));
		assertFalse(MarkShape.selectable(mark(Tool.TAPE, 1, 0, "", 5, 5, 20, 20)));
		assertFalse(MarkShape.selectable(mark(Tool.TEXT, 16, 0, "", 5, 5)));
		assertTrue(MarkShape.selectable(mark(Tool.STENCIL, 16, 0, "star", 5, 5)));
	}

	@Test
	void stencilsAreTwiceAsTallAsWide() {
		MarkShape.Box box = MarkShape.box(mark(Tool.STENCIL, 10, 0, "star", 64, 200));
		assertEquals(10, box.hx());
		assertEquals(20, box.hy());
		assertTrue(box.contains(64, 219, 0));
		assertFalse(box.contains(75, 200, 0));
	}
}
