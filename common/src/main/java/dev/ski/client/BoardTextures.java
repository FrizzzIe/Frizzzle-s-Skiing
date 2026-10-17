package dev.ski.client;

import com.mojang.blaze3d.platform.NativeImage;

import dev.ski.*;
import dev.ski.paint.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.security.*;
import java.util.*;

/** Bounded, content-addressed texture cache; only saved drawing changes allocate a new texture. */
public final class BoardTextures {
    private static final int WIDTH = 512, HEIGHT = 1024, LIMIT = 24;
    private static final LinkedHashMap<String, ResourceLocation> CACHE =
            new LinkedHashMap<>(32, 0.75F, true);
    private static final WeakHashMap<ItemStack, Key> KEYS = new WeakHashMap<>();
    private static final List<ResourceLocation> RETIRED = new ArrayList<>();

    private record Key(net.minecraft.world.item.component.CustomData data, String digest) {}

    private static NativeImage skiBase, boardBase;

    private BoardTextures() {}

    public static boolean custom(ItemStack stack) {
        var data = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return data != null && data.contains(DesignData.DRAWING);
    }

    public static RenderType type(ItemStack stack, int side) {
        return RenderType.entityCutoutNoCull(texture(stack, side));
    }

    public static ResourceLocation texture(ItemStack stack, int side) {
        boolean board = stack.getItem() instanceof SkisItem item && item.gear == SkiGear.BOARD;
        var customData = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (customData == null || !customData.contains(DesignData.DRAWING))
            return board ? SkiModel.BOARD : SkiModel.TEXTURE;
        byte[] data = null;
        String key;
        try {
            Key known = KEYS.get(stack);
            if (known == null || known.data != customData) {
                data = DesignData.bytes(stack);
                known =
                        new Key(
                                customData,
                                HexFormat.of()
                                        .formatHex(
                                                MessageDigest.getInstance("SHA-256").digest(data)));
                KEYS.put(stack, known);
            }
            key = known.digest + "_" + (board ? "board" : side);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
        ResourceLocation found = CACHE.get(key);
        if (found != null) return found;
        try {
            if (data == null) data = DesignData.bytes(stack);
            BoardDesign d = BoardDesign.decode(data);
            NativeImage base = base(board), atlas = new NativeImage(WIDTH, HEIGHT, false);
            for (int y = 0; y < HEIGHT; y++)
                for (int x = 0; x < WIDTH; x++)
                    atlas.setPixelRGBA(
                            x,
                            y,
                            base.getPixelRGBA(
                                    x * base.getWidth() / WIDTH, y * base.getHeight() / HEIGHT));
            int s = board ? 0 : side * 2;
            int[] top = BoardRaster.render(d, s, board),
                    bottom = BoardRaster.render(d, s + 1, board);
            for (int y = 0; y < BoardDesign.HEIGHT; y++)
                for (int x = 0; x < BoardDesign.WIDTH; x++) {
                    // Opaque outside the outline prevents dark fringes under shader filtering.
                    atlas.setPixelRGBA(
                            x, y, abgr(top[x + y * 128] == 0 ? d.base[s] : top[x + y * 128]));
                    atlas.setPixelRGBA(
                            x + 128,
                            y,
                            abgr(bottom[x + y * 128] == 0 ? d.base[s + 1] : bottom[x + y * 128]));
                }
            for (int y = 250; y < 270; y++)
                for (int x = 370; x < 400; x++) atlas.setPixelRGBA(x, y, abgr(d.edge));
            for (int y = (board ? 36 : 40) * 16; y < 48 * 16; y++)
                for (int x = 0; x < (board ? 22 : 9) * 8; x++) {
                    int c = atlas.getPixelRGBA(x, y),
                            brightness =
                                    Math.max(
                                            25, ((c & 255) + (c >> 8 & 255) + (c >> 16 & 255)) / 3);
                    int tint = d.binding;
                    int rgb =
                            0xff000000
                                    | Math.min(255, (tint >> 16 & 255) * brightness / 180) << 16
                                    | Math.min(255, (tint >> 8 & 255) * brightness / 180) << 8
                                    | Math.min(255, (tint & 255) * brightness / 180);
                    atlas.setPixelRGBA(x, y, abgr(rgb));
                }
            ResourceLocation location =
                    Minecraft.getInstance()
                            .getTextureManager()
                            .register("ski_board_" + key, new DynamicTexture(atlas));
            CACHE.put(key, location);
            while (CACHE.size() > LIMIT) {
                var entry = CACHE.entrySet().iterator();
                var evicted = entry.next();
                RETIRED.add(evicted.getValue());
                entry.remove();
            }
            return location;
        } catch (IOException ex) {
            return board ? SkiModel.BOARD : SkiModel.TEXTURE;
        }
    }

    private static NativeImage base(boolean board) throws IOException {
        NativeImage image = board ? boardBase : skiBase;
        if (image == null) {
            try (var in =
                    Minecraft.getInstance()
                            .getResourceManager()
                            .open(board ? SkiModel.BOARD : SkiModel.TEXTURE)) {
                image = NativeImage.read(in);
            }
            if (board) boardBase = image;
            else skiBase = image;
        }
        return image;
    }

    public static int abgr(int argb) {
        return argb & 0xff00ff00 | (argb & 0xff) << 16 | argb >> 16 & 255;
    }

    public static void beginFrame() {
        for (ResourceLocation location : RETIRED)
            Minecraft.getInstance().getTextureManager().release(location);
        RETIRED.clear();
    }

    public static void clear() {
        beginFrame();
        for (ResourceLocation location : CACHE.values())
            Minecraft.getInstance().getTextureManager().release(location);
        CACHE.clear();
        KEYS.clear();
        if (skiBase != null) skiBase.close();
        if (boardBase != null) boardBase.close();
        skiBase = boardBase = null;
        BoardLettering.reset();
    }
}
