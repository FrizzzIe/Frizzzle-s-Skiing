package dev.ski.paint;

import dev.ski.paint.BoardDesign.*;

import java.util.*;

/**
 * Deterministic painting shared by previews and board textures. All compositing uses straight ARGB.
 */
public final class BoardRaster {
    private static final int W = BoardDesign.WIDTH, H = BoardDesign.HEIGHT;

    public interface Lettering {
        int[] render(String text, int size);
    }

    /** Clients supply Minecraft's bundled font raster, so lettering is independent of OS fonts. */
    public static Lettering lettering;

    private BoardRaster() {}

    public static boolean inside(int x, int y, boolean board) {
        if (x < 0 || x >= W || y < 0 || y >= H) return false;
        double z = (board ? -15 : -17) + 30.0 * y / (H - 1), a = Math.abs(z);
        double shoulder = board ? 11.5 : z < 0 ? 15.2 : 11.2, tip = board ? 15 : z < 0 ? 17 : 13;
        double waist = board ? 3.2 : 1.35, wide = board ? 3.65 : z < 0 ? 1.65 : 1.5;
        double width;
        if (a <= shoulder) {
            double t = a / shoulder;
            width = waist + (wide - waist) * (2 * t * t - t * t * t * t);
        } else {
            double t = Math.min(1, (a - shoulder) / (tip - shoulder));
            width = wide * Math.sqrt(Math.max(0, 1 - t * t));
        }
        return Math.abs(x + 0.5 - W / 2.0) <= width / (board ? 3.65 : 1.65) * W / 2;
    }

