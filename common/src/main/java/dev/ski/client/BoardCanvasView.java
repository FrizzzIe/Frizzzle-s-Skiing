package dev.ski.client;

import dev.ski.paint.BoardDesign;

/** Shared view transform for painting, picking, and dragging a rotated board. */
record BoardCanvasView(double centerX, double centerY, double scale, int quarterTurns) {
    record Point(double x, double y) {}

    BoardCanvasView {
        quarterTurns = Math.floorMod(quarterTurns, 4);
    }

    static BoardCanvasView fit(
            double left,
            double top,
            double right,
            double bottom,
            int turns,
            double zoom,
            double panX,
            double panY) {
        boolean horizontal = Math.floorMod(turns, 2) == 1;
        double width = horizontal ? BoardDesign.HEIGHT : BoardDesign.WIDTH;
        double height = horizontal ? BoardDesign.WIDTH : BoardDesign.HEIGHT;
        double scale =
                Math.max(0.05, Math.min((right - left - 24) / width, (bottom - top - 16) / height))
                        * zoom;
        return new BoardCanvasView(
                (left + right) / 2 + panX, (top + bottom) / 2 + panY, scale, turns);
    }

    Point toScreen(double x, double y) {
        Point delta = toScreenDelta(x - BoardDesign.WIDTH / 2.0, y - BoardDesign.HEIGHT / 2.0);
        return new Point(centerX + delta.x, centerY + delta.y);
    }

    Point toDocument(double x, double y) {
        Point delta = toDocumentDelta(x - centerX, y - centerY);
        return new Point(delta.x + BoardDesign.WIDTH / 2.0, delta.y + BoardDesign.HEIGHT / 2.0);
    }

    Point toScreenDelta(double x, double y) {
        Point rotated = rotate(x, y, quarterTurns);
        return new Point(rotated.x * scale, rotated.y * scale);
    }

    Point toDocumentDelta(double x, double y) {
        return rotate(x / scale, y / scale, -quarterTurns);
    }

    BoardCanvasView rescaleAt(double newScale, double x, double y) {
        double ratio = newScale / scale;
        return new BoardCanvasView(
                x + (centerX - x) * ratio, y + (centerY - y) * ratio, newScale, quarterTurns);
    }

    private static Point rotate(double x, double y, int turns) {
        // Exact quarter turns avoid selecting the adjacent pixel at integer boundaries.
        return switch (Math.floorMod(turns, 4)) {
            case 1 -> new Point(-y, x);
            case 2 -> new Point(-x, -y);
            case 3 -> new Point(y, -x);
            default -> new Point(x, y);
        };
    }
}
