package dev.ski.client;

import dev.ski.paint.BoardRaster;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipInputStream;

/** Uses the same bundled Unifont bitmap on every client, including Chinese lettering. */
final class BoardLettering {
    private static final Map<Integer, byte[]> GLYPHS = new HashMap<>();
    private static boolean loaded;

    static void reset() {
        GLYPHS.clear();
        loaded = false;
        BoardRaster.lettering = BoardLettering::render;
    }

    private static void load() {
        loaded = true;
        try (var resource =
                        Minecraft.getInstance()
                                .getResourceManager()
                                .open(ResourceLocation.withDefaultNamespace("font/unifont.zip"));
                var zip = new ZipInputStream(resource)) {
            java.util.zip.ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.getName().endsWith(".hex")) continue;
                BufferedReader reader =
                        new BufferedReader(new InputStreamReader(zip, StandardCharsets.US_ASCII));
                String line;
                while ((line = reader.readLine()) != null) {
                    int split = line.indexOf(':');
                    if (split < 1) continue;
                    if (!line.substring(0, split).matches("[0-9A-Fa-f]{4,6}")) continue;
                    int cp = Integer.parseInt(line.substring(0, split), 16);
                    String hex = line.substring(split + 1);
                    if (hex.length() < 32 || hex.length() > 128) continue;
                    GLYPHS.put(cp, HexFormat.of().parseHex(hex));
                }
            }
        } catch (IOException | IllegalArgumentException ex) {
            org.slf4j.LoggerFactory.getLogger("ski").warn("Could not load board lettering", ex);
        }
    }

    private static int glyphWidth(byte[] glyph) {
        return glyph == null ? 8 : glyph.length / 2;
    }

    static int[] render(String text, int size) {
        if (!loaded) load();
        int[] cps = text.codePoints().toArray();
        int natural = 0;
        for (int cp : cps) natural += glyphWidth(GLYPHS.get(cp)) + 1;
        int height = Math.max(4, Math.min(128, size)),
                width = Math.max(1, Math.min(4096, (int) Math.ceil(natural * height / 16.0)));
        int[] result = new int[2 + width * height];
        result[0] = width;
        result[1] = height;
        int offset = 0;
        for (int cp : cps) {
            byte[] glyph = GLYPHS.get(cp);
            int gw = glyphWidth(glyph);
            for (int y = 0; y < height; y++)
                for (int x = 0; x < (int) Math.ceil(gw * height / 16.0); x++) {
                    int sourceX = Math.min(gw - 1, x * 16 / height),
                            sourceY = y * 16 / height,
                            destX = offset + x;
                    if (destX >= width) continue;
                    boolean on =
                            glyph == null
                                    ? sourceX == 0
                                            || sourceX == gw - 1
                                            || sourceY == 0
                                            || sourceY == 15
                                    : (glyph[sourceY * (gw / 8) + sourceX / 8]
                                                    & (128 >> (sourceX & 7)))
                                            != 0;
                    if (on) result[2 + destX + y * width] = 0xffffffff;
                }
            offset += (int) Math.ceil((gw + 1) * height / 16.0);
        }
        return result;
    }
}
