package dev.ski.client;

import java.util.function.Predicate;

import org.jetbrains.annotations.Nullable;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.ski.Ski;
import dev.ski.SkiMapAskPayload;
import dev.ski.SkiMapPayload;
import dev.ski.SkiRoute;
import dev.ski.SkiState;
import dev.ski.SkiTerrain;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * The map that a skier has of the country: a small one of what is around them in the corner of the screen,
 * and one to look over and pick out a place to go to on, for which see {@link SkiMapScreen}. It shows what a
 * way is found by, how high the ground is and what is on it, and is made by the server, which has more of the
 * country than is near the player and can tell what the rest will be; or, where there is no server that
 * would, out of what the client has before it.
 */
public final class SkiMap {
	/** Opens the map. */
	public static final KeyMapping MAP = new KeyMapping("key.ski.map", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M, SkiClient.KEYS);

	/** The side of the small map on the screen, how far it is from the edges, how far down it is put to be out of the way of what else is in that corner, and how much of the screen there is to a block on it. */
	private static final int SMALL = 96, MARGIN = 6, BELOW = 52;
	private static final double SMALL_ZOOM = 0.5;
	/**
	 * What a skier has kept of the speed of the way down is shown as a bar that fills, as wide as the small map
	 * and this far under it, or in its place if there is none: how high it is, its colour, and the least of it
	 * that is shown at all.
	 */
	private static final int KEPT_UNDER = 4, KEPT_HIGH = 3, KEPT = 0xFFA8DCFF;
	private static final float KEPT_LEAST = 0.01F;
	/** The cells that the small map is made in, in blocks, and how many of them there are from its middle to its side. */
	private static final int NEAR_SCALE = 2, NEAR_HALF = 96;
	/** Another is had when the player has gone this far from the middle of it, in blocks; and after this many ticks, or this many where it is only of what the client had before it. */
	private static final int MOVED = 80, STALE = 1200, STALE_SEEN = 100;
	/** How many ticks there are at the least from asking for a map to asking for another, and after how many one that has not come is given up. */
	private static final int AGAIN = 10, GIVEN_UP = 100;

	/** What has not been seen, water, and what is mixed into the colour of ground that has trees on it, and how much of it. */
	private static final int UNSEEN = 0x20252B, WATER = 0x3F6FA8, TREES = 0x244D31;
	private static final float WOODED = 0.6F;
	/** How light flat ground is, how much lighter for each block that it rises to the south and the east for a block along, and the least and the most that it gets. */
	private static final float LIT = 0.86F, LIGHTER = 0.4F, DARKEST = 0.5F, LIGHTEST = 1.12F;
	/** How much of its light ground keeps along a line of one height. */
	private static final float LINE = 0.8F;
	/** The colours of the frame of the small map, of what is behind the map, and of what goes around the things marked on it. */
	static final int FRAME = 0xC0101418, BEHIND = 0xFF000000 | UNSEEN, AROUND = 0xB0000000;
	private static final int FLAG = 0xFFE02828, POLE = 0xFF202020, SELF = 0xFFFFFFFF;
	/** There is this much of the screen to a stretch of the way as it is drawn, and it is this wide. */
	private static final double STRETCH = 3;
	private static final float WIDE_WAY = 1, WIDE_AROUND = 1.8F;

	/** Set by the loader: asks the server for a map, and says whether there is a server to ask that would make one. */
	@Nullable
	public static Predicate<SkiMapAskPayload> ask;

	/** The map of what is near the player, and the one that is looked over. */
	static final Sheet NEAR = new Sheet("near"), WIDE = new Sheet("wide");
	/** The one that the server has been asked for and has not sent, what was asked of it, and for how many ticks. */
	@Nullable
	private static Sheet waiting;
	@Nullable
	private static SkiMapAskPayload pending;
	private static int waited;
	/** How many ticks ago a map was last asked for, and whether the last was made by the server. */
	private static int sinceAsked = AGAIN;
	private static boolean served = true;
	/** The world that the maps are of. */
	@Nullable
	private static Level level;

	private SkiMap() {
	}

	/** A map as it was had, and as it is drawn. */
	static final class Sheet {
		private final ResourceLocation id;
		@Nullable
		private SkiMapPayload map;
		/** What is wanted in place of it, and what was asked for that it is. */
		@Nullable
		private SkiMapAskPayload wanted, had;
		private int age;

