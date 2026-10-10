package dev.ski.client;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class BoardCanvasViewTest {
    private static void point(double x, double y, BoardCanvasView.Point actual) {
        assertEquals(x, actual.x(), 1.0E-9);
        assertEquals(y, actual.y(), 1.0E-9);
    }

    @Test
    void clockwiseRotationPutsTheNoseOnTheRightAndMapsHorizontalPaintingAlongTheBoard() {
        BoardCanvasView view = new BoardCanvasView(300, 200, 0.5, 1);
        point(428, 200, view.toScreen(64, 0));
        point(172, 200, view.toScreen(64, 512));
        point(64, 196, view.toDocument(330, 200));
        point(0, -60, view.toDocumentDelta(30, 0));
        point(40, 0, view.toDocumentDelta(0, 20));
    }

    @Test
    void counterclockwiseRotationPutsTheNoseOnTheLeftAndReversesTheDragMapping() {
        BoardCanvasView view = new BoardCanvasView(300, 200, 0.5, -1);
        point(172, 200, view.toScreen(64, 0));
        point(428, 200, view.toScreen(64, 512));
        point(0, 60, view.toDocumentDelta(30, 0));
        point(-40, 0, view.toDocumentDelta(0, 20));
    }

    @Test
    void allOrientationsPreserveEveryPixelAndTheOutsideOfTheBoard() {
        for (int turns = 0; turns < 4; turns++) {
            BoardCanvasView view = new BoardCanvasView(311.25, 177.75, 0.375, turns);
            for (int y = 0; y < 512; y++) {
                for (int x = 0; x < 128; x++) {
                    BoardCanvasView.Point screen = view.toScreen(x, y);
                    BoardCanvasView.Point picked = view.toDocument(screen.x(), screen.y());
                    assertEquals(x, (int) Math.floor(picked.x()));
                    assertEquals(y, (int) Math.floor(picked.y()));
                }
            }
            BoardCanvasView.Point outside = view.toScreen(-0.5, 256);
            assertTrue(view.toDocument(outside.x(), outside.y()).x() < 0);
        }
    }

    @Test
    void bothPortraitAndLandscapeFitEvenInASmallMinecraftGui() {
        for (int[] pane : new int[][] {{116, 51, 490, 313}, {116, 51, 170, 193}}) {
            for (int turns = 0; turns < 4; turns++) {
                BoardCanvasView view =
                        BoardCanvasView.fit(pane[0], pane[1], pane[2], pane[3], turns, 1, 0, 0);
                for (int x : new int[] {0, 128}) {
                    for (int y : new int[] {0, 512}) {
                        BoardCanvasView.Point screen = view.toScreen(x, y);
                        assertTrue(screen.x() >= pane[0] && screen.x() <= pane[2]);
                        assertTrue(screen.y() >= pane[1] && screen.y() <= pane[3]);
                    }
                }
            }
        }
        BoardCanvasView landscape = BoardCanvasView.fit(116, 51, 490, 313, 1, 1, 0, 0);
        assertEquals(350.0 / 512, landscape.scale());
    }

    @Test
    void zoomKeepsTheCursorOnTheSamePaintPixelAtEveryOrientation() {
        for (int turns = 0; turns < 4; turns++) {
            BoardCanvasView view = new BoardCanvasView(320, 180, 0.7, turns);
            BoardCanvasView.Point pixel = view.toDocument(361, 193);
            BoardCanvasView zoomed = view.rescaleAt(2.8, 361, 193);
            point(pixel.x(), pixel.y(), zoomed.toDocument(361, 193));
            point(361, 193, zoomed.toScreen(pixel.x(), pixel.y()));
            point(
                    197,
                    141,
                    new BoardCanvasView(320, 180, 0.7, turns)
                            .rescaleAt(2.8, 361, 193)
                            .toScreen(64, 256));
        }
    }

    @Test
    void draggingMarksUsesDocumentAxesAndRetainsFractionalScreenMotion() {
        BoardCanvasView view = new BoardCanvasView(300, 200, 0.8, 1);
        point(4, -6, view.toDocumentDelta(4.8, 3.2));
        point(4.8, 3.2, view.toScreenDelta(4, -6));
        // Consume only the rounded movement, keeping the remaining fraction for the next event.
        BoardCanvasView.Point delta = view.toDocumentDelta(0.56, 0.16);
        BoardCanvasView.Point consumed =
                view.toScreenDelta(Math.round(delta.x()), Math.round(delta.y()));
        point(0.2, 0.3, view.toDocumentDelta(0.56 - consumed.x(), 0.16 - consumed.y()));
    }
}
