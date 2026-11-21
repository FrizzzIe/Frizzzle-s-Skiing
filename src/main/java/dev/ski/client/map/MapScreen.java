package dev.ski.client.map;

import java.util.ArrayList;
import java.util.List;

import dev.ski.core.route.Route;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import dev.ski.client.config.ClientConfig;
import dev.ski.client.guide.RouteGuide;
import dev.ski.network.MapAskPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/**
 * The map to look over: dragged about and looked at from nearer and further off, and a place on it picked out
 * for {@link RouteGuide} to show the way to. The game goes on behind it.
 */
public class MapScreen extends Screen {
	/** How much of the screen there can be to a block, and which of those there is at first. */
	private static final double[] ZOOMS = {0.0125, 0.025, 0.05, 0.125, 0.25, 0.5, 1, 2, 4};
	private static final int ZOOM = 6;
	/** A map is asked for that is this many times as wide as the screen at the least, where it can be had so. */
	private static final double WIDER = 1;
	/** And another in place of one that does not cover what is looked at, once that is this many of its cells from the middle of it. */
	private static final int OFF = 48;
	/** One that is only of what the client had before it is made again after this many ticks. */
	private static final int STALE = 100;
	/** The map is not to be dragged further than this from the player, in blocks: the server makes no map of what is. */
	private static final int FURTHEST = MapAskPayload.FURTHEST - 4096;
	/** The mouse may go this far with a button held and still be taken to have picked a place and not dragged the map. */
	private static final double PICKED = 3;
	private static final int WHITE = 0xFFFFFF, GREY = 0xC8C8C8, LINE = 11;
	/** How wide each of the buttons is that the kind of way to be shown is picked by, how far apart they are, and what the one that is picked is marked in. */
	private static final int WAY = 80, WAY_GAP = 2, WAY_PICKED = 0xFFFFE070;
	/** Remember the display choice when reopening the map during this client session. */
	private static MapRaster.Mode mode = MapRaster.Mode.ELEVATION;
	private Button modeButton;
	private final Button[] wayButtons = new Button[Route.Mode.values().length];

	/** The place that is in the middle of the screen, and which of {@link #ZOOMS} it is looked at by. */
	private double x, z;
	private int zoom = ZOOM;
	private boolean placed, held;
	/** How far the mouse has gone since its button was pressed. */
	private double dragged;

	public MapScreen() {
		super(Component.translatable("screen.ski.map"));
	}

	double zoom() {
		return ZOOMS[zoom];
	}

	@Override
	protected void init() {
		MapHud.WIDE.mode(mode);
		modeButton = addRenderableWidget(Button.builder(modeText(), button -> toggleMode())
				.bounds(Math.max(6, width - 126), 6, 120, 20).build());
		// Along the bottom, over what is said of the mouse: one for each kind of way that there is.
		Route.Mode[] ways = Route.Mode.values();
		int left = (width - ways.length * WAY - (ways.length - 1) * WAY_GAP) / 2;
		for (int i = 0; i < ways.length; i++) {
			Route.Mode way = ways[i];
			wayButtons[i] = addRenderableWidget(Button.builder(wayText(way), button -> pick(way))
					.bounds(left + i * (WAY + WAY_GAP), height - LINE - 31, WAY, 20)
					.tooltip(Tooltip.create(Component.translatable("option.ski.route_mode." + way.key() + ".note"))).build());
		}
		Player player = minecraft.player;
		if (!placed && player != null) {
			x = player.getX();
			z = player.getZ();
			placed = true;
		}
	}

	private Component modeText() {
		return Component.translatable(mode == MapRaster.Mode.ELEVATION ? "screen.ski.map.mode.elevation" : "screen.ski.map.mode.surface");
	}

	private void toggleMode() {
		mode = mode == MapRaster.Mode.ELEVATION ? MapRaster.Mode.SURFACE : MapRaster.Mode.ELEVATION;
		MapHud.WIDE.mode(mode);
		modeButton.setMessage(modeText());
	}

	private static Component wayText(Route.Mode way) {
		return Component.translatable("option.ski.route_mode." + way.key()).withStyle(way == ClientConfig.routeMode ? ChatFormatting.YELLOW : ChatFormatting.WHITE);
	}

