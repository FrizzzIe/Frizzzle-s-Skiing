package dev.ski.paint;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/**
 * A portable, bounded drawing document. Coordinates are canvas pixels, independent of the renderer.
 */
public final class BoardDesign {
    public static final int WIDTH = 128, HEIGHT = 512, MAX_BYTES = 196608, MAX_RAW = 1048576;
    public static final int MAX_LAYERS = 32, MAX_MARKS = 4096, MAX_POINTS = 32768;

    public enum Tool {
        PEN,
        BRUSH,
        SPRAY,
        ERASER,
        FILL,
        GRADIENT,
        LINE,
        RECTANGLE,
        ELLIPSE,
        STENCIL,
        TEXT,
        TAPE,
        UNTAPE
    }

    public enum Finish {
        MATTE,
        GLOSS,
        METALLIC,
        WOOD
    }

    public static final class Layer {
        public String name;
        public final int surface;
        public boolean visible = true, locked;
        public int opacity = 255;
        public final List<Mark> marks = new ArrayList<>();

        public Layer(String name, int surface) {
            this.name = name;
            this.surface = surface;
        }
    }

    public record Mark(
            Tool tool,
            int color,
            int second,
            int radius,
            int opacity,
            int angle,
            String text,
            int[] points) {
        public Mark {
            points = points.clone();
        }

        public Mark moved(int dx, int dy, double scale, int rotation) {
            int[] p = points.clone();
            double cx = 0, cy = 0;
            for (int i = 0; i < p.length; i += 2) {
                cx += p[i];
                cy += p[i + 1];
            }
            cx /= p.length / 2;
            cy /= p.length / 2;
            boolean path =
                    tool == Tool.PEN
                            || tool == Tool.BRUSH
                            || tool == Tool.SPRAY
                            || tool == Tool.ERASER
                            || tool == Tool.LINE;
            double a = Math.toRadians(rotation), co = Math.cos(a), si = Math.sin(a);
            for (int i = 0; i < p.length; i += 2) {
                double x = (p[i] - cx) * scale, y = (p[i + 1] - cy) * scale;
                p[i] = clamp((int) Math.round(cx + dx + (path ? x * co - y * si : x)), -512, 640);
                p[i + 1] =
                        clamp((int) Math.round(cy + dy + (path ? x * si + y * co : y)), -512, 1024);
            }
            return new Mark(
                    tool,
                    color,
                    second,
                    clamp((int) Math.round(radius * scale), 1, 128),
                    opacity,
                    Math.floorMod(angle + rotation, 360),
                    text,
                    p);
        }
    }

    public String title = "", author = "";
    public final int[] base = {0xffe9f1f4, 0xff172734, 0xffe9f1f4, 0xff172734};
    public int edge = 0xff8997a1, binding = 0xff263745;
    public Finish finish = Finish.MATTE;
    public final List<Layer> layers = new ArrayList<>();

    public BoardDesign() {
        for (int s = 0; s < 4; s++) layers.add(new Layer("1", s));
    }

    public static int clamp(int n, int min, int max) {
        return Math.max(min, Math.min(max, n));
    }

    public int marks() {
        return layers.stream().mapToInt(l -> l.marks.size()).sum();
    }

    public int points() {
        return layers.stream()
                .flatMap(l -> l.marks.stream())
                .mapToInt(m -> m.points.length / 2)
                .sum();
    }

