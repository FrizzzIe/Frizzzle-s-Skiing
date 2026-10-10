package dev.ski.paint;

import static dev.ski.paint.BoardDesignTest.mark;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.paint.BoardDesign.*;

import org.junit.jupiter.api.Test;

class BoardRasterTest {
    private static int at(int[] p, int x, int y) {
        return p[x + y * 128];
    }

    @Test
    void curvedBoardAndSkiSilhouettesAreClippedAtTheTips() {
        BoardDesign d = new BoardDesign();
        for (boolean board : new boolean[] {true, false}) {
            int[] p = BoardRaster.render(d, 0, board);
            assertEquals(0, at(p, 0, 0));
            assertEquals(0, at(p, 64, 511));
            assertEquals(d.base[0], at(p, 64, 256));
            assertEquals(0, at(p, 0, 256));
        }
        assertTrue(BoardRaster.inside(64, 100, true));
        assertFalse(BoardRaster.inside(-1, 100, true));
    }

    @Test
    void sprayIsReproducibleSoftAndAccumulatesWhileHeldStill() {
        BoardDesign d = new BoardDesign();
        d.base[0] = 0xff000000;
        Layer l = d.layers.get(0);
        l.marks.add(mark(Tool.SPRAY, 0xffffffff, 120, 64, 256));
        int[] once = BoardRaster.render(d, 0, true);
        assertArrayEquals(once, BoardRaster.render(d, 0, true));
        double inner = 0, outer = 0;
        int ni = 0, no = 0;
        for (int y = 244; y <= 268; y++)
            for (int x = 52; x <= 76; x++) {
                double distance = Math.hypot(x - 64, y - 256);
                if (distance < 3) {
                    inner += at(once, x, y) & 255;
                    ni++;
                } else if (distance > 9 && distance < 11) {
                    outer += at(once, x, y) & 255;
                    no++;
                }
            }
        assertTrue(
                inner / ni > outer / no,
                "Spray's average center density should exceed its feathered edge");
        l.marks.set(0, mark(Tool.SPRAY, 0xffffffff, 120, 64, 256, 64, 256, 64, 256));
        int[] held = BoardRaster.render(d, 0, true);
        assertTrue((at(held, 64, 256) & 255) > (at(once, 64, 256) & 255));
    }

    @Test
    void tapeProtectsAnAreaAndPeelingPreservesTheUnpaintedStripe() {
        BoardDesign d = new BoardDesign();
        Layer l = d.layers.get(0);
        l.marks.add(mark(Tool.TAPE, 0, 255, 50, 240, 78, 275));
        l.marks.add(mark(Tool.RECTANGLE, 0xffff0000, 255, 10, 220, 115, 295));
        l.marks.add(mark(Tool.UNTAPE, 0, 255, 0, 0));
        int[] p = BoardRaster.render(d, 0, true);
        assertEquals(d.base[0], at(p, 64, 256));
        assertEquals(0xffff0000, at(p, 30, 256));
        l.marks.add(mark(Tool.PEN, 0xff0000ff, 255, 64, 256));
        p = BoardRaster.render(d, 0, true);
        assertEquals(0xff0000ff, at(p, 64, 256));
        assertEquals(0, at(p, 0, 0));
    }

    @Test
    void erasingTheTopLayerRevealsLowerArtwork() {
        BoardDesign d = new BoardDesign();
        d.layers.get(0).marks.add(mark(Tool.RECTANGLE, 0xffff0000, 255, 0, 100, 127, 400));
        Layer top = new Layer("top", 0);
        d.layers.add(top);
        top.marks.add(mark(Tool.RECTANGLE, 0xff0000ff, 255, 0, 100, 127, 400));
        top.marks.add(mark(Tool.ERASER, 0, 255, 64, 256));
        int[] p = BoardRaster.render(d, 0, true);
        assertEquals(0xffff0000, at(p, 64, 256));
        assertEquals(0xff0000ff, at(p, 35, 256));
        top.visible = false;
        p = BoardRaster.render(d, 0, true);
        assertEquals(0xffff0000, at(p, 35, 256));
    }

    @Test
    void floodFillUsesTheVisibleArtworkAndDoesNotEscapeThroughClippedCorners() {
        BoardDesign d = new BoardDesign();
        d.base[0] = 0xffffffff;
        d.layers.get(0).marks.add(mark(Tool.LINE, 0xff000000, 255, 64, 0, 64, 511));
        Layer top = new Layer("fill", 0);
        d.layers.add(top);
        top.marks.add(mark(Tool.FILL, 0xffff0000, 255, 30, 256));
        int[] p = BoardRaster.render(d, 0, true);
        assertEquals(0xffff0000, at(p, 30, 256));
        assertEquals(0xffffffff, at(p, 98, 256));
        assertEquals(0xff000000, at(p, 64, 256));
    }

    @Test
    void gradientLayerOpacityAndSeparateSidesRemainIndependent() {
        BoardDesign d = new BoardDesign();
        d.base[0] = 0xff000000;
        Layer l = d.layers.get(0);
        l.opacity = 128;
        l.marks.add(
                new Mark(
                        Tool.GRADIENT,
                        0xffff0000,
                        0xff0000ff,
                        1,
                        255,
                        0,
                        "",
                        new int[] {0, 0, 127, 511}));
        int[] p = BoardRaster.render(d, 0, true);
        assertTrue((at(p, 64, 50) >> 16 & 255) > (at(p, 64, 50) & 255));
        assertTrue((at(p, 64, 460) & 255) > (at(p, 64, 460) >> 16 & 255));
        assertEquals(d.base[2], at(BoardRaster.render(d, 2, true), 64, 256));
        assertEquals(255, at(p, 64, 256) >>> 24);
    }

    @Test
    void stencilsRotateAndChineseTextCanBeRasterizedWithoutAnOperatingSystemFont() {
        BoardDesign d = new BoardDesign();
        Layer l = d.layers.get(0);
        l.marks.add(
                new Mark(
                        Tool.STENCIL,
                        0xffed5050,
                        0,
                        24,
                        255,
                        90,
                        "lightning",
                        new int[] {64, 256}));
        int[] a = BoardRaster.render(d, 0, true);
        assertTrue(java.util.Arrays.stream(a).anyMatch(c -> c == 0xffed5050));
        var old = BoardRaster.lettering;
        try {
            BoardRaster.lettering =
                    (text, size) -> {
                        assertEquals("雪", text);
                        return new int[] {1, 1, 0xffffffff};
                    };
            l.marks.add(new Mark(Tool.TEXT, 0xff00ff00, 0, 16, 255, 0, "雪", new int[] {64, 256}));
            assertEquals(0xff00ff00, at(BoardRaster.render(d, 0, true), 64, 256));
        } finally {
            BoardRaster.lettering = old;
        }
    }
}