	/** The kind of way that is shown from now on, and kept as what is set: {@link RouteGuide} looks again for one that it shows, to where that goes. */
	private void pick(Route.Mode way) {
		if (way == ClientConfig.routeMode) {
			return;
		}
		ClientConfig.routeMode = way;
		ClientConfig.save();
		Route.Mode[] ways = Route.Mode.values();
		for (int i = 0; i < ways.length; i++) {
			wayButtons[i].setMessage(wayText(ways[i]));
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void removed() {
		MapHud.WIDE.want(null);
	}

	/** Whether a map that was asked for so is the one to draw what is looked at now from. */
	private boolean does(@Nullable MapAskPayload asked, int scale) {
		if (asked == null || asked.scale() != scale) {
			return false;
		}
		double reach = asked.half() * scale, offX = Math.abs(x - asked.x()), offZ = Math.abs(z - asked.z()), size = ZOOMS[zoom];
		return offX + width / 2.0 / size <= reach && offZ + height / 2.0 / size <= reach || Math.max(offX, offZ) <= OFF * scale;
	}

	@Override
	public void tick() {
		Player player = minecraft.player;
		if (player == null) {
			return;
		}
		x = Mth.clamp(x, player.getX() - FURTHEST, player.getX() + FURTHEST);
		z = Mth.clamp(z, player.getZ() - FURTHEST, player.getZ() + FURTHEST);
		// In cells as small as will do for a map that is wider than the screen.
		int scale = 1;
		while (scale < MapAskPayload.SCALE_MOST && 2 * MapAskPayload.HALF_MOST * scale * ZOOMS[zoom] < WIDER * Math.max(width, height)) {
			scale *= 2;
		}
		MapHud.Sheet sheet = MapHud.WIDE;
		if (!does(sheet.wanted(), scale) && (!does(sheet.had(), scale) || sheet.wanted() == null && !MapHud.served() && sheet.age() > STALE)) {
			sheet.want(MapAskPayload.aligned(Mth.floor(x), Mth.floor(z), scale, MapAskPayload.HALF_MOST));
		}
	}

	@Override
	public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		double size = ZOOMS[zoom];
		graphics.fill(0, 0, width, height, MapHud.BEHIND);
		// What is near the player, until there is a map of what is looked at.
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		MapHud.draw(graphics, sheet, 0, 0, width, height, x, z, size);
		contours(graphics, sheet, size);
		MapHud.way(graphics, 0, 0, width, height, x, z, size, false);
		Player player = minecraft.player;
		if (player != null) {
			MapHud.self(graphics, width / 2.0 + (Mth.lerp(partialTick, player.xo, player.getX()) - x) * size, height / 2.0 + (Mth.lerp(partialTick, player.zo, player.getZ()) - z) * size,
					player.getViewYRot(partialTick));
		}
	}

	private void said(GuiGraphics graphics, Component words, int x, int y, int colour) {
		graphics.fill(x - 3, y - 2, x + font.width(words) + 3, y + font.lineHeight + 1, MapHud.FRAME);
		graphics.drawString(font, words, x, y, colour);
	}

	/** Labels are drawn before the route so they cannot hide its slope colours. */
	private void contours(GuiGraphics graphics, MapHud.Sheet sheet, double size) {
		List<int[]> placed = new ArrayList<>();
		for (MapRaster.ContourLabel label : sheet.labels()) {
			int px = Mth.floor(width / 2.0 + (label.x() - x) * size);
			int py = Mth.floor(height / 2.0 + (label.z() - z) * size);
			if (px < 6 || px > width - 6 || py < 78 || py > height - 48 || px > width - 134 && py < 160) continue;
			Component text = Component.literal("Y " + label.height());
			int half = font.width(text) / 2;
			if (px < half + 8 || px > width - half - 8) continue;
			boolean overlaps = false;
			for (int[] other : placed) {
				if (Math.abs(px - other[0]) < Math.max(90, half + other[2] + 12) && Math.abs(py - other[1]) < 52) { overlaps = true; break; }
			}
			if (overlaps) continue;
			said(graphics, text, px - half, py - font.lineHeight / 2, 0xF6E8C8);
			placed.add(new int[] {px, py, half});
			if (placed.size() >= 40) break;
		}
	}

	private void legend(GuiGraphics graphics, MapHud.Sheet sheet) {
		MapRaster.Style style = sheet.style();
		if (style == null || style.mode() != MapRaster.Mode.ELEVATION || height < 190) return;
		int left = width - 126, top = 32, barTop = top + 17, barHeight = 72;
		graphics.fill(left, top, width - 6, top + 119, MapHud.FRAME);
		graphics.drawString(font, Component.translatable("screen.ski.map.legend"), left + 6, top + 4, WHITE);
		for (int row = 0; row < barHeight; row++) {
			float high = Mth.lerp(1F - row / (float) (barHeight - 1), style.low(), style.high());
			graphics.fill(left + 7, barTop + row, left + 20, barTop + row + 1, 0xFF000000 | MapRaster.elevation(high, style));
		}
		graphics.drawString(font, "Y " + style.high(), left + 26, barTop, WHITE);
		graphics.drawString(font, "Y " + (style.low() + style.high()) / 2, left + 26, barTop + barHeight / 2 - 4, WHITE);
		graphics.drawString(font, "Y " + style.low(), left + 26, barTop + barHeight - font.lineHeight, WHITE);
		graphics.drawString(font, Component.translatable("screen.ski.map.contours", sheet.contourInterval(), sheet.contourInterval() * 5), left + 6, top + 94, GREY);
		graphics.drawString(font, Component.translatable("screen.ski.map.water"), left + 6, top + 106, 0x92B9E5);
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		super.render(graphics, mouseX, mouseY, partialTick);
		double size = ZOOMS[zoom], overX = x + (mouseX - width / 2.0) / size, overZ = z + (mouseY - height / 2.0) / size;
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		float high = sheet.height(overX, overZ);
		int y = 6;
		said(graphics, Float.isNaN(high) ? Component.translatable("screen.ski.map.over", Mth.floor(overX), Mth.floor(overZ))
				: Component.translatable("screen.ski.map.over.high", Mth.floor(overX), Mth.floor(overZ), Math.round(high)), 6, y, WHITE);
		Player player = minecraft.player;
		if (player != null && !Float.isNaN(high)) {
			int delta = Math.round(high - (float) player.getY());
			y += LINE + 3;
			said(graphics, Component.translatable(delta > 0 ? "screen.ski.map.above" : delta < 0 ? "screen.ski.map.below" : "screen.ski.map.level", Math.abs(delta)), 6, y, GREY);
		}
		if (RouteGuide.bound() && player != null) {
			y += LINE + 3;
			said(graphics, Component.translatable("screen.ski.map.to", Mth.floor(RouteGuide.thereX()), Mth.floor(RouteGuide.thereZ()),
					Math.round(Math.hypot(RouteGuide.thereX() - player.getX(), RouteGuide.thereZ() - player.getZ()))), 6, y, WHITE);
			Route route = RouteGuide.route();
			y += LINE + 3;
			if (route == null) {
				said(graphics, Component.translatable("screen.ski.map.looking"), 6, y, GREY);
			} else {
				int at = Math.min(RouteGuide.at(), route.size - 1);
				float drops = route.ground[at] - route.ground[route.size - 1];
				said(graphics, Component.translatable(drops < 0 ? "screen.ski.map.way.up" : "screen.ski.map.way", route.size - 1 - at, Math.abs(Math.round(drops))), 6, y, WHITE);
			}
		}
		Component hint = Component.translatable("screen.ski.map.hint");
		said(graphics, hint, (width - font.width(hint)) / 2, height - LINE - 5, GREY);
		legend(graphics, sheet);
		Button picked = wayButtons[ClientConfig.routeMode.ordinal()];
		graphics.renderOutline(picked.getX() - 1, picked.getY() - 1, picked.getWidth() + 2, picked.getHeight() + 2, WAY_PICKED);
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (super.mouseClicked(mouseX, mouseY, button)) { held = false; return true; }
		MapRaster.Style style = MapHud.WIDE.style();
		if (style != null && style.mode() == MapRaster.Mode.ELEVATION && height >= 190
				&& mouseX >= width - 126 && mouseX < width - 6 && mouseY >= 32 && mouseY < 151) return true;
		if (button == 0) {
			held = true;
			dragged = 0;
		} else if (button == 1) {
			RouteGuide.forget();
		}
		return true;
	}

	@Override
	public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
		if (button == 0 && held) {
			dragged += Math.abs(dragX) + Math.abs(dragY);
			if (dragged >= PICKED) {
				x -= dragX / ZOOMS[zoom];
				z -= dragY / ZOOMS[zoom];
			}
		}
		return true;
	}