    public BoardDesign copy() {
        try {
            return decode(encode());
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public void add(Layer layer, Mark mark) {
        if (layer.locked) throw new IllegalStateException("locked");
        if (marks() >= MAX_MARKS || points() + mark.points.length / 2 > MAX_POINTS)
            throw new IllegalStateException("capacity");
        validateMark(mark);
        layer.marks.add(mark);
    }

    public static void validateMark(Mark m) {
        if (m.tool == null
                || m.radius < 1
                || m.radius > 128
                || m.opacity < 1
                || m.opacity > 255
                || m.angle < 0
                || m.angle > 359
                || m.text == null
                || m.text.length() > 96
                || m.points.length < 2
                || m.points.length > 2048
                || (m.points.length & 1) != 0) throw new IllegalArgumentException("Invalid mark");
        for (int i = 0; i < m.points.length; i++)
            if (m.points[i] < -512 || m.points[i] > ((i & 1) == 0 ? 640 : 1024))
                throw new IllegalArgumentException("Invalid coordinate");
    }

    public byte[] encode() throws IOException {
        if (layers.isEmpty()
                || layers.size() > MAX_LAYERS
                || marks() > MAX_MARKS
                || points() > MAX_POINTS
                || title.length() > 64
                || author.length() > 64) throw new IOException("Design capacity exceeded");
        validateWork();
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(raw)) {
            out.writeInt(0x534b4931);
            out.writeUTF(title);
            out.writeUTF(author);
            for (int c : base) out.writeInt(c);
            out.writeInt(edge);
            out.writeInt(binding);
            out.writeByte(finish.ordinal());
            out.writeByte(layers.size());
            for (Layer l : layers) {
                if (l.surface < 0
                        || l.surface > 3
                        || l.name.length() > 32
                        || l.opacity < 0
                        || l.opacity > 255) throw new IOException("Invalid layer");
                out.writeUTF(l.name);
                out.writeByte(l.surface);
                out.writeBoolean(l.visible);
                out.writeBoolean(l.locked);
                out.writeByte(l.opacity);
                out.writeShort(l.marks.size());
                for (Mark m : l.marks) {
                    validateMark(m);
                    out.writeByte(m.tool.ordinal());
                    out.writeInt(m.color);
                    out.writeInt(m.second);
                    out.writeByte(m.radius);
                    out.writeByte(m.opacity);
                    out.writeShort(m.angle);
                    out.writeUTF(m.text);
                    out.writeShort(m.points.length / 2);
                    for (int p : m.points) out.writeShort(p);
                }
            }
        }
        if (raw.size() > MAX_RAW) throw new IOException("Design capacity exceeded");
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (DeflaterOutputStream zip = new DeflaterOutputStream(packed)) {
            raw.writeTo(zip);
        }
        if (packed.size() > MAX_BYTES) throw new IOException("Design capacity exceeded");
        return packed.toByteArray();
    }

    public static BoardDesign decode(byte[] packed) throws IOException {
        if (packed.length == 0 || packed.length > MAX_BYTES)
            throw new IOException("Invalid design size");
        byte[] raw;
        try (InputStream zip = new InflaterInputStream(new ByteArrayInputStream(packed))) {
            raw = zip.readNBytes(MAX_RAW + 1);
            if (raw.length > MAX_RAW) throw new IOException("Expanded design too large");
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw))) {
            if (in.readInt() != 0x534b4931) throw new IOException("Unknown design version");
            BoardDesign d = new BoardDesign();
            d.layers.clear();
            d.title = text(in, 64);
            d.author = text(in, 64);
            for (int i = 0; i < 4; i++) d.base[i] = in.readInt() | 0xff000000;
            d.edge = in.readInt() | 0xff000000;
            d.binding = in.readInt() | 0xff000000;
            d.finish = Finish.values()[in.readUnsignedByte()];
            int count = in.readUnsignedByte(), marks = 0, points = 0;
            if (count < 1 || count > MAX_LAYERS) throw new IOException("Invalid layer count");
            for (int i = 0; i < count; i++) {
                Layer l = new Layer(text(in, 32), in.readUnsignedByte());
                if (l.surface > 3) throw new IOException("Invalid surface");
                l.visible = in.readBoolean();
                l.locked = in.readBoolean();
                l.opacity = in.readUnsignedByte();
                int n = in.readUnsignedShort();
                marks += n;
                if (marks > MAX_MARKS) throw new IOException("Too many marks");
                for (int j = 0; j < n; j++) {
                    Tool tool = Tool.values()[in.readUnsignedByte()];
                    int color = in.readInt(),
                            second = in.readInt(),
                            radius = in.readUnsignedByte(),
                            opacity = in.readUnsignedByte(),
                            angle = in.readUnsignedShort();
                    String text = text(in, 96);
                    int p = in.readUnsignedShort();
                    points += p;
                    if (p < 1 || p > 1024 || points > MAX_POINTS)
                        throw new IOException("Too many points");
                    int[] xy = new int[p * 2];
                    for (int k = 0; k < xy.length; k++) xy[k] = in.readShort();
                    Mark m = new Mark(tool, color, second, radius, opacity, angle, text, xy);
                    validateMark(m);
                    l.marks.add(m);
                }
                d.layers.add(l);
            }
            if (in.available() != 0) throw new IOException("Trailing design data");
            d.validateWork();
            return d;
        } catch (IllegalArgumentException | IndexOutOfBoundsException ex) {
            throw new IOException("Invalid drawing document", ex);
        }
    }

    private static String text(DataInputStream in, int length) throws IOException {
        String s = in.readUTF();
        if (s.length() > length || s.codePoints().anyMatch(c -> Character.isISOControl(c)))
            throw new IOException("Invalid text");
        return s;
    }

    /** Bounds raster work as well as byte size, including deliberately long or stationary paths. */
    private void validateWork() throws IOException {
        long work = 0;
        for (Layer l : layers)
            for (Mark m : l.marks) {
                int r = m.tool == Tool.PEN ? Math.max(1, m.radius / 2) : m.radius;
                switch (m.tool) {
                    case PEN, BRUSH, SPRAY, ERASER, LINE -> {
                        long dabs = 1;
                        for (int i = 2; i < m.points.length; i += 2)
                            dabs +=
                                    Math.max(
                                            1,
                                            (long)
                                                    Math.ceil(
                                                            Math.hypot(
                                                                            m.points[i]
                                                                                    - m.points[
                                                                                            i - 2],
                                                                            m.points[i + 1]
                                                                                    - m.points[
                                                                                            i - 1])
                                                                    / Math.max(1, r * 0.3)));
                        work += dabs * (2L * r + 1) * (2L * r + 1);
                    }
                    case STENCIL -> work += Math.min(128L * 512, 64L * r * r);
                    case TEXT ->
                            work += Math.min(4096, Math.max(1, m.text.length()) * (long) r) * r;
                    default -> work += 128L * 512;
                }
                if (work > 24000000) throw new IOException("Design raster capacity exceeded");
            }
    }
}
