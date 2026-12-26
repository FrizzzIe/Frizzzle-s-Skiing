package dev.ski.client.map;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import dev.ski.core.route.Route;
import dev.ski.core.route.RouteRecommender.Recommendation;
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
	private static final int RECOMMEND_W = 88, RECOMMEND_GAP = 8, RANGE_W = 64;
	/** Recommendation search radii aligned to exact 513x513 sampling scales (2, 4, 8, 16, 32). */
	private static final int[] RECOMMEND_REACHES = {512, 1024, 2048, 4096, 8192};
	/** Distinct colours for up to 6 recommended routes before hover reveals their slope difficulty colours. */
	private static final int[] SUGGEST_COLOURS = {0xD842E3B4, 0xD8FFB74D, 0xD864B5F6, 0xD8F06292, 0xD8AED581, 0xD8BA68C8};
	private static final int[] SUGGEST_BADGE = {0xFF22A67F, 0xFFD4881C, 0xFF2E7CC9, 0xFFC73C6A, 0xFF6EA339, 0xFF8E44AD};
	private static final String[] COMPASS_KEYS = {"e", "se", "s", "sw", "w", "nw", "n", "ne"};
	private static final int PANEL_W = 208, PANEL_ROW = 16, PANEL_HEADER = 15;
	private static final int COMPASS_R = 19;
	private static final double TRANSITION_DURATION_S = 0.38;
	private static final double ZOOM_SMOOTH_SPEED = 14.0;
	private static final double TARGET_Y_SMOOTH_SPEED = 10.0;
	private static final double MIN_ZOOM_3D = 0.05;
	private static final double MAX_ZOOM_3D = 2.0;
	private static final double ZOOM_STEP_3D = 1.25;
	private static final double ZOOM_SETTLE_EPS = 5e-4;
	private static final double ZOOM_ANCHOR_REUSE_PX = 4.0;
	/** Remember the display choices when reopening the map during this client session. */
	private static MapRaster.Mode mode = MapRaster.Mode.ELEVATION;
	private static boolean threeD;
	private static final MapView3D VIEW_3D = new MapView3D();
	private Button modeButton;
	private Button viewButton;
	private Button recommendButton;
	private Button rangeButton;
	private final Button[] wayButtons = new Button[Route.Mode.values().length];

	/** The place that is in the middle of the screen, and the zoom scale it is looked at by. */
	private double x, z, targetY;
	private double targetZoom = ZOOMS[ZOOM];
	private double displayLogZoom = Math.log(ZOOMS[ZOOM]);
	private double viewTransition = threeD ? 1.0 : 0.0;
	private long lastFrameNs;
	private boolean resettingCompass;
	private boolean zoomAnchorActive;
	private double zoomAnchorScreenX, zoomAnchorScreenY, zoomAnchorWorldX, zoomAnchorWorldY, zoomAnchorWorldZ;
	private boolean placed, targetYPlaced, held, rightHeld;
	/** How far the mouse has gone since its button was pressed. */
	private double dragged, rightDragged, panAnchorY;
	private int hoveredSuggestion = -1;
	private boolean autoFrameSuggestions;

	public MapScreen() {
		super(Component.translatable("screen.ski.map"));
	}

	double zoom() {
		return targetZoom;
	}

	static double clampZoom(double value, boolean is3D) {
		double min = is3D ? MIN_ZOOM_3D : ZOOMS[0];
		double max = is3D ? MAX_ZOOM_3D : ZOOMS[ZOOMS.length - 1];
		return Mth.clamp(value, min, max);
	}

	static double stepZoom(double current, double scrollY, boolean is3D) {
		if (scrollY == 0.0) {
			return clampZoom(current, is3D);
		}
		if (is3D) {
			double steps = Mth.clamp(scrollY, -3.0, 3.0);
			return clampZoom(current * Math.pow(ZOOM_STEP_3D, steps), true);
		}
		double next = clampZoom(current, false);
		if (scrollY > 0.0) {
			for (double level : ZOOMS) {
				if (level > next * (1.0 + 1e-6)) {
					return level;
				}
			}
			return ZOOMS[ZOOMS.length - 1];
		}
		for (int i = ZOOMS.length - 1; i >= 0; i--) {
			if (ZOOMS[i] < next * (1.0 - 1e-6)) {
				return ZOOMS[i];
			}
		}
		return ZOOMS[0];
	}

	private double renderZoom() {
		return Math.exp(displayLogZoom);
	}

	private static double easeInOutCubic(double t) {
		return t < 0.5 ? 4.0 * t * t * t : 1.0 - Math.pow(-2.0 * t + 2.0, 3.0) * 0.5;
	}

	private float viewBlend() {
		return (float) easeInOutCubic(Mth.clamp(viewTransition, 0.0, 1.0));
	}

	private boolean rendering3D() {
		return viewTransition > 1e-4;
	}

	boolean wants3D() {
		return threeD || rendering3D();
	}

	private boolean canRender3D(MapHud.Sheet sheet) {
		return rendering3D() && MapTerrain3D.matchesBounds(sheet.map());
	}

	@Override
	protected void init() {
		MapHud.WIDE.mode(mode);
		MapHud.WIDE.linearFilter(true);
		if (threeD) {
			targetZoom = clampZoom(targetZoom, true);
			displayLogZoom = Math.log(targetZoom);
			MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
			MapTerrain3D.sync(sheet.map());
		}
		modeButton = addRenderableWidget(Button.builder(modeText(), button -> toggleMode())
				.bounds(Math.max(6, width - 126), 6, 120, 20).build());
		viewButton = addRenderableWidget(Button.builder(viewText(), button -> toggleThreeD())
				.bounds(Math.max(6, modeButton.getX() - 60), 6, 56, 20).build());
		// Along the bottom, over what is said of the mouse: one for each kind of way, plus automatic recommendation and search radius.
		Route.Mode[] ways = Route.Mode.values();
		int totalWidth = ways.length * WAY + (ways.length - 1) * WAY_GAP + RECOMMEND_GAP + RECOMMEND_W + WAY_GAP + RANGE_W;
		int left = (width - totalWidth) / 2;
		int rowY = height - LINE - 31;
		for (int i = 0; i < ways.length; i++) {
			Route.Mode way = ways[i];
			wayButtons[i] = addRenderableWidget(Button.builder(wayText(way), button -> pick(way))
					.bounds(left + i * (WAY + WAY_GAP), rowY, WAY, 20)
					.tooltip(Tooltip.create(Component.translatable("option.ski.route_mode." + way.key() + ".note"))).build());
		}
		int recX = left + ways.length * WAY + (ways.length - 1) * WAY_GAP + RECOMMEND_GAP;
		recommendButton = addRenderableWidget(Button.builder(recommendText(), button -> triggerRecommend())
				.bounds(recX, rowY, RECOMMEND_W, 20)
				.tooltip(Tooltip.create(Component.translatable("screen.ski.map.recommend.note", ClientConfig.recommendReach))).build());
		rangeButton = addRenderableWidget(Button.builder(rangeText(), button -> cycleRecommendRange(hasShiftDown() ? -1 : 1))
				.bounds(recX + RECOMMEND_W + WAY_GAP, rowY, RANGE_W, 20)
				.tooltip(Tooltip.create(Component.translatable("screen.ski.map.recommend.range.note"))).build());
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

	private Component viewText() {
		return Component.translatable(threeD ? "screen.ski.map.view.3d" : "screen.ski.map.view.2d");
	}

	private void toggleThreeD() {
		threeD = !threeD;
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		held = false;
		rightHeld = false;
		zoomAnchorActive = false;
		resettingCompass = false;
		if (threeD) {
			targetZoom = clampZoom(targetZoom, true);
			MapTerrain3D.sync(sheet.map());
			targetYPlaced = false;
			syncTargetY(sheet, true, 0.0);
		}
		if (viewButton != null) {
			viewButton.setMessage(viewText());
		}
	}

	private void syncTargetY(MapHud.Sheet sheet, boolean snap, double dt) {
		double ground = sampleHeightOrNaN(sheet, x, z);
		if (!Double.isNaN(ground)) {
			if (!targetYPlaced || snap) {
				targetY = ground;
				targetYPlaced = true;
			} else if (dt > 0.0) {
				double alpha = 1.0 - Math.exp(-TARGET_Y_SMOOTH_SPEED * dt);
				targetY += (ground - targetY) * alpha;
			}
		} else if (!targetYPlaced) {
			if (sheet.map() != null) {
				targetY = MapTerrain3D.medianY();
			} else if (minecraft != null && minecraft.player != null) {
				targetY = minecraft.player.getY();
			}
		}
	}

	private static double sampleHeightOrNaN(MapHud.Sheet sheet, double wx, double wz) {
		float h = MapView3D.sampleHeight(sheet.map(), wx, wz);
		if (!Float.isNaN(h)) {
			return h;
		}
		float cell = sheet.height(wx, wz);
		return Float.isNaN(cell) ? Double.NaN : cell;
	}

	private static double sampleHeightOrFallback(MapHud.Sheet sheet, double wx, double wz, double fallback) {
		double h = sampleHeightOrNaN(sheet, wx, wz);
		return Double.isNaN(h) ? fallback : h;
	}

	private static Component wayText(Route.Mode way) {
		return Component.translatable("option.ski.route_mode." + way.key()).withStyle(way == ClientConfig.routeMode ? ChatFormatting.YELLOW : ChatFormatting.WHITE);
	}

	private Component recommendText() {
		return switch (RouteSuggestions.state()) {
			case LOADING -> Component.translatable("screen.ski.map.recommend.loading");
			case READY -> Component.translatable("screen.ski.map.recommend.refresh");
			default -> Component.translatable("screen.ski.map.recommend");
		};
	}

	private void triggerRecommend() {
		Player player = minecraft.player;
		if (player == null) {
			return;
		}
		boolean force = RouteSuggestions.state() == RouteSuggestions.State.READY || RouteSuggestions.state() == RouteSuggestions.State.EMPTY;
		RouteSuggestions.request(player, force);
		autoFrameSuggestions = true;
		if (recommendButton != null) {
			recommendButton.setMessage(recommendText());
		}
	}

	private Component rangeText() {
		return Component.translatable("screen.ski.map.recommend.range", ClientConfig.recommendReach);
	}

	private void cycleRecommendRange(int step) {
		int nearest = 0;
		for (int i = 1; i < RECOMMEND_REACHES.length; i++) {
			if (Math.abs(RECOMMEND_REACHES[i] - ClientConfig.recommendReach) < Math.abs(RECOMMEND_REACHES[nearest] - ClientConfig.recommendReach)) {
				nearest = i;
			}
		}
		ClientConfig.recommendReach = RECOMMEND_REACHES[Math.floorMod(nearest + step, RECOMMEND_REACHES.length)];
		ClientConfig.save();
		if (rangeButton != null) {
			rangeButton.setMessage(rangeText());
		}
		if (recommendButton != null) {
			recommendButton.setTooltip(Tooltip.create(Component.translatable("screen.ski.map.recommend.note", ClientConfig.recommendReach)));
		}
		if (minecraft != null && minecraft.player != null) {
			RouteSuggestions.onSettingsChanged(minecraft.player);
			if (RouteSuggestions.state() == RouteSuggestions.State.LOADING) {
				autoFrameSuggestions = true;
			}
			if (recommendButton != null) {
				recommendButton.setMessage(recommendText());
			}
		}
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
		if (minecraft != null && minecraft.player != null) {
			RouteSuggestions.onSettingsChanged(minecraft.player);
			if (recommendButton != null) {
				recommendButton.setMessage(recommendText());
			}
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
		double reach = asked.half() * scale, offX = Math.abs(x - asked.x()), offZ = Math.abs(z - asked.z()), size = targetZoom;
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
		while (scale < MapAskPayload.SCALE_MOST && 2 * MapAskPayload.HALF_MOST * scale * targetZoom < WIDER * Math.max(width, height)) {
			scale *= 2;
		}
		MapHud.Sheet sheet = MapHud.WIDE;
		if (!does(sheet.wanted(), scale) && (!does(sheet.had(), scale) || sheet.wanted() == null && !MapHud.served() && sheet.age() > STALE)) {
			sheet.want(MapAskPayload.aligned(Mth.floor(x), Mth.floor(z), scale, MapAskPayload.HALF_MOST));
		}
		MapHud.Sheet activeSheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		RouteSuggestions.State before = RouteSuggestions.state();
		RouteSuggestions.tick(player);
		RouteSuggestions.State after = RouteSuggestions.state();
		if (recommendButton != null && before != after) {
			recommendButton.setMessage(recommendText());
		}
		if (autoFrameSuggestions && after == RouteSuggestions.State.READY) {
			autoFrameSuggestions = false;
			x = player.getX();
			z = player.getZ();
			zoomAnchorActive = false;
			// Zoom out enough to overview the selected recommendation radius if currently zoomed in tightly.
			double desiredZoom = ClientConfig.recommendReach >= 8192 ? (threeD ? MIN_ZOOM_3D : 0.025)
					: ClientConfig.recommendReach >= 4096 ? 0.05
					: ClientConfig.recommendReach >= 2048 ? 0.125
					: ClientConfig.recommendReach >= 1024 ? 0.25 : 0.5;
			if (targetZoom > desiredZoom) {
				targetZoom = desiredZoom;
			}
		} else if (after == RouteSuggestions.State.EMPTY || after == RouteSuggestions.State.IDLE) {
			autoFrameSuggestions = false;
		}
		if (threeD || rendering3D()) {
			MapTerrain3D.sync(activeSheet.map());
		}
	}

	private void stepAnimations(MapHud.Sheet sheet) {
		long now = System.nanoTime();
		double dt = lastFrameNs == 0L ? 0.0 : Mth.clamp((now - lastFrameNs) * 1.0E-9, 0.0, 0.05);
		lastFrameNs = now;

		if (threeD || viewTransition > 0.0) {
			MapTerrain3D.sync(sheet.map());
		}
		if (threeD) {
			boolean ready = viewTransition <= 1e-4 ? MapTerrain3D.matches(sheet.map()) : MapTerrain3D.matchesBounds(sheet.map());
			if (ready) {
				viewTransition = Math.min(1.0, viewTransition + dt / TRANSITION_DURATION_S);
			}
		} else {
			viewTransition = Math.max(0.0, viewTransition - dt / TRANSITION_DURATION_S);
		}

		if (resettingCompass && dt > 0.0) {
			float orientAlpha = (float) (1.0 - Math.exp(-12.0 * dt));
			resettingCompass = VIEW_3D.approachOrientation(MapView3D.DEFAULT_YAW, MapView3D.DEFAULT_PITCH, orientAlpha);
		}

		double targetLog = Math.log(targetZoom);
		double diff = targetLog - displayLogZoom;
		if (Math.abs(diff) > ZOOM_SETTLE_EPS) {
			if (dt > 0.0) {
				double alpha = 1.0 - Math.exp(-ZOOM_SMOOTH_SPEED * dt);
				if (Math.abs(diff * (1.0 - alpha)) < ZOOM_SETTLE_EPS) {
					displayLogZoom = targetLog;
				} else {
					displayLogZoom += diff * alpha;
				}
			}
			if (zoomAnchorActive) {
				double newZoom = Math.exp(displayLogZoom);
				boolean use3D = canRender3D(sheet);
				if (!use3D) {
					x = zoomAnchorWorldX - (zoomAnchorScreenX - width / 2.0) / newZoom;
					z = zoomAnchorWorldZ - (zoomAnchorScreenY - height / 2.0) / newZoom;
				} else {
					VIEW_3D.configure(x, targetY, z, newZoom, width, height, viewBlend());
					MapView3D.Hit after = VIEW_3D.pickPlane(zoomAnchorScreenX, zoomAnchorScreenY, zoomAnchorWorldY);
					if (after != null) {
						double dx = zoomAnchorWorldX - after.x(), dz = zoomAnchorWorldZ - after.z();
						double maxShift = Math.max(64.0, height / newZoom * 2.0);
						if (Math.hypot(dx, dz) <= maxShift) {
							x += dx;
							z += dz;
						}
					}
				}
				if (minecraft != null && minecraft.player != null) {
					x = Mth.clamp(x, minecraft.player.getX() - FURTHEST, minecraft.player.getX() + FURTHEST);
					z = Mth.clamp(z, minecraft.player.getZ() - FURTHEST, minecraft.player.getZ() + FURTHEST);
				}
			}
		} else {
			displayLogZoom = targetLog;
			zoomAnchorActive = false;
		}

		if (!zoomAnchorActive) {
			syncTargetY(sheet, false, dt);
		}
	}

	@Override
	public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		graphics.fill(0, 0, width, height, MapHud.BEHIND);
		// What is near the player, until there is a map of what is looked at.
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		stepAnimations(sheet);
		double size = renderZoom();
		boolean use3D = canRender3D(sheet);
		Player player = minecraft.player;
		if (!use3D) {
			sheet.linearFilter(true);
			hoveredSuggestion = hitSuggestion(mouseX, mouseY, size);
			MapHud.draw(graphics, sheet, 0, 0, width, height, x, z, size);
			contours(graphics, sheet, size);
			MapHud.way(graphics, 0, 0, width, height, x, z, size, false);
			drawSuggestions(graphics, size);
			if (player != null) {
				MapHud.self(graphics, width / 2.0 + (Mth.lerp(partialTick, player.xo, player.getX()) - x) * size, height / 2.0 + (Mth.lerp(partialTick, player.zo, player.getZ()) - z) * size,
						player.getViewYRot(partialTick));
			}
			return;
		}

		VIEW_3D.configure(x, targetY, z, size, width, height, viewBlend());
		hoveredSuggestion = hitSuggestion3D(mouseX, mouseY, sheet, size);
		MapTerrain3D.render(graphics, sheet, VIEW_3D, size, RouteGuide.route(), RouteGuide.at(), RouteSuggestions.results(), hoveredSuggestion, SUGGEST_COLOURS);
		contours3D(graphics, sheet);

		double[] pt = new double[3];
		if (RouteGuide.bound()) {
			double fy = sampleHeightOrFallback(sheet, RouteGuide.thereX(), RouteGuide.thereZ(), targetY);
			if (VIEW_3D.project(RouteGuide.thereX(), fy, RouteGuide.thereZ(), pt)
					&& pt[0] >= -12 && pt[0] <= width + 12 && pt[1] >= -4 && pt[1] <= height + 20) {
				MapHud.drawDestinationMarker(graphics, pt[0], pt[1], 1.0F);
			}
		}
		drawSuggestionBadges3D(graphics, sheet);
		if (player != null) {
			double px = Mth.lerp(partialTick, player.xo, player.getX());
			double pz = Mth.lerp(partialTick, player.zo, player.getZ());
			double py = sampleHeightOrFallback(sheet, px, pz, player.getY());
			if (VIEW_3D.project(px, py, pz, pt) && pt[0] >= 0 && pt[0] <= width && pt[1] >= 0 && pt[1] <= height) {
				MapHud.self(graphics, pt[0], pt[1], VIEW_3D.playerArrowYaw(player.getViewYRot(partialTick)));
			}
		}
	}

	private void said(GuiGraphics graphics, Component words, int x, int y, int colour) {
		graphics.fill(x - 3, y - 2, x + font.width(words) + 3, y + font.lineHeight + 1, MapHud.FRAME);
		graphics.drawString(font, words, x, y, colour);
	}

	/** Boxless cartographic contour elevation label with a soft frost halo for legibility on snow and valleys alike. */
	private void contourTag(GuiGraphics graphics, Component words, int x, int y) {
		int halo = 0xCCF2F7FB;
		graphics.drawString(font, words, x - 1, y, halo, false);
		graphics.drawString(font, words, x + 1, y, halo, false);
		graphics.drawString(font, words, x, y - 1, halo, false);
		graphics.drawString(font, words, x, y + 1, halo, false);
		graphics.drawString(font, words, x, y, 0xFF1C3044, false);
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
				if (Math.abs(px - other[0]) < Math.max(96, half + other[2] + 16) && Math.abs(py - other[1]) < 56) { overlaps = true; break; }
			}
			if (overlaps) continue;
			contourTag(graphics, text, px - half, py - font.lineHeight / 2);
			placed.add(new int[] {px, py, half});
			if (placed.size() >= 32) break;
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
		double size = renderZoom();
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		boolean use3D = canRender3D(sheet);
		double overX, overZ;
		float high;
		boolean hasOver = true;
		if (use3D) {
			MapView3D.Hit hit = VIEW_3D.pick(sheet.map(), mouseX, mouseY, MapTerrain3D.minY(), MapTerrain3D.maxY());
			if (hit != null) {
				overX = hit.x();
				overZ = hit.z();
				high = hit.onTerrain() ? (float) hit.y() : sheet.height(overX, overZ);
			} else {
				overX = x;
				overZ = z;
				high = Float.NaN;
				hasOver = false;
			}
		} else {
			overX = x + (mouseX - width / 2.0) / size;
			overZ = z + (mouseY - height / 2.0) / size;
			high = sheet.height(overX, overZ);
		}
		int y = 6;
		if (hasOver) {
			said(graphics, Float.isNaN(high) ? Component.translatable("screen.ski.map.over", Mth.floor(overX), Mth.floor(overZ))
					: Component.translatable("screen.ski.map.over.high", Mth.floor(overX), Mth.floor(overZ), Math.round(high)), 6, y, WHITE);
		}
		Player player = minecraft.player;
		if (player != null && hasOver && !Float.isNaN(high)) {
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
		String hintKey = threeD ? "screen.ski.map.hint.3d" : "screen.ski.map.hint";
		Component hint = Component.translatable(hintKey);
		said(graphics, hint, (width - font.width(hint)) / 2, height - LINE - 5, GREY);
		legend(graphics, sheet);
		drawSuggestionPanel(graphics, sheet);
		if (use3D && viewBlend() > 0.08F) {
			drawCompass(graphics, sheet, mouseX, mouseY);
		}
		Button picked = wayButtons[ClientConfig.routeMode.ordinal()];
		graphics.renderOutline(picked.getX() - 1, picked.getY() - 1, picked.getWidth() + 2, picked.getHeight() + 2, WAY_PICKED);
	}

	private int[] suggestionPanelBounds(@Nullable MapHud.Sheet sheet) {
		MapRaster.Style style = sheet == null ? MapHud.WIDE.style() : sheet.style();
		boolean hasLegend = style != null && style.mode() == MapRaster.Mode.ELEVATION && height >= 190;
		int count = RouteSuggestions.results().size();
		int rows = RouteSuggestions.state() == RouteSuggestions.State.READY ? count : 1;
		int panelH = PANEL_HEADER + rows * PANEL_ROW + 4;
		int top = hasLegend ? 156 : 32;
		int left = width - PANEL_W - 6;
		if (top + panelH > height - LINE - 36) {
			// Fall back to left side below status text on very short windows.
			left = 6;
			top = Math.min(height - LINE - 36 - panelH, 86);
		}
		return new int[] {left, Math.max(28, top), PANEL_W, panelH};
	}

	private int hitSuggestionPanel(double mouseX, double mouseY) {
		if (RouteSuggestions.state() != RouteSuggestions.State.READY) {
			return -1;
		}
		List<Recommendation> list = RouteSuggestions.results();
		if (list.isEmpty()) {
			return -1;
		}
		int[] bounds = suggestionPanelBounds(MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE);
		if (mouseX < bounds[0] || mouseX >= bounds[0] + bounds[2] || mouseY < bounds[1] + PANEL_HEADER || mouseY >= bounds[1] + bounds[3]) {
			return -1;
		}
		int row = (int) ((mouseY - (bounds[1] + PANEL_HEADER)) / PANEL_ROW);
		return row >= 0 && row < list.size() ? row : -1;
	}

	private int hitSuggestion(double mouseX, double mouseY, double size) {
		int panelHit = hitSuggestionPanel(mouseX, mouseY);
		if (panelHit >= 0) {
			return panelHit;
		}
		List<Recommendation> list = RouteSuggestions.results();
		if (list.isEmpty()) {
			return -1;
		}
		double middleX = width / 2.0, middleY = height / 2.0;
		// Check endpoint badges first so overlapping lines near endpoints are easy to pick.
		for (int i = 0; i < list.size(); i++) {
			Route r = list.get(i).route();
			double ex = middleX + (r.x[r.size - 1] - x) * size;
			double ey = middleY + (r.z[r.size - 1] - z) * size;
			if (Math.hypot(mouseX - ex, mouseY - ey) <= 10.0) {
				return i;
			}
		}
		int closest = -1;
		double bestDistSq = 7.5 * 7.5;
		int by = Math.max(1, (int) Math.round(4.0 / size));
		for (int idx = 0; idx < list.size(); idx++) {
			Route r = list.get(idx).route();
			for (int i = 0; i < r.size - 1; i += by) {
				int to = Math.min(r.size - 1, i + by);
				double ax = middleX + (r.x[i] - x) * size, ay = middleY + (r.z[i] - z) * size;
				double bx = middleX + (r.x[to] - x) * size, byY = middleY + (r.z[to] - z) * size;
				double distSq = pointSegmentDistSq(mouseX, mouseY, ax, ay, bx, byY);
				if (distSq < bestDistSq) {
					bestDistSq = distSq;
					closest = idx;
				}
			}
		}
		return closest;
	}

	private static double pointSegmentDistSq(double px, double py, double ax, double ay, double bx, double by) {
		double dx = bx - ax, dy = by - ay;
		double lenSq = dx * dx + dy * dy;
		if (lenSq < 1.0E-6) {
			return (px - ax) * (px - ax) + (py - ay) * (py - ay);
		}
		double t = Mth.clamp(((px - ax) * dx + (py - ay) * dy) / lenSq, 0, 1);
		double cx = ax + t * dx, cy = ay + t * dy;
		return (px - cx) * (px - cx) + (py - cy) * (py - cy);
	}

	private void drawSuggestions(GuiGraphics graphics, double size) {
		List<Recommendation> list = RouteSuggestions.results();
		if (list.isEmpty()) {
			return;
		}
		double middleX = width / 2.0, middleY = height / 2.0;
		int by = Math.max(1, (int) Math.round(3.0 / size));
		// Draw non-hovered routes first, then draw the hovered route on top with slope difficulty colours.
		for (int layer = 0; layer < 2; layer++) {
			for (int idx = 0; idx < list.size(); idx++) {
				boolean hovered = idx == hoveredSuggestion;
				if ((layer == 0) == hovered) {
					continue;
				}
				Route r = list.get(idx).route();
				int baseColour = SUGGEST_COLOURS[idx % SUGGEST_COLOURS.length];
				float outlineW = hovered ? 2.8F : 1.8F;
				float lineW = hovered ? 1.7F : 1.05F;
				int outlineCol = hovered ? 0xE0000000 : 0x88000000;
				for (int pass = 0; pass < 2; pass++) {
					for (int i = 0; i < r.size - 1; i += by) {
						int to = Math.min(r.size - 1, i + by);
						double fromX = middleX + (r.x[i] - x) * size, fromY = middleY + (r.z[i] - z) * size;
						double toX = middleX + (r.x[to] - x) * size, toY = middleY + (r.z[to] - z) * size;
						if (Math.max(fromX, toX) < 0 || Math.min(fromX, toX) > width || Math.max(fromY, toY) < 0 || Math.min(fromY, toY) > height) {
							continue;
						}
						float[] hoveredCol = hovered ? RouteGuide.colour(r, to) : null;
						int col = pass == 0 ? (hovered ? MapHud.casing(hoveredCol) : outlineCol)
								: hovered ? MapHud.solid(hoveredCol) : baseColour;
						MapHud.line(graphics, fromX, fromY, toX, toY, pass == 0 ? outlineW : lineW, col);
					}
				}
			}
		}
		graphics.flush();
		// Draw circular numbered endpoint badges 1..6.
		for (int idx = 0; idx < list.size(); idx++) {
			Route r = list.get(idx).route();
			double ex = middleX + (r.x[r.size - 1] - x) * size;
			double ey = middleY + (r.z[r.size - 1] - z) * size;
			if (ex < 8 || ex > width - 8 || ey < 8 || ey > height - 8) {
				continue;
			}
			drawSuggestionBadge(graphics, ex, ey, idx, idx == hoveredSuggestion);
		}
	}

	private void drawSuggestionBadge(GuiGraphics graphics, double ex, double ey, int idx, boolean hovered) {
		double radius = hovered ? 7.5 : 6.5;
		MapHud.fillCircle(graphics, ex, ey, radius + 1.4, 0x80090D14, 24);
		MapHud.fillCircle(graphics, ex, ey, radius, SUGGEST_BADGE[idx % SUGGEST_BADGE.length], 24);
		MapHud.drawRing(graphics, ex, ey, radius - 0.5, radius + 0.8, hovered ? WAY_PICKED : 0xE8FFFFFF, hovered ? WAY_PICKED : 0xE8FFFFFF, 24);
		graphics.flush();
		String num = String.valueOf(idx + 1);
		graphics.drawString(font, num, Mth.floor(ex - font.width(num) / 2.0 + 0.5), Mth.floor(ey - font.lineHeight / 2.0 + 1.0), WHITE, false);
	}

	private void drawSuggestionPanel(GuiGraphics graphics, MapHud.Sheet sheet) {
		RouteSuggestions.State st = RouteSuggestions.state();
		if (st == RouteSuggestions.State.IDLE) {
			return;
		}
		int[] b = suggestionPanelBounds(sheet);
		int left = b[0], top = b[1], w = b[2], h = b[3];
		graphics.fill(left, top, left + w, top + h, MapHud.FRAME);
		graphics.renderOutline(left, top, w, h, 0x80FFFFFF);
		if (st == RouteSuggestions.State.LOADING) {
			graphics.drawString(font, Component.translatable("screen.ski.map.recommend.searching", ClientConfig.recommendReach), left + 6, top + 6, WHITE);
			return;
		}
		if (st == RouteSuggestions.State.EMPTY) {
			graphics.drawString(font, Component.translatable("screen.ski.map.recommend.none", ClientConfig.recommendReach), left + 6, top + 6, GREY);
			return;
		}
		graphics.drawString(font, Component.translatable("screen.ski.map.recommend.title"), left + 6, top + 4, WHITE);
		List<Recommendation> list = RouteSuggestions.results();
		for (int i = 0; i < list.size(); i++) {
			Recommendation rec = list.get(i);
			int rowTop = top + PANEL_HEADER + i * PANEL_ROW;
			boolean hovered = i == hoveredSuggestion;
			if (hovered) {
				graphics.fill(left + 2, rowTop, left + w - 2, rowTop + PANEL_ROW - 1, 0x55FFE070);
			}
			graphics.fill(left + 5, rowTop + 3, left + 15, rowTop + 13, SUGGEST_BADGE[i % SUGGEST_BADGE.length]);
			String num = String.valueOf(i + 1);
			graphics.drawString(font, num, left + 10 - font.width(num) / 2, rowTop + 4, WHITE, false);
			Component dir = Component.translatable("screen.ski.map.compass." + COMPASS_KEYS[rec.compass()]);
			Component line = Component.translatable("screen.ski.map.recommend.entry",
					dir, Math.round(rec.route().length), Math.round(rec.route().drop), Math.round(rec.totalClimb()));
			graphics.drawString(font, line, left + 19, rowTop + 4, hovered ? WAY_PICKED : WHITE, false);
		}
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (super.mouseClicked(mouseX, mouseY, button)) { held = false; return true; }
		MapRaster.Style style = MapHud.WIDE.style();
		if (style != null && style.mode() == MapRaster.Mode.ELEVATION && height >= 190
				&& mouseX >= width - 126 && mouseX < width - 6 && mouseY >= 32 && mouseY < 151) return true;
		if (button == 0) {
			if (threeD && viewBlend() > 0.2F && hitCompass(mouseX, mouseY)) {
				resettingCompass = true;
				zoomAnchorActive = false;
				held = false;
				return true;
			}
			int panelHit = hitSuggestionPanel(mouseX, mouseY);
			if (panelHit >= 0 && minecraft.player != null) {
				RouteSuggestions.accept(minecraft.player, panelHit);
				if (recommendButton != null) recommendButton.setMessage(recommendText());
				held = false;
				return true;
			}
			if (RouteSuggestions.state() != RouteSuggestions.State.IDLE) {
				int[] b = suggestionPanelBounds(MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE);
				if (mouseX >= b[0] && mouseX < b[0] + b[2] && mouseY >= b[1] && mouseY < b[1] + b[3]) {
					held = false;
					return true;
				}
			}
			held = true;
			dragged = 0;
			MapHud.Sheet panSheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
			if (canRender3D(panSheet)) {
				VIEW_3D.configure(x, targetY, z, renderZoom(), width, height, viewBlend());
				MapView3D.Hit anchor = VIEW_3D.pick(panSheet.map(), mouseX, mouseY, MapTerrain3D.minY(), MapTerrain3D.maxY());
				panAnchorY = anchor != null ? anchor.y() : targetY;
			}
		} else if (button == 1) {
			if (threeD) {
				rightHeld = true;
				rightDragged = 0;
			} else {
				cancelAction();
			}
		}
		return true;
	}

	private void cancelAction() {
		if (RouteSuggestions.active()) {
			RouteSuggestions.hide();
			if (recommendButton != null) recommendButton.setMessage(recommendText());
		} else {
			RouteGuide.forget();
		}
	}

	@Override
	public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
		double size = renderZoom();
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		boolean use3D = canRender3D(sheet);
		if (button == 0 && held) {
			dragged += Math.abs(dragX) + Math.abs(dragY);
			if (dragged >= PICKED) {
				zoomAnchorActive = false;
				if (!use3D) {
					x -= dragX / size;
					z -= dragY / size;
				} else {
					MapView3D.Hit prev = VIEW_3D.pickPlane(mouseX - dragX, mouseY - dragY, panAnchorY);
					MapView3D.Hit curr = VIEW_3D.pickPlane(mouseX, mouseY, panAnchorY);
					double maxStep = Math.max(64.0, (Math.abs(dragX) + Math.abs(dragY)) * 8.0 / size);
					if (prev != null && curr != null) {
						double dx = prev.x() - curr.x(), dz = prev.z() - curr.z();
						double dist = Math.hypot(dx, dz);
						if (dist <= maxStep) {
							x += dx;
							z += dz;
						} else if (dist > 1e-6) {
							x += dx / dist * maxStep;
							z += dz / dist * maxStep;
						}
					} else {
						double rad = Math.toRadians(VIEW_3D.renderYawDeg());
						double cos = Math.cos(rad), sin = Math.sin(rad);
						double sx = dragX / size, sy = dragY / size;
						x -= sx * cos - sy * sin;
						z -= sx * sin + sy * cos;
					}
				}
			}
		} else if (button == 1 && rightHeld && threeD) {
			rightDragged += Math.abs(dragX) + Math.abs(dragY);
			if (rightDragged >= PICKED) {
				resettingCompass = false;
				zoomAnchorActive = false;
				VIEW_3D.orbit(dragX, dragY);
			}
		}
		return true;
	}

	@Override
	public boolean mouseReleased(double mouseX, double mouseY, int button) {
		if (super.mouseReleased(mouseX, mouseY, button)) { held = false; rightHeld = false; return true; }
		Player player = minecraft.player;
		if (button == 0 && held && dragged < PICKED && player != null) {
			double size = renderZoom();
			MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
			boolean use3D = canRender3D(sheet);
			if (use3D) {
				int hit = hitSuggestion3D(mouseX, mouseY, sheet, size);
				if (hit >= 0) {
					RouteSuggestions.accept(player, hit);
					if (recommendButton != null) recommendButton.setMessage(recommendText());
				} else {
					MapView3D.Hit terrainHit = VIEW_3D.pick(sheet.map(), mouseX, mouseY, MapTerrain3D.minY(), MapTerrain3D.maxY());
					if (terrainHit != null) {
						RouteSuggestions.hide();
						if (recommendButton != null) recommendButton.setMessage(recommendText());
						RouteGuide.go(player, Mth.floor(terrainHit.x()) + 0.5, Mth.floor(terrainHit.z()) + 0.5);
					}
				}
			} else {
				int hit = hitSuggestion(mouseX, mouseY, size);
				if (hit >= 0) {
					RouteSuggestions.accept(player, hit);
					if (recommendButton != null) recommendButton.setMessage(recommendText());
				} else {
					RouteSuggestions.hide();
					if (recommendButton != null) recommendButton.setMessage(recommendText());
					// The middle of the block that was picked.
					RouteGuide.go(player, Mth.floor(x + (mouseX - width / 2.0) / size) + 0.5, Mth.floor(z + (mouseY - height / 2.0) / size) + 0.5);
				}
			}
		}
		if (button == 1) {
			if (threeD && rightHeld && rightDragged < PICKED) {
				cancelAction();
			}
			rightHeld = false;
		}
		held &= button != 0;
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		double nextZoom = stepZoom(targetZoom, scrollY, threeD);
		if (Math.abs(nextZoom - targetZoom) < 1e-9) {
			return true;
		}
		boolean midTransition = viewTransition > 1e-4 && viewTransition < 1.0 - 1e-4;
		if (midTransition) {
			zoomAnchorActive = false;
			targetZoom = nextZoom;
			return true;
		}
		double curZoom = renderZoom();
		MapHud.Sheet sheet = MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE;
		boolean use3D = canRender3D(sheet);
		if (zoomAnchorActive && Math.hypot(mouseX - zoomAnchorScreenX, mouseY - zoomAnchorScreenY) <= ZOOM_ANCHOR_REUSE_PX) {
			targetZoom = nextZoom;
			return true;
		}
		zoomAnchorScreenX = mouseX;
		zoomAnchorScreenY = mouseY;
		if (!use3D) {
			zoomAnchorWorldX = x + (mouseX - width / 2.0) / curZoom;
			zoomAnchorWorldY = targetY;
			zoomAnchorWorldZ = z + (mouseY - height / 2.0) / curZoom;
			zoomAnchorActive = true;
		} else {
			VIEW_3D.configure(x, targetY, z, curZoom, width, height, viewBlend());
			MapView3D.Hit hit = VIEW_3D.pick(sheet.map(), mouseX, mouseY, MapTerrain3D.minY(), MapTerrain3D.maxY());
			double maxAnchorDist = Math.max(width, height) / Math.max(curZoom, MIN_ZOOM_3D) * 1.25;
			if (hit != null && hit.onTerrain() && Math.hypot(hit.x() - x, hit.z() - z) <= maxAnchorDist) {
				zoomAnchorWorldX = hit.x();
				zoomAnchorWorldY = hit.y();
				zoomAnchorWorldZ = hit.z();
				zoomAnchorActive = true;
			} else {
				zoomAnchorActive = false;
			}
		}
		targetZoom = nextZoom;
		return true;
	}

	@Override
	public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
		if (MapHud.MAP.matches(keyCode, scanCode)) {
			onClose();
			return true;
		}
		if (keyCode == GLFW.GLFW_KEY_V) {
			toggleThreeD();
			return true;
		}
		if (keyCode == GLFW.GLFW_KEY_H) {
			toggleMode();
			return true;
		}
		if (keyCode == GLFW.GLFW_KEY_R) {
			triggerRecommend();
			return true;
		}
		return super.keyPressed(keyCode, scanCode, modifiers);
	}

	private void contours3D(GuiGraphics graphics, MapHud.Sheet sheet) {
		List<MapRaster.ContourLabel> raw = sheet.labels();
		if (raw.isEmpty()) {
			return;
		}
		int[] compass = compassBounds(sheet);
		List<double[]> projected = new ArrayList<>();
		double[] pt = new double[3];
		for (MapRaster.ContourLabel label : raw) {
			if (!VIEW_3D.project(label.x(), label.height(), label.z(), pt)) {
				continue;
			}
			int px = Mth.floor(pt[0]), py = Mth.floor(pt[1]);
			if (px < 6 || px > width - 6 || py < 78 || py > height - 48 || px > width - 134 && py < 160) {
				continue;
			}
			if (Math.hypot(px - compass[0], py - compass[1]) < 36) {
				continue;
			}
			projected.add(new double[] {px, py, pt[2], label.height()});
		}
		projected.sort(Comparator.comparingDouble(a -> a[2]));
		List<int[]> placed = new ArrayList<>();
		for (double[] item : projected) {
			int px = (int) item[0], py = (int) item[1], h = (int) item[3];
			Component text = Component.literal("Y " + h);
			int half = font.width(text) / 2;
			if (px < half + 8 || px > width - half - 8) {
				continue;
			}
			boolean overlaps = false;
			for (int[] other : placed) {
				if (Math.abs(px - other[0]) < Math.max(96, half + other[2] + 16) && Math.abs(py - other[1]) < 56) {
					overlaps = true;
					break;
				}
			}
			if (overlaps) {
				continue;
			}
			contourTag(graphics, text, px - half, py - font.lineHeight / 2);
			placed.add(new int[] {px, py, half});
			if (placed.size() >= 24) {
				break;
			}
		}
	}

	private int hitSuggestion3D(double mouseX, double mouseY, MapHud.Sheet sheet, double size) {
		int panelHit = hitSuggestionPanel(mouseX, mouseY);
		if (panelHit >= 0) {
			return panelHit;
		}
		List<Recommendation> list = RouteSuggestions.results();
		if (list.isEmpty()) {
			return -1;
		}
		double[] pt = new double[3];
		for (int i = 0; i < list.size(); i++) {
			Route r = list.get(i).route();
			int last = r.size - 1;
			double eyWorld = Math.max(r.ground[last], sampleHeightOrFallback(sheet, r.x[last], r.z[last], r.ground[last]));
			if (VIEW_3D.project(r.x[last], eyWorld, r.z[last], pt) && Math.hypot(mouseX - pt[0], mouseY - pt[1]) <= 10.0) {
				return i;
			}
		}
		int closest = -1;
		double bestDistSq = 7.5 * 7.5;
		int by = Math.max(1, (int) Math.round(4.0 / Math.max(size, 0.0125)));
		double[] ptB = new double[3];
		for (int idx = 0; idx < list.size(); idx++) {
			Route r = list.get(idx).route();
			for (int i = 0; i < r.size - 1; i += by) {
				int to = Math.min(r.size - 1, i + by);
				double ayWorld = Math.max(r.ground[i], sampleHeightOrFallback(sheet, r.x[i], r.z[i], r.ground[i]));
				double byWorld = Math.max(r.ground[to], sampleHeightOrFallback(sheet, r.x[to], r.z[to], r.ground[to]));
				if (!VIEW_3D.project(r.x[i], ayWorld, r.z[i], pt) || !VIEW_3D.project(r.x[to], byWorld, r.z[to], ptB)) {
					continue;
				}
				double distSq = pointSegmentDistSq(mouseX, mouseY, pt[0], pt[1], ptB[0], ptB[1]);
				if (distSq < bestDistSq) {
					bestDistSq = distSq;
					closest = idx;
				}
			}
		}
		return closest;
	}

	private void drawSuggestionBadges3D(GuiGraphics graphics, MapHud.Sheet sheet) {
		List<Recommendation> list = RouteSuggestions.results();
		if (list.isEmpty()) {
			return;
		}
		double[] pt = new double[3];
		for (int idx = 0; idx < list.size(); idx++) {
			Route r = list.get(idx).route();
			int last = r.size - 1;
			double eyWorld = Math.max(r.ground[last], sampleHeightOrFallback(sheet, r.x[last], r.z[last], r.ground[last]));
			if (!VIEW_3D.project(r.x[last], eyWorld, r.z[last], pt)) {
				continue;
			}
			double ex = pt[0], ey = pt[1];
			if (ex < 8 || ex > width - 8 || ey < 8 || ey > height - 8) {
				continue;
			}
			drawSuggestionBadge(graphics, ex, ey, idx, idx == hoveredSuggestion);
		}
	}

	private int[] compassBounds(@Nullable MapHud.Sheet sheet) {
		int cx = viewButton != null ? viewButton.getX() + viewButton.getWidth() / 2 : width - 158;
		int cy = 52;
		if (RouteSuggestions.state() != RouteSuggestions.State.IDLE) {
			int[] sb = suggestionPanelBounds(sheet);
			if (cy + COMPASS_R >= sb[1] - 4 && cy - COMPASS_R <= sb[1] + sb[3] + 4
					&& cx + COMPASS_R >= sb[0] - 4 && cx - COMPASS_R <= sb[0] + sb[2] + 4) {
				cx = Math.max(COMPASS_R + 8, sb[0] - COMPASS_R - 8);
			}
		}
		return new int[] {cx, cy, COMPASS_R};
	}

	private boolean hitCompass(double mouseX, double mouseY) {
		int[] c = compassBounds(MapHud.WIDE.had() == null ? MapHud.NEAR : MapHud.WIDE);
		double dx = mouseX - c[0], dy = mouseY - c[1];
		return dx * dx + dy * dy <= (c[2] + 3) * (c[2] + 3);
	}

	private void drawCompass(GuiGraphics graphics, MapHud.Sheet sheet, int mouseX, int mouseY) {
		int[] c = compassBounds(sheet);
		int cx = c[0], cy = c[1], r = c[2];
		boolean hovered = Math.hypot(mouseX - cx, mouseY - cy) <= r + 3;

		for (int dy = -r; dy <= r; dy++) {
			int halfW = (int) Math.floor(Math.sqrt(r * r - dy * dy));
			graphics.fill(cx - halfW, cy + dy, cx + halfW + 1, cy + dy + 1, MapHud.FRAME);
		}
		int border = hovered ? WAY_PICKED : 0x90FFFFFF;
		int segments = 24;
		for (int i = 0; i < segments; i++) {
			double a0 = i * (2.0 * Math.PI / segments), a1 = (i + 1) * (2.0 * Math.PI / segments);
			MapHud.line(graphics, cx + Math.cos(a0) * r, cy + Math.sin(a0) * r, cx + Math.cos(a1) * r, cy + Math.sin(a1) * r, 0.7F, border);
		}

		// North points at renderYawDeg clockwise from UP (-Y on screen).
		double rad = Math.toRadians(VIEW_3D.renderYawDeg());
		double nx = Math.sin(rad), ny = -Math.cos(rad);
		MapHud.line(graphics, cx, cy, cx + nx * (r - 5), cy + ny * (r - 5), 1.4F, 0xFFE03838);
		MapHud.line(graphics, cx, cy, cx - nx * (r - 7), cy - ny * (r - 7), 1.1F, 0xFFD0D8E0);
		graphics.flush();

		graphics.fill(cx - 1, cy - 1, cx + 2, cy + 2, 0xFFFFFFFF);
		int tx = Mth.floor(cx + nx * (r - 5) - font.width("N") / 2.0);
		int ty = Mth.floor(cy + ny * (r - 5) - font.lineHeight / 2.0 + 1);
		graphics.drawString(font, "N", tx, ty, 0xFFFFE0E0, true);
		if (hovered) {
			Component tip = Component.translatable("screen.ski.map.compass.reset");
			said(graphics, tip, Math.min(width - font.width(tip) - 8, Math.max(8, cx - font.width(tip) / 2)), cy + r + 5, GREY);
		}
	}
}