	@Override
	public boolean mouseReleased(double mouseX, double mouseY, int button) {
		if (super.mouseReleased(mouseX, mouseY, button)) { held = false; return true; }
		Player player = minecraft.player;
		if (button == 0 && held && dragged < PICKED && player != null) {
			// The middle of the block that was picked.
			RouteGuide.go(player, Mth.floor(x + (mouseX - width / 2.0) / ZOOMS[zoom]) + 0.5, Mth.floor(z + (mouseY - height / 2.0) / ZOOMS[zoom]) + 0.5);
		}
		held &= button != 0;
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		int to = Mth.clamp(zoom + (int) Math.signum(scrollY), 0, ZOOMS.length - 1);
		// What is under the mouse stays under it.
		double offX = mouseX - width / 2.0, offZ = mouseY - height / 2.0;
		x += offX / ZOOMS[zoom] - offX / ZOOMS[to];
		z += offZ / ZOOMS[zoom] - offZ / ZOOMS[to];
		zoom = to;
		return true;
	}

	@Override
	public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
		if (MapHud.MAP.matches(keyCode, scanCode)) {
			onClose();
			return true;
		}
		if (keyCode == GLFW.GLFW_KEY_H) {
			toggleMode();
			return true;
		}
		return super.keyPressed(keyCode, scanCode, modifiers);
	}
}