		private Sheet(String name) {
			id = Ski.id("map/" + name);
		}

		/** What it is of, if there is anything of it yet. */
		@Nullable
		SkiMapAskPayload had() {
			return had;
		}

		@Nullable
		SkiMapAskPayload wanted() {
			return wanted;
		}

		/** How many ticks ago it was had. */
		int age() {
			return age;
		}

		/** Another is to be had in place of it, as soon as may be, or none if nothing is said. */
		void want(@Nullable SkiMapAskPayload asked) {
			wanted = asked;
		}

		private void have(SkiMapPayload map, SkiMapAskPayload asked) {
			this.map = map;
			had = asked;
			age = 0;
			if (asked.equals(wanted)) {
				wanted = null;
			}
			DynamicTexture texture = new DynamicTexture(drawn(map));
			texture.setFilter(true, false);
			// In place of the last, which is done with.
			Minecraft.getInstance().getTextureManager().register(id, texture);
		}

		private void clear() {
			if (map != null) {
				Minecraft.getInstance().getTextureManager().release(id);
			}
			map = null;
			wanted = null;
			had = null;
		}

		/** How high the ground is at a place, or NaN where the map does not say. */
		float height(double x, double z) {
			if (map == null) {
				return Float.NaN;
			}
			int cellX = Math.floorDiv(Mth.floor(x) - map.fromX(), map.scale()), cellZ = Math.floorDiv(Mth.floor(z) - map.fromZ(), map.scale());
			return cellX < 0 || cellZ < 0 || cellX >= map.side() || cellZ >= map.side() || !map.seen(cellX + cellZ * map.side()) ? Float.NaN : map.height(cellX + cellZ * map.side());
		}
	}

	/** Called each tick for the player of this client. */
	static void tick(Player player) {
		Minecraft minecraft = Minecraft.getInstance();
		while (MAP.consumeClick()) {
			if (minecraft.screen == null) {
				minecraft.setScreen(new SkiMapScreen());
			}
		}
		if (level != player.level()) {
			// The maps were of the world that was left.
			level = player.level();
			NEAR.clear();
			WIDE.clear();
			waiting = null;
		}
		NEAR.age++;
		WIDE.age++;
		if (wanted(player) && NEAR.wanted == null && (NEAR.had == null || NEAR.age > (served ? STALE : STALE_SEEN)
				|| Math.max(Math.abs(player.getBlockX() - NEAR.had.x()), Math.abs(player.getBlockZ() - NEAR.had.z())) > MOVED)) {
			NEAR.want(new SkiMapAskPayload(player.getBlockX(), player.getBlockZ(), NEAR_SCALE, NEAR_HALF));
		}
		sinceAsked++;
		if (waiting != null && ++waited > GIVEN_UP) {
			waiting = null;
		}
		// One at a time, and the one that is being looked at first.
		Sheet sheet = WIDE.wanted != null ? WIDE : NEAR.wanted != null ? NEAR : null;
		if (waiting != null || sinceAsked < AGAIN || sheet == null) {
			return;
		}
		sinceAsked = 0;
		SkiMapAskPayload asked = sheet.wanted;
		served = ask != null && ask.test(asked);
		if (served) {
			waiting = sheet;
			pending = asked;
			waited = 0;
		} else {
			sheet.have(SkiMapPayload.seen(player.level(), asked), asked);
		}
	}

	/** Whether the last map was made by the server, and not out of what the client had before it. */
	static boolean served() {
		return served;
	}

	/** Had from the server: the map that it was asked for. */
	public static void had(SkiMapPayload map) {
		Sheet sheet = waiting;
		if (sheet == null || pending == null || map.scale() != pending.scale() || map.side() != 2 * pending.half() + 1) {
			return;
		}
		waiting = null;
		sheet.have(map, pending);
	}

	/** Whether the player is one to have a map of what is around them kept up. */
	private static boolean wanted(Player player) {
		return SkiConfig.minimap && (SkiState.able(player) || SkiGuide.going());
	}

	/** The colour of ground with something on it, as red, green and blue. */
	private static int colour(SkiTerrain.Surface surface) {
		return switch (surface) {
			case SNOW -> 0xEEF2F6;
			case POWDER -> 0xDCE7F4;
			case ICE -> 0x9CCBEA;
			case GRASS -> 0x6FA354;
			case NONE -> 0x8A8378;
		};
	}

