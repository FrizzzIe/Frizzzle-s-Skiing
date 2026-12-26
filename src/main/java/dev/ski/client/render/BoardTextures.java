package dev.ski.client.render;

import com.mojang.blaze3d.platform.NativeImage;

import dev.ski.Ski;
import dev.ski.client.workshop.BoardLettering;
import dev.ski.core.workshop.BoardDesign;
import dev.ski.core.workshop.BoardRaster;
import dev.ski.rider.Gear;
import dev.ski.rider.GearItem;
import dev.ski.workshop.DesignData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.WeakHashMap;

/**
 * Bounded, fixed-slot content-addressed texture pool. Fixed {@link ResourceLocation} slots are
 * registered once and overwritten in-place via {@link DynamicTexture#upload()}, preventing
 * unbounded {@code TextureManager.prefixRegister} key leaks and per-eviction GL/NativeImage churn.
 */
public final class BoardTextures {
	public static final int WIDTH = 512, HEIGHT = 1024;
	private static final int LIMIT = 24;
	private static final LinkedHashMap<String, Slot> CACHE = new LinkedHashMap<>(32, 0.75F, true);
	private static final WeakHashMap<ItemStack, Key> KEYS = new WeakHashMap<>();
	private static final Slot[] SLOTS = new Slot[LIMIT];
	private static int frame;

	private record Key(net.minecraft.world.item.component.CustomData data, String digest) {}

	private static final class Slot {
		final ResourceLocation location;
		final DynamicTexture texture;
		String key;
		int lastUsedFrame;

		Slot(int index) {
			this.location = Ski.id("dynamic/board_slot_" + index);
			this.texture = new DynamicTexture(WIDTH, HEIGHT, false);
		}
	}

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
		boolean board = stack.getItem() instanceof GearItem item && item.gear == Gear.BOARD;
		var customData = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
		if (customData == null || !customData.contains(DesignData.DRAWING))
			return board ? GearModel.BOARD : GearModel.TEXTURE;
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
		Slot found = CACHE.get(key);
		if (found != null) {
			found.lastUsedFrame = frame;
			return found.location;
		}
		try {
			if (data == null) data = DesignData.bytes(stack);
			BoardDesign d = BoardDesign.decode(data);
			int s = board ? 0 : side * 2;
			int[] top = BoardRaster.render(d, s, board),
					bottom = BoardRaster.render(d, s + 1, board);
			Slot slot = acquireSlot();
			composeAtlas(slot.texture.getPixels(), d, board, side, top, bottom);
			slot.texture.upload();
			slot.key = key;
			slot.lastUsedFrame = frame;
			CACHE.put(key, slot);
			return slot.location;
		} catch (IOException ex) {
			return board ? GearModel.BOARD : GearModel.TEXTURE;
		}
	}

	/**
	 * Composites a board or ski side's rendered top/bottom surfaces, edge color, and tinted
	 * bindings into an existing {@value #WIDTH}×{@value #HEIGHT} {@link NativeImage} atlas in-place.
	 */
	public static void composeAtlas(
			NativeImage atlas,
			BoardDesign d,
			boolean board,
			int side,
			int[] top,
			int[] bottom) throws IOException {
		NativeImage base = base(board);
		int bw = base.getWidth(), bh = base.getHeight();
		for (int y = 0; y < HEIGHT; y++) {
			int by = y * bh / HEIGHT;
			for (int x = 0; x < WIDTH; x++) {
				atlas.setPixelRGBA(x, y, base.getPixelRGBA(x * bw / WIDTH, by));
			}
		}
		int s = board ? 0 : side * 2;
		int baseTop = d.base[s], baseBottom = d.base[s + 1];
		for (int y = 0; y < BoardDesign.HEIGHT; y++) {
			int row = y * BoardDesign.WIDTH;
			for (int x = 0; x < BoardDesign.WIDTH; x++) {
				// Opaque outside the outline prevents dark fringes under shader filtering.
				int tp = top[x + row], bp = bottom[x + row];
				atlas.setPixelRGBA(x, y, abgr(tp == 0 ? baseTop : tp));
				atlas.setPixelRGBA(x + 128, y, abgr(bp == 0 ? baseBottom : bp));
			}
		}
		int edgeAbgr = abgr(d.edge);
		for (int y = 250; y < 270; y++)
			for (int x = 370; x < 400; x++) atlas.setPixelRGBA(x, y, edgeAbgr);
		int tint = d.binding;
		int tr = tint >> 16 & 255, tg = tint >> 8 & 255, tb = tint & 255;
		int bindY0 = (board ? 36 : 40) * 16, bindX1 = (board ? 22 : 9) * 8;
		for (int y = bindY0; y < 48 * 16; y++)
			for (int x = 0; x < bindX1; x++) {
				int c = atlas.getPixelRGBA(x, y),
						brightness =
								Math.max(25, ((c & 255) + (c >> 8 & 255) + (c >> 16 & 255)) / 3);
				int rgb =
						0xff000000
								| Math.min(255, tr * brightness / 180) << 16
								| Math.min(255, tg * brightness / 180) << 8
								| Math.min(255, tb * brightness / 180);
				atlas.setPixelRGBA(x, y, abgr(rgb));
			}
	}

	private static Slot acquireSlot() {
		for (int i = 0; i < LIMIT; i++) {
			Slot s = SLOTS[i];
			if (s == null) {
				s = SLOTS[i] = new Slot(i);
				Minecraft.getInstance().getTextureManager().register(s.location, s.texture);
				return s;
			}
			if (s.key == null) return s;
		}
		// Prefer evicting the least-recently-used slot not already bound in the current frame.
		Slot victim = null;
		for (Slot candidate : CACHE.values()) {
			if (victim == null) victim = candidate;
			if (candidate.lastUsedFrame != frame) {
				victim = candidate;
				break;
			}
		}
		if (victim != null && victim.key != null) {
			CACHE.remove(victim.key);
			victim.key = null;
			return victim;
		}
		return SLOTS[0];
	}

	private static NativeImage base(boolean board) throws IOException {
		NativeImage image = board ? boardBase : skiBase;
		if (image == null) {
			try (var in =
					Minecraft.getInstance()
							.getResourceManager()
							.open(board ? GearModel.BOARD : GearModel.TEXTURE)) {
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
		frame++;
	}

	public static void clear() {
		var manager = Minecraft.getInstance().getTextureManager();
		for (int i = 0; i < SLOTS.length; i++) {
			if (SLOTS[i] != null) {
				manager.release(SLOTS[i].location);
				SLOTS[i] = null;
			}
		}
		CACHE.clear();
		KEYS.clear();
		if (skiBase != null) skiBase.close();
		if (boardBase != null) boardBase.close();
		skiBase = boardBase = null;
		BoardLettering.reset();
	}
}
