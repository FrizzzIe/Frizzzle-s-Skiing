package dev.ski.paint;

import static org.junit.jupiter.api.Assertions.*;

import dev.ski.paint.BoardDesign.*;

import org.junit.jupiter.api.Test;

import java.io.*;
import java.util.*;
import java.util.zip.DeflaterOutputStream;

class BoardDesignTest {
    static Mark mark(Tool tool, int color, int opacity, int... xy) {
        return new Mark(tool, color, 0xff224466, 12, opacity, 0, "", xy);
    }

    @Test
    void drawingRoundTripRetainsEditableLayersChineseAndAllSurfaces() throws Exception {
        BoardDesign d = new BoardDesign();
        d.title = "雪山与星星";
        d.author = "frizzzle";
        d.finish = Finish.METALLIC;
        for (int s = 0; s < 4; s++) {
            Layer l = d.layers.get(s);
            l.name = "涂装 " + s;
            l.locked = s == 2;
            l.visible = s != 3;
            l.opacity = 170;
            l.marks.add(
                    new Mark(
                            Tool.TEXT,
                            0xff50cccc,
                            0xff123456,
                            20,
                            190,
                            45,
                            "你好 MC",
                            new int[] {64, 256}));
        }
        byte[] encoded = d.encode();
        BoardDesign decoded = BoardDesign.decode(encoded);
        assertArrayEquals(encoded, decoded.encode());
        assertEquals("你好 MC", decoded.layers.get(0).marks.get(0).text());
        assertTrue(decoded.layers.get(2).locked);
        assertFalse(decoded.layers.get(3).visible);
        decoded.layers.get(0).marks.clear();
        assertEquals(1, d.layers.get(0).marks.size());
    }

    @Test
    void truncatedAndBombAndUnknownFormatsAreRejected() throws Exception {
        byte[] good = new BoardDesign().encode();
        assertThrows(
                IOException.class, () -> BoardDesign.decode(Arrays.copyOf(good, good.length / 2)));
        assertThrows(
                IOException.class, () -> BoardDesign.decode(new byte[BoardDesign.MAX_BYTES + 1]));
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (var zip = new DeflaterOutputStream(packed)) {
            zip.write(new byte[BoardDesign.MAX_RAW + 1]);
        }
        assertThrows(IOException.class, () -> BoardDesign.decode(packed.toByteArray()));
        packed.reset();
        try (var zip = new DeflaterOutputStream(packed)) {
            zip.write(new byte[] {0, 0, 0, 0});
        }
        byte[] wrong = packed.toByteArray();
        assertThrows(IOException.class, () -> BoardDesign.decode(wrong));
    }

    @Test
    void lockedLayersAndExpensiveAdversarialPathsAreBounded() {
        BoardDesign d = new BoardDesign();
        d.layers.get(0).locked = true;
        assertThrows(
                IllegalStateException.class,
                () -> d.add(d.layers.get(0), mark(Tool.PEN, 0xff000000, 255, 10, 10)));
        d.layers.get(0).locked = false;
        int[] path = new int[2048];
        for (int i = 0; i < path.length; i += 2) {
            path[i] = i % 4 == 0 ? -512 : 640;
            path[i + 1] = i % 4 == 0 ? -512 : 1024;
        }
        d.add(d.layers.get(0), new Mark(Tool.SPRAY, 0xff000000, 0, 128, 255, 0, "", path));
        assertThrows(IOException.class, d::encode);
        assertThrows(
                IllegalArgumentException.class,
                () -> d.add(d.layers.get(0), mark(Tool.PEN, 0xff000000, 255, 99999, 0)));
    }

    @Test
    void rotatingAndScalingAPathTransformsTheActualShape() {
        Mark line = mark(Tool.LINE, 0xff000000, 255, 40, 200, 80, 200);
        Mark changed = line.moved(3, 5, 2, 90);
        assertArrayEquals(new int[] {63, 165, 63, 245}, changed.points());
        assertEquals(24, changed.radius());
        assertArrayEquals(new int[] {40, 200, 80, 200}, line.points());
    }

    @Test
    void portableBlueprintCostsPaintOnlyForNewVisualWork() {
        BoardDesign old = new BoardDesign(), next = old.copy();
        assertEquals(0, WorkshopMenu.pigmentCost(old, next));
        next.title = "新名字";
        next.layers.get(0).name = "图层";
        assertEquals(0, WorkshopMenu.pigmentCost(old, next));
        next.add(next.layers.get(0), mark(Tool.BRUSH, 0xffff0000, 255, 64, 256));
        assertEquals(1, WorkshopMenu.pigmentCost(old, next));
        old = next.copy();
        next.layers.get(0).visible = false;
        assertEquals(0, WorkshopMenu.pigmentCost(old, next));
        next.layers.get(0).marks.set(0, next.layers.get(0).marks.get(0).moved(10, 0, 1, 0));
        assertEquals(1, WorkshopMenu.pigmentCost(old, next));
    }
}