    public static int[] render(BoardDesign d, int surface, boolean board) {
        int[] result = new int[W * H];
        Arrays.fill(result, d.base[surface]);
        boolean[] outline = new boolean[W * H];
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) outline[x + y * W] = !inside(x, y, board);
        for (Layer layer : d.layers) {
            if (layer.surface != surface || !layer.visible || layer.opacity == 0) continue;
            int[] pixels = new int[W * H];
            boolean[] mask = outline.clone();
            for (Mark m : layer.marks) paint(pixels, mask, m, result, outline);
            for (int i = 0; i < result.length; i++)
                result[i] = blend(result[i], pixels[i], layer.opacity);
        }
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                int i = x + y * W;
                if (!inside(x, y, board)) result[i] = 0;
                else if (d.finish == Finish.METALLIC)
                    result[i] = tint(result[i], ((x * 47 + y * 13) & 7) - 3);
                else if (d.finish == Finish.WOOD)
                    result[i] =
                            tint(result[i], (int) (5 * Math.sin(x * 0.45 + Math.sin(y * 0.04))));
                else if (d.finish == Finish.GLOSS)
                    result[i] =
                            tint(
                                    result[i],
                                    (int)
                                            (18
                                                    * Math.exp(
                                                            -Math.pow(
                                                                    (x
                                                                                    - 30
                                                                                    - Math.sin(
                                                                                                    y
                                                                                                            * 0.012)
                                                                                            * 7)
                                                                            / 9.0,
                                                                    2))));
            }
        return result;
    }

    private static int tint(int c, int t) {
        return 0xff000000
                | BoardDesign.clamp((c >> 16 & 255) + t, 0, 255) << 16
                | BoardDesign.clamp((c >> 8 & 255) + t, 0, 255) << 8
                | BoardDesign.clamp((c & 255) + t, 0, 255);
    }

    public static int blend(int under, int over, int opacity) {
        int a = (over >>> 24) * opacity / 255, ua = under >>> 24, weight = a * 255 + ua * (255 - a);
        if (weight == 0) return 0;
        int c = ((weight + 127) / 255) << 24;
        for (int s : new int[] {0, 8, 16})
            c |=
                    (((over >> s & 255) * a * 255
                                            + (under >> s & 255) * ua * (255 - a)
                                            + weight / 2)
                                    / weight)
                            << s;
        return c;
    }

    private static void put(
            int[] p, boolean[] mask, int x, int y, int color, int alpha, boolean erase) {
        if (x < 0 || y < 0 || x >= W || y >= H || alpha <= 0) return;
        int i = x + y * W;
        if (mask[i]) return;
        if (erase) p[i] = p[i] & 0xffffff | ((p[i] >>> 24) * (255 - alpha) / 255) << 24;
        else p[i] = blend(p[i], color | 0xff000000, alpha);
    }

    private static void dab(int[] p, boolean[] mask, Mark m, double cx, double cy, int seed) {
        int r = m.tool() == Tool.PEN ? Math.max(1, m.radius() / 2) : m.radius();
        boolean erase = m.tool() == Tool.ERASER,
                soft = m.tool() == Tool.SPRAY || m.tool() == Tool.BRUSH;
        for (int y = (int) cy - r; y <= cy + r; y++)
            for (int x = (int) cx - r; x <= cx + r; x++) {
                double dist = Math.hypot(x + 0.5 - cx, y + 0.5 - cy) / r;
                if (dist > 1) continue;
                int alpha = m.opacity();
                if (soft)
                    alpha = (int) (alpha * Math.pow(1 - dist, m.tool() == Tool.SPRAY ? 1.8 : 0.6));
                if (m.tool() == Tool.SPRAY) {
                    int noise = hash(x, y, seed);
                    alpha = alpha * (32 + (noise & 223)) / 255;
                }
                put(p, mask, x, y, m.color(), alpha, erase);
            }
    }

    private static int hash(int x, int y, int seed) {
        int n = x * 374761393 + y * 668265263 + seed * 1442695041;
        n = (n ^ (n >>> 13)) * 1274126177;
        return n ^ (n >>> 16);
    }

    private static void paint(int[] p, boolean[] mask, Mark m, int[] underlay, boolean[] outline) {
        int[] xy = m.points();
        int x = xy[0],
                y = xy[1],
                endX = xy.length > 2 ? xy[xy.length - 2] : x,
                endY = xy.length > 2 ? xy[xy.length - 1] : y;
        if (m.tool() == Tool.UNTAPE) {
            System.arraycopy(outline, 0, mask, 0, mask.length);
            return;
        }
        if (m.tool() == Tool.FILL) {
            flood(p, mask, x, y, m, underlay);
            return;
        }
        if (m.tool() == Tool.PEN
                || m.tool() == Tool.BRUSH
                || m.tool() == Tool.SPRAY
                || m.tool() == Tool.ERASER
                || m.tool() == Tool.LINE) {
            dab(p, mask, m, x, y, 0);
            for (int n = 2; n < xy.length; n += 2) {
                double dx = xy[n] - xy[n - 2],
                        dy = xy[n + 1] - xy[n - 1],
                        dist = Math.hypot(dx, dy);
                int count = Math.max(1, (int) Math.ceil(dist / Math.max(1, m.radius() * 0.3)));
                for (int i = 1; i <= count; i++)
                    dab(
                            p,
                            mask,
                            m,
                            xy[n - 2] + dx * i / count,
                            xy[n - 1] + dy * i / count,
                            n * 177 + i);
            }
            return;
        }
        int lowX = Math.max(0, Math.min(x, endX)),
                hiX = Math.min(W - 1, Math.max(x, endX)),
                lowY = Math.max(0, Math.min(y, endY)),
                hiY = Math.min(H - 1, Math.max(y, endY));
        if (m.tool() == Tool.RECTANGLE
                || m.tool() == Tool.ELLIPSE
                || m.tool() == Tool.TAPE
                || m.tool() == Tool.GRADIENT) {
            double cx = (x + endX) / 2.0,
                    cy = (y + endY) / 2.0,
                    hx = Math.max(0.5, Math.abs(x - endX) / 2.0),
                    hy = Math.max(0.5, Math.abs(y - endY) / 2.0),
                    a = Math.toRadians(m.angle()),
                    co = Math.cos(a),
                    si = Math.sin(a);
            int rx = (int) Math.ceil(hx * Math.abs(co) + hy * Math.abs(si)),
                    ry = (int) Math.ceil(hx * Math.abs(si) + hy * Math.abs(co));
            for (int yy = Math.max(0, (int) cy - ry); yy <= Math.min(H - 1, (int) cy + ry); yy++)
                for (int xx = Math.max(0, (int) cx - rx);
                        xx <= Math.min(W - 1, (int) cx + rx);
                        xx++) {
                    double u = ((xx - cx) * co + (yy - cy) * si + hx) / (2 * hx),
                            v = (-(xx - cx) * si + (yy - cy) * co + hy) / (2 * hy);
                    if (u < 0 || u > 1 || v < 0 || v > 1) continue;
                    if (m.tool() == Tool.ELLIPSE
                            && Math.pow(u * 2 - 1, 2) + Math.pow(v * 2 - 1, 2) > 1) continue;
                    if (m.tool() == Tool.TAPE) {
                        mask[xx + yy * W] = true;
                        continue;
                    }
                    int c = m.tool() == Tool.GRADIENT ? mix(m.color(), m.second(), v) : m.color();
                    put(p, mask, xx, yy, c, m.opacity(), false);
                }
            return;
        }
        if (m.tool() == Tool.TEXT) {
            text(p, mask, m);
            return;
        }
        if (m.tool() == Tool.STENCIL) {
            double angle = Math.toRadians(m.angle()), cos = Math.cos(angle), sin = Math.sin(angle);
            int r = m.radius(), ry = r * 2;
            for (int yy = Math.max(0, y - ry * 2); yy <= Math.min(H - 1, y + ry * 2); yy++)
                for (int xx = Math.max(0, x - ry * 2); xx <= Math.min(W - 1, x + ry * 2); xx++) {
                    double u = ((xx - x) * cos + (yy - y) * sin) / r,
                            v = (-(xx - x) * sin + (yy - y) * cos) / ry;
                    if (stencil(m.text(), u, v))
                        put(p, mask, xx, yy, m.color(), m.opacity(), false);
                }
        }
    }

    private static int mix(int a, int b, double t) {
        int c = 0xff000000;
        for (int s : new int[] {0, 8, 16})
            c |= (int) ((a >> s & 255) * (1 - t) + (b >> s & 255) * t) << s;
        return c;
    }

    private static boolean stencil(String name, double u, double v) {
        if (Math.abs(u) > 1 || Math.abs(v) > 1) return false;
        return switch (name) {
            case "lightning" ->
                    v < 0
                            ? u > -0.1 - v * 0.55 && u < 0.45 - v * 0.2
                            : u > -0.45 - v * 0.2 && u < 0.1 - v * 0.55;
            case "mountain" -> v > Math.abs(u) * 1.7 - 0.75 && v < 0.8;
            case "snowflake" ->
                    Math.abs(u) < 0.08
                            || Math.abs(v) < 0.045
                            || Math.abs(u - v) < 0.08
                            || Math.abs(u + v) < 0.08;
            case "checker" -> (((int) ((u + 1) * 4) + (int) ((v + 1) * 8)) & 1) == 0;
            case "stripes" -> ((int) ((u + v + 2) * 5) & 1) == 0;
            case "wave" -> Math.abs(v - Math.sin(u * 5) * 0.5) < 0.12;
            case "heart" -> Math.pow(u * u + v * v - 0.65, 3) - u * u * v * v * v < 0;
            default -> {
                double theta = Math.atan2(v, u);
                yield Math.hypot(u, v) < 0.52 + 0.3 * Math.cos(theta * 5);
            }
        };
    }

    private static void flood(int[] p, boolean[] mask, int x, int y, Mark m, int[] underlay) {
        if (x < 0 || x >= W || y < 0 || y >= H || mask[x + y * W]) return;
        int target = blend(underlay[x + y * W], p[x + y * W], 255);
        boolean[] seen = new boolean[p.length];
        int[] queue = new int[p.length];
        int head = 0, tail = 0;
        queue[tail++] = x + y * W;
        seen[x + y * W] = true;
        while (head < tail) {
            int i = queue[head++];
            if (mask[i] || blend(underlay[i], p[i], 255) != target) continue;
            put(p, mask, i % W, i / W, m.color(), m.opacity(), false);
            for (int n :
                    new int[] {
                        i % W > 0 ? i - 1 : -1,
                        i % W < W - 1 ? i + 1 : -1,
                        i >= W ? i - W : -1,
                        i < p.length - W ? i + W : -1
                    })
                if (n >= 0 && !seen[n]) {
                    seen[n] = true;
                    queue[tail++] = n;
                }
        }
    }

    private static void text(int[] p, boolean[] mask, Mark m) {
        if (lettering == null || m.text().isEmpty()) return;
        int[] glyph = lettering.render(m.text(), m.radius());
        if (glyph.length < 2) return;
        int width = glyph[0], height = glyph[1], cx = m.points()[0], cy = m.points()[1];
        double a = Math.toRadians(m.angle()), co = Math.cos(a), si = Math.sin(a);
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++) {
                int alpha = glyph[2 + x + y * width] >>> 24;
                if (alpha != 0)
                    put(
                            p,
                            mask,
                            (int) Math.round(cx + (x - width / 2.0) * co - (y - height / 2.0) * si),
                            (int) Math.round(cy + (x - width / 2.0) * si + (y - height / 2.0) * co),
                            m.color(),
                            alpha * m.opacity() / 255,
                            false);
            }
    }
}