	/**
	 * The picture of a map, a dot of it to a cell: in the colour of what is there, lit from the north and the
	 * west so that the lie of the land shows, and with lines along it at heights so far apart.
	 */
	private static NativeImage drawn(SkiMapPayload map) {
		int side = map.side(), scale = map.scale(), every = scale <= 2 ? 8 : scale <= 8 ? 16 : 32;
		NativeImage image = new NativeImage(side, side, false);
		for (int z = 0; z < side; z++) {
			for (int x = 0; x < side; x++) {
				int cell = x + z * side;
				if (!map.seen(cell)) {
					image.setPixelRGBA(x, z, 0xFF000000 | (UNSEEN & 0xFF) << 16 | UNSEEN & 0xFF00 | UNSEEN >> 16);
					continue;
				}
				int colour = map.wet(cell) ? WATER : colour(map.surface(cell));
				float red = colour >> 16, green = colour >> 8 & 0xFF, blue = colour & 0xFF, light = 1;
				if (map.trees(cell)) {
					red = Mth.lerp(WOODED, red, TREES >> 16);
					green = Mth.lerp(WOODED, green, TREES >> 8 & 0xFF);
					blue = Mth.lerp(WOODED, blue, TREES & 0xFF);
				}
				if (!map.wet(cell)) {
					int west = x > 0 && map.seen(cell - 1) ? cell - 1 : cell, east = x < side - 1 && map.seen(cell + 1) ? cell + 1 : cell;
					int north = z > 0 && map.seen(cell - side) ? cell - side : cell, south = z < side - 1 && map.seen(cell + side) ? cell + side : cell;
					float risesEast = east == west ? 0 : (map.height(east) - map.height(west)) / ((east - west) * scale);
					float risesSouth = south == north ? 0 : (map.height(south) - map.height(north)) / ((south - north) / side * scale);
					light = Mth.clamp(LIT + LIGHTER * (risesEast + risesSouth), DARKEST, LIGHTEST);
					int high = Mth.floor(map.height(cell) / every);
					if (high != Mth.floor(map.height(east) / every) || high != Mth.floor(map.height(south) / every)) {
						light *= LINE;
					}
				}
				image.setPixelRGBA(x, z, 0xFF000000 | Math.min(255, (int) (blue * light)) << 16 | Math.min(255, (int) (green * light)) << 8 | Math.min(255, (int) (red * light)));
			}
		}
		return image;
	}

	/**
	 * Draws a map in a part of the screen, with a place in the middle of that and so much of the screen to a
	 * block; nothing, if there is nothing of it yet.
	 */
	static void draw(GuiGraphics graphics, Sheet sheet, int left, int top, int width, int height, double x, double z, double zoom) {
		SkiMapPayload map = sheet.map;
		if (map == null) {
			return;
		}
		graphics.enableScissor(left, top, left + width, top + height);
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(left + width / 2.0 + (map.fromX() - x) * zoom, top + height / 2.0 + (map.fromZ() - z) * zoom, 0);
		pose.scale((float) (map.scale() * zoom), (float) (map.scale() * zoom), 1);
		graphics.blit(sheet.id, 0, 0, 0, 0, map.side(), map.side(), map.side(), map.side());
		pose.popPose();
		graphics.disableScissor();
	}

	/** A line from one place on the screen to another, so wide to each side. */
	private static void line(GuiGraphics graphics, double fromX, double fromY, double toX, double toY, float wide, int colour) {
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(fromX, fromY, 0);
		pose.mulPose(Axis.ZP.rotation((float) Mth.atan2(toY - fromY, toX - fromX)));
		pose.scale((float) Math.hypot(toX - fromX, toY - fromY), wide, 1);
		graphics.fill(0, -1, 1, 1, colour);
		pose.popPose();
	}

	private static int solid(float[] colour) {
		return 0xFF000000 | (int) (colour[0] * 255) << 16 | (int) (colour[1] * 255) << 8 | (int) (colour[2] * 255);
	}

	/**
	 * Draws on a map that is drawn so what is left of the way that the player is shown, in the colours that it
	 * is marked in on the ground, and a flag at the place that it is to; which is put at the edge, if that is
	 * asked for, where the place is off the map.
	 */
	static void way(GuiGraphics graphics, int left, int top, int width, int height, double x, double z, double zoom, boolean edged) {
		double middleX = left + width / 2.0, middleY = top + height / 2.0;
		graphics.enableScissor(left, top, left + width, top + height);
		SkiRoute route = SkiGuide.route();
		if (route != null) {
			int by = Math.max(1, (int) Math.round(STRETCH / zoom)), from = Math.min(SkiGuide.at(), route.size - 1);
			// What goes around it first, and then the way over all of that.
			for (int pass = 0; pass < 2; pass++) {
				for (int i = from; i < route.size - 1; i += by) {
					int to = Math.min(route.size - 1, i + by);
					double fromX = middleX + (route.x[i] - x) * zoom, fromY = middleY + (route.z[i] - z) * zoom;
					double toX = middleX + (route.x[to] - x) * zoom, toY = middleY + (route.z[to] - z) * zoom;
					if (Math.max(fromX, toX) < left || Math.min(fromX, toX) > left + width || Math.max(fromY, toY) < top || Math.min(fromY, toY) > top + height) {
						continue;
					}
					line(graphics, fromX, fromY, toX, toY, pass == 0 ? WIDE_AROUND : WIDE_WAY, pass == 0 ? AROUND : solid(SkiGuide.colour(route, to)));
				}
			}
		}
		if (SkiGuide.bound()) {
			double flagX = middleX + (SkiGuide.thereX() - x) * zoom, flagY = middleY + (SkiGuide.thereZ() - z) * zoom;
			if (edged) {
				flagX = Mth.clamp(flagX, left + 2, left + width - 7);
				flagY = Mth.clamp(flagY, top + 10, top + height - 2);
			}
			int poleX = Mth.floor(flagX), poleY = Mth.floor(flagY);
			graphics.fill(poleX - 1, poleY - 10, poleX + 7, poleY + 1, AROUND);
			graphics.fill(poleX, poleY - 9, poleX + 1, poleY, POLE);
			graphics.fill(poleX + 1, poleY - 9, poleX + 6, poleY - 5, FLAG);
		}
		graphics.disableScissor();
	}

	/** Draws the player at a place on the screen, as a point that points the way they face. */
	static void self(GuiGraphics graphics, double x, double y, float yaw) {
		PoseStack pose = graphics.pose();
		pose.pushPose();
		pose.translate(x, y, 0);
		pose.mulPose(Axis.ZP.rotationDegrees(yaw + 180));
		for (int pass = 0; pass < 2; pass++) {
			pose.pushPose();
			pose.scale(pass == 0 ? 0.9F : 0.6F, pass == 0 ? 0.9F : 0.6F, 1);
			for (int row = 0; row < 10; row++) {
				graphics.fill(-row / 2 - 1, row - 6, row / 2 + 1, row - 5, pass == 0 ? AROUND | 0xFF000000 : SELF);
			}
			pose.popPose();
		}
		pose.popPose();
	}

	/** Draws the small map in the corner of the screen, for a player who is one to have it, and what a skier has kept. */
	public static void hud(GuiGraphics graphics, float partialTick) {
		Minecraft minecraft = Minecraft.getInstance();
		Player player = minecraft.player;
		if (player == null || minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen() || minecraft.screen instanceof SkiMapScreen) {
			return;
		}
		int left = graphics.guiWidth() - SMALL - MARGIN, top = MARGIN + (player.getActiveEffects().isEmpty() ? 0 : BELOW);
		if (wanted(player)) {
			double x = Mth.lerp(partialTick, player.xo, player.getX()), z = Mth.lerp(partialTick, player.zo, player.getZ());
			graphics.fill(left - 1, top - 1, left + SMALL + 1, top + SMALL + 1, FRAME);
			graphics.fill(left, top, left + SMALL, top + SMALL, BEHIND);
			draw(graphics, NEAR, left, top, SMALL, SMALL, x, z, SMALL_ZOOM);
			way(graphics, left, top, SMALL, SMALL, x, z, SMALL_ZOOM, true);
			self(graphics, left + SMALL / 2.0, top + SMALL / 2.0, player.getViewYRot(partialTick));
			top += SMALL + KEPT_UNDER;
		}
		float kept = SkiState.of(player).stored(partialTick);
		if (kept >= KEPT_LEAST) {
			graphics.fill(left - 1, top - 1, left + SMALL + 1, top + KEPT_HIGH + 1, FRAME);
			graphics.fill(left, top, left + Math.max(1, Math.round(SMALL * Math.min(1, kept))), top + KEPT_HIGH, KEPT);
		}
	}
}
