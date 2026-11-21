package dev.ski.client.workshop;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;

import dev.ski.Ski;
import dev.ski.client.ClientNetwork;
import dev.ski.client.render.BoardTextures;
import dev.ski.client.workshop.Editor.Mode;
import dev.ski.core.workshop.BoardDesign;
import dev.ski.core.workshop.BoardDesign.*;
import dev.ski.core.workshop.BoardRaster;
import dev.ski.core.workshop.MarkShape;
import dev.ski.network.WorkshopPayload;
import dev.ski.network.WorkshopResultPayload;
import dev.ski.rider.Gear;
import dev.ski.rider.GearItem;
import dev.ski.workshop.DesignData;
import dev.ski.workshop.Workshop;
import dev.ski.workshop.WorkshopMenu;

import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.util.*;
import java.util.function.*;

/**
 * The board workshop: tools on the left, a canvas in the middle with the live 3D board in a
 * corner, colours and layers on the right. Widgets are drawn immediately each frame and record
 * where they are, so input always matches what is on screen; the editing rules live in
 * {@link Editor}.
 */
public final class WorkshopScreen extends AbstractContainerScreen<WorkshopMenu> {
	public static final int[] COLORS = {
		0xffedf5f7, 0xff172631, 0xffe95158, 0xffffab48, 0xffffde62, 0xff7bd78a, 0xff26b9cc, 0xff668bf1,
		0xffa776e6, 0xffe981b4, 0xff804e36, 0xffa5aeb7, 0xff294b6a, 0xff19745e, 0xff593552, 0xff000000
	};
	private static final ResourceLocation ICONS = Ski.id("textures/gui/workshop_icons.png");
	private static final int BAR = 0xff17252f,
			PANEL = 0xff14212a,
			CANVAS = 0xff22343f,
			BUTTON = 0xff203240,
			HOVER = 0xff2d4655,
			ACTIVE = 0xff1d5a54,
			LINE = 0xff2b3e4a,
			TEXT = 0xffe6f0f4,
			MUTED = 0xff8ca2b0,
			DIM = 0xff4f6572,
			ACCENT = 0xff51cbbb,
			DANGER = 0xffff8a7a,
			GOOD = 0xff7ad7a0,
			WARN = 0xffffd37a;
	private static final int I_UNDO = 12,
			I_REDO = 13,
			I_CCW = 14,
			I_CW = 15,
			I_FIT = 16,
			I_EYE = 17,
			I_EYE_OFF = 18,
			I_LOCK = 19,
			I_UNLOCK = 20,
			I_PLUS = 21,
			I_TRASH = 22,
			I_UP = 23,
			I_DOWN = 24,
			I_SWAP = 25,
			I_MORE = 26,
			I_MIRROR_X = 27,
			I_MIRROR_Y = 28,
			I_BINDINGS = 29,
			I_CUBE = 30,
			I_CLOSE = 31,
			I_LINE = 32,
			I_RECT = 33,
			I_ELLIPSE = 34,
			I_CHECK = 36;
	private static final int TOP = 22, OPTIONS = 20, STATUS = 12;

	private Editor editor;
	private ItemStack source = ItemStack.EMPTY, preview = ItemStack.EMPTY;
	private boolean board, pending;
	private int revision, ticks, pendingAt, draftAt, draftVersion = -1;
	private int renderedVersion = -1, renderedSurface = -1;
	private int[] pixels = new int[BoardDesign.WIDTH * BoardDesign.HEIGHT];
	private DynamicTexture canvasTexture, ghostTexture, stencilTexture;
	private ResourceLocation canvasLocation, ghostLocation, stencilLocation;
	private String ghostKey = "";

	// View.
	private int turns;
	private double zoom = 1, panX, panY, spin = 25;
	private boolean threeDMain, showPip = true, hideBindings;

	// Layout, recomputed every frame.
	private int leftW, rightW, canvasL, canvasT, canvasR, canvasB;
	private int[] listArea = new int[4], boardArea = new int[4];
	private int listMax, boardMax;

	// Interaction.
	private enum Drag {
		NONE, PAINT, MOVE, SCALE, ROTATE, PAN, SPIN, PIP, SLIDER, SV, HUE
	}

	private Drag drag = Drag.NONE;
	private Hot dragHot;
	private double pressX, pressY, grabX, grabY, grabCenterX, grabCenterY, grabDist, grabAngle;
	private boolean pressMoved, spaceDown;
	private int tab, listScroll, boardScroll, renaming = -1;
	private long lastClickAt;
	private Hot lastClick;

	// Widgets.
	private List<Hot> hots = new ArrayList<>(), building = new ArrayList<>();
	private boolean overlayPass;
	private Overlay overlay;
	private EditBox title, textBox, rename, hex;
	private final List<Toast> toasts = new ArrayList<>();
	private String hoverKey = "";
	private long hoverSince;
	private int ox;

	public WorkshopScreen(WorkshopMenu menu, Inventory inventory, Component title) {
		super(menu, inventory, title);
		imageWidth = 0;
		imageHeight = 0;
	}

	private static MutableComponent tr(String key, Object... args) {
		return Component.translatable("workshop.ski." + key, args);
	}

	private static List<Component> tip(Component head, Component... rest) {
		List<Component> out = new ArrayList<>();
		out.add(head);
		for (Component c : rest) out.add(c.copy().withStyle(ChatFormatting.GRAY));
		return out;
	}

	// ---------------------------------------------------------------- lifecycle

	@Override
	protected void init() {
		super.init();
		layout();
		title = new EditBox(font, 4, 3, 100, 16, tr("name"));
		title.setMaxLength(64);
		title.setHint(tr("name").withStyle(ChatFormatting.DARK_GRAY));
		title.setResponder(
				v -> {
					if (editor != null && !v.equals(editor.design.title)) editor.title(v);
				});
		textBox = new EditBox(font, 0, 0, 84, 14, tr("lettering"));
		textBox.setMaxLength(96);
		textBox.setHint(tr("text_hint").withStyle(ChatFormatting.DARK_GRAY));
		textBox.setResponder(
				v -> {
					if (editor == null) return;
					Mark s = editor.selected();
					if (s != null && s.tool() == Tool.TEXT ? !v.equals(s.text()) : !v.equals(editor.text))
						editor.text(v);
				});
		rename = new EditBox(font, 0, 0, 60, 14, tr("layer_name"));
		rename.setMaxLength(32);
		rename.visible = false;
		hex = new EditBox(font, 0, 0, 46, 14, tr("hex"));
		hex.setMaxLength(7);
		hex.visible = false;
		hex.setResponder(
				v -> {
					if (overlay instanceof Picker p && hex.isFocused()) {
						Integer c = parseHex(v);
						if (c != null) {
							p.load(c);
							p.apply(c);
						}
					}
				});
		addWidget(title);
		addWidget(textBox);
		addWidget(rename);
		addWidget(hex);
		if (editor != null) {
			title.setValue(editor.design.title);
			textBox.setValue(editor.text);
		}
		overlay = null;
		renaming = -1;
		drag = Drag.NONE;
		stencils();
	}

	@Override
	protected void containerTick() {
		ticks++;
		if (editor == null && !menu.board().isEmpty()) load();
		if (editor == null) return;
		if (drag == Drag.PAINT && ticks % 3 == 0) editor.dwell();
		if (editor.dirty && editor.version != draftVersion && ticks >= draftAt) {
			if (!WorkshopClient.saveDraft(source, revision, editor.design)) error("draft_error");
			draftVersion = editor.version;
			draftAt = ticks + 40;
		}
		if (pending && ticks - pendingAt > 240) {
			pending = false;
			error("timeout");
		}
		toasts.removeIf(t -> t.until < ticks);
	}

	private void load() {
		source = menu.board().copy();
		board = source.getItem() instanceof GearItem item && item.gear == Gear.BOARD;
		revision = DesignData.revision(source);
		BoardDesign baseline = DesignData.read(source);
		BoardDesign draft = WorkshopClient.loadDraft(source, revision);
		editor = new Editor(draft == null ? baseline.copy() : draft, baseline, board);
		editor.notice = this::error;
		editor.layerName = n -> tr("layer_default", n).getString();
		editor.surface = 0;
		editor.ensureLayer();
		if (editor.dirty) toast(tr("draft_restored"), ACCENT);
		title.setValue(editor.design.title);
		textBox.setValue(editor.text);
	}

	private boolean creative() {
		return minecraft.player != null && minecraft.player.isCreative();
	}

	private int pigment() {
		return minecraft.player == null ? 0 : WorkshopMenu.available(minecraft.player, Workshop.PIGMENT);
	}

	private boolean affordable() {
		return creative() || pigment() >= editor.cost();
	}

	private boolean hasPaper() {
		return creative() || minecraft.player != null && WorkshopMenu.available(minecraft.player, Items.PAPER) > 0;
	}

	/** Uploads the design: 0 save, 1 save and make a blueprint, 3 save and take the board. */
	private void send(int operation) {
		if (editor == null || pending) return;
		endDrag();
		if (!affordable()) {
			toast(tr("pigment_short", editor.cost(), pigment()), DANGER);
			return;
		}
		if (operation == 1 && !hasPaper()) {
			error("paper");
			return;
		}
		try {
			byte[] data = editor.design.encode();
			int total = (data.length + WorkshopPayload.PART_SIZE - 1) / WorkshopPayload.PART_SIZE,
					batch = new Random().nextInt();
			pending = true;
			pendingAt = ticks;
			for (int i = 0; i < total; i++)
				ClientNetwork.send(
						new WorkshopPayload(
								menu.containerId,
								revision,
								batch,
								operation,
								i,
								total,
								Arrays.copyOfRange(
										data,
										i * WorkshopPayload.PART_SIZE,
										Math.min(data.length, (i + 1) * WorkshopPayload.PART_SIZE))));
		} catch (IOException ex) {
			pending = false;
			error("capacity");
		}
	}

	private void flip() {
		if (editor != null)
			ClientNetwork.send(new WorkshopPayload(menu.containerId, revision, 0, 2, 0, 1, new byte[0]));
	}

	public void result(WorkshopResultPayload r) {
		if (r.menu() != menu.containerId || editor == null) return;
		String message = r.message();
		if (message.equals("flipped")) {
			toast(tr("flipped"), ACCENT);
			return;
		}
		pending = false;
		if (message.equals("saved") || message.equals("template_saved") || message.equals("taken")) {
			WorkshopClient.deleteDraft(source, revision);
			revision = r.revision();
			editor.saved(minecraft.player.getName().getString());
			draftVersion = editor.version;
			toast(tr(message), GOOD);
		} else error(message);
	}

	@Override
	public void onClose() {
		endDrag();
		if (editor != null && editor.dirty) WorkshopClient.saveDraft(source, revision, editor.design);
		super.onClose();
	}

	@Override
	public void removed() {
		if (editor != null && editor.dirty) WorkshopClient.saveDraft(source, revision, editor.design);
		for (ResourceLocation l : new ResourceLocation[] {canvasLocation, ghostLocation, stencilLocation})
			if (l != null) minecraft.getTextureManager().release(l);
		canvasLocation = ghostLocation = stencilLocation = null;
		canvasTexture = ghostTexture = stencilTexture = null;
		super.removed();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private void toast(Component text, int color) {
		toasts.removeIf(t -> t.text.getString().equals(text.getString()));
		toasts.add(new Toast(text, color, ticks + 70));
		while (toasts.size() > 3) toasts.removeFirst();
	}

	private void error(String key) {
		toast(tr(key), DANGER);
	}

	private record Toast(Component text, int color, int until) {}

	// ---------------------------------------------------------------- textures

	private void refresh() {
		if (editor.version == renderedVersion && editor.surface == renderedSurface && canvasTexture != null)
			return;
		pixels = BoardRaster.render(editor.design, editor.surface, board);
		if (canvasTexture == null) {
			canvasTexture = new DynamicTexture(BoardDesign.WIDTH, BoardDesign.HEIGHT, false);
			canvasLocation = minecraft.getTextureManager().register("ski_workshop_canvas", canvasTexture);
		}
		upload(canvasTexture, pixels);
		preview = source.copy();
		try {
			DesignData.write(preview, editor.design);
		} catch (IOException ex) {
			error("capacity");
		}
		renderedVersion = editor.version;
		renderedSurface = editor.surface;
	}

	private static void upload(DynamicTexture texture, int[] argb) {
		NativeImage image = texture.getPixels();
		for (int y = 0; y < BoardDesign.HEIGHT; y++)
			for (int x = 0; x < BoardDesign.WIDTH; x++)
				image.setPixelRGBA(x, y, BoardTextures.abgr(argb[x + y * BoardDesign.WIDTH]));
		texture.upload();
	}

	/** Small white silhouettes of every stencil, tinted when drawn. */
	private void stencils() {
		if (stencilTexture != null) return;
		stencilTexture = new DynamicTexture(128, 16, true);
		NativeImage image = stencilTexture.getPixels();
		for (int i = 0; i < BoardRaster.STENCILS.size() && i < 8; i++)
			for (int y = 0; y < 16; y++)
				for (int x = 0; x < 16; x++) {
					boolean on = BoardRaster.stencil(BoardRaster.STENCILS.get(i), (x - 7.5) / 4.5, (y - 7.5) / 7.5);
					image.setPixelRGBA(i * 16 + x, y, on ? 0xffffffff : 0);
				}
		stencilTexture.upload();
		stencilLocation = minecraft.getTextureManager().register("ski_workshop_stencils", stencilTexture);
	}

	/** Renders the text or stencil the next click would place, so it can be seen before committing. */
	private boolean ghost(int x, int y) {
		Mode m = editor.mode;
		Tool t = m == Mode.TEXT ? Tool.TEXT : Tool.STENCIL;
		String label = t == Tool.TEXT ? editor.text : editor.stencil;
		if (label.isBlank()) return false;
		int size = editor.sizeOf(m), alpha = editor.opacityOf(m);
		String key = t + "|" + label + "|" + size + "|" + alpha + "|" + editor.primary + "|" + x + "|" + y
				+ "|" + editor.surface + "|" + editor.mirrorX + editor.mirrorY;
		if (!key.equals(ghostKey)) {
			Mark mark = new Mark(t, editor.primary, editor.secondary, size, alpha, 0, label, new int[] {x, y});
			List<Mark> all = new ArrayList<>();
			all.add(mark);
			all.addAll(editor.mirrors(mark));
			int[] argb = BoardRaster.render(Editor.sample(all, editor.surface, 0), editor.surface, board);
			if (ghostTexture == null) {
				ghostTexture = new DynamicTexture(BoardDesign.WIDTH, BoardDesign.HEIGHT, true);
				ghostLocation = minecraft.getTextureManager().register("ski_workshop_ghost", ghostTexture);
			}
			upload(ghostTexture, argb);
			ghostKey = key;
		}
		return true;
	}

	// ---------------------------------------------------------------- layout and view

	private void layout() {
		int avail = height - TOP - STATUS - 8;
		leftW = avail >= Mode.values().length * 22 ? 26 : 48;
		rightW = width >= 520 ? 140 : width >= 400 ? 112 : 96;
		canvasL = leftW;
		canvasR = width - rightW;
		canvasT = TOP + OPTIONS;
		canvasB = height - STATUS;
	}

	private BoardCanvasView view() {
		double r = canvasR, b = canvasB;
		// A fitted board that would sit under the 3D inset is fitted beside or above it instead.
		if (showPip && !threeDMain) {
			int[] p = pipRect();
			BoardCanvasView full = BoardCanvasView.fit(canvasL, canvasT, r, b, turns, 1, 0, 0);
			BoardCanvasView.Point a = full.toScreen(0, 0), c = full.toScreen(BoardDesign.WIDTH, BoardDesign.HEIGHT);
			if (Math.max(a.x(), c.x()) > p[0] && Math.max(a.y(), c.y()) > p[1]) {
				double beside = BoardCanvasView.fit(canvasL, canvasT, p[0] - 4, b, turns, 1, 0, 0).scale(),
						above = BoardCanvasView.fit(canvasL, canvasT, r, p[1] - 4, turns, 1, 0, 0).scale();
				if (beside >= above) r = p[0] - 4;
				else b = p[1] - 4;
			}
		}
		return BoardCanvasView.fit(canvasL, canvasT, r, b, turns, zoom, panX, panY);
	}

	private boolean inCanvas(double x, double y) {
		return x >= canvasL && x < canvasR && y >= canvasT && y < canvasB;
	}

	private void rotateCanvas(int by) {
		endDrag();
		turns = Math.floorMod(turns + by, 4);
		fitView();
	}

	private void resetView() {
		endDrag();
		turns = 0;
		fitView();
	}

	private void fitView() {
		zoom = 1;
		panX = panY = 0;
	}

	private int[] pipRect() {
		int w = Math.max(56, Math.min(110, (canvasR - canvasL) / 3)),
				h = Math.max(64, Math.min(140, (canvasB - canvasT) / 2));
		return new int[] {canvasR - w - 5, canvasB - h - 5, w, h};
	}

	private Component surfaceName(int s) {
		Component face = tr("face." + (s & 1));
		return board ? face : tr("side." + (s >> 1)).append(" · ").append(face);
	}

	// ---------------------------------------------------------------- immediate-mode widgets

	private static final class Hot {
		final int x, y, w, h;
		List<Component> tip;
		Runnable click, right, twice;
		DoubleConsumer slide;
		IntConsumer wheel;
		boolean enabled = true, safe, overlay, pip;

		Hot(int x, int y, int w, int h) {
			this.x = x;
			this.y = y;
			this.w = w;
			this.h = h;
		}

		boolean in(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}

		boolean same(Hot o) {
			return o != null && o.x == x && o.y == y && o.w == w && o.h == h;
		}

		Hot tip(List<Component> lines) {
			tip = lines;
			return this;
		}

		Hot tip(Component head, Component... rest) {
			return tip(WorkshopScreen.tip(head, rest));
		}

		Hot click(Runnable r) {
			click = r;
			return this;
		}

		Hot safe() {
			safe = true;
			return this;
		}
	}

	private Hot hot(int x, int y, int w, int h) {
		Hot hot = new Hot(x, y, w, h);
		hot.overlay = overlayPass;
		building.add(hot);
		return hot;
	}

	private boolean over(int mx, int my, int x, int y, int w, int h) {
		return (overlay == null || overlayPass) && drag == Drag.NONE && mx >= x && mx < x + w && my >= y && my < y + h;
	}

	private void icon(GuiGraphics g, int index, int x, int y, int color) {
		g.setColor((color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, (color >>> 24) / 255f);
		g.blit(ICONS, x, y, (float) (index % 8 * 16), (float) (index / 8 * 16), 16, 16, 128, 80);
		g.setColor(1, 1, 1, 1);
	}

	private Hot button(GuiGraphics g, int mx, int my, int x, int y, int w, int h, int icon, Component label, boolean enabled, boolean on) {
		boolean hover = enabled && over(mx, my, x, y, w, h);
		g.fill(x, y, x + w, y + h, !enabled ? 0xff19272f : on ? ACTIVE : hover ? HOVER : BUTTON);
		if (on) g.renderOutline(x, y, w, h, ACCENT);
		int fg = !enabled ? DIM : on ? 0xffffffff : TEXT;
		int lw = label == null ? 0 : font.width(label);
		int content = (icon >= 0 ? 16 : 0) + (icon >= 0 && label != null ? 3 : 0) + lw;
		int cx = x + (w - content) / 2;
		if (icon >= 0) {
			icon(g, icon, cx, y + (h - 16) / 2, fg);
			cx += 19;
		}
		if (label != null) g.drawString(font, label, icon >= 0 ? cx : x + (w - lw) / 2, y + (h - 8) / 2 + 1, fg, false);
		Hot hot = hot(x, y, w, h);
		hot.enabled = enabled;
		return hot;
	}

	private void swatch(GuiGraphics g, int x, int y, int w, int h, int color, boolean hover) {
		g.fill(x, y, x + w, y + h, hover ? 0xffffffff : 0xff0b141a);
		g.fill(x + 1, y + 1, x + w - 1, y + h - 1, color | 0xff000000);
	}

	/** A compact slider with its label and value printed inside; drag, click or scroll to change. */
	private void slider(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, IntSupplier get, int min, int max, IntConsumer set, IntFunction<String> show, List<Component> tip) {
		int value = get.getAsInt();
		boolean hover = over(mx, my, x, y, w, 14) || drag == Drag.SLIDER && dragHot != null && dragHot.x == x && dragHot.y == y;
		g.fill(x, y, x + w, y + 14, hover ? HOVER : BUTTON);
		int fill = (int) Math.round((w - 2) * (value - min) / (double) Math.max(1, max - min));
		g.fill(x + 1, y + 1, x + 1 + fill, y + 13, ACTIVE);
		g.fill(x + fill, y + 1, x + 1 + fill + 1, y + 13, ACCENT);
		String text = label.getString() + " " + show.apply(value);
		text = font.plainSubstrByWidth(text, w - 4);
		g.drawString(font, text, x + (w - font.width(text)) / 2, y + 3, TEXT, false);
		Hot hot = hot(x, y, w, 14).tip(tip);
		hot.slide = f -> set.accept(min + (int) Math.round(f * (max - min)));
		int step = Math.max(1, (max - min) / 32);
		hot.wheel = d -> set.accept(BoardDesign.clamp(get.getAsInt() + d * step, min, max));
	}

	private boolean room(int w) {
		return ox + w <= canvasR - 4;
	}

	// ---------------------------------------------------------------- rendering

	@Override
	protected void renderBg(GuiGraphics g, float dt, int mx, int my) {}

	@Override
	protected void renderLabels(GuiGraphics g, int mx, int my) {}

	@Override
	public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}

	@Override
	public void render(GuiGraphics g, int mx, int my, float dt) {
		layout();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		building = new ArrayList<>();
		overlayPass = false;
		g.fill(0, 0, width, height, 0xff0f1920);
		if (editor != null) refresh();
		canvas(g, mx, my);
		options(g, mx, my);
		tools(g, mx, my);
		topBar(g, mx, my);
		panel(g, mx, my);
		status(g);
		title.render(g, mx, my, dt);
		textBox.render(g, mx, my, dt);
		rename.render(g, mx, my, dt);
		if (overlay != null) {
			overlayPass = true;
			g.pose().pushPose();
			g.pose().translate(0, 0, 200);
			overlay.draw(g, mx, my);
			if (overlay instanceof Picker) hex.render(g, mx, my, dt);
			g.pose().popPose();
			overlayPass = false;
		}
		hots = building;
		tooltip(g, mx, my);
	}

	private void tooltip(GuiGraphics g, int mx, int my) {
		Hot h = pressedHot(mx, my);
		if (h == null || h.tip == null || drag != Drag.NONE || overlay != null && !h.overlay) {
			hoverKey = "";
			return;
		}
		String key = h.x + "," + h.y + "," + h.w + "," + h.h;
		if (!key.equals(hoverKey)) {
			hoverKey = key;
			hoverSince = Util.getMillis();
			return;
		}
		if (Util.getMillis() - hoverSince < 350) return;
		List<FormattedCharSequence> lines = new ArrayList<>();
		for (Component c : h.tip) lines.addAll(font.split(c, 220));
		g.pose().pushPose();
		g.pose().translate(0, 0, 300);
		g.renderTooltip(font, lines, mx, my);
		g.pose().popPose();
	}

	private void topBar(GuiGraphics g, int mx, int my) {
		g.fill(0, 0, width, TOP, BAR);
		g.fill(0, TOP - 1, width, TOP, LINE);
		int r = width - 2;
		r -= 20;
		button(g, mx, my, r, 1, 20, 20, I_CLOSE, null, true, false).tip(tr("close"), tr("close.hint")).click(this::onClose).safe();
		if (editor == null) {
			title.visible = false;
			g.drawString(font, tr("studio"), 6, 7, TEXT, false);
			return;
		}
		r -= 22;
		int menuX = r;
		button(g, mx, my, r, 1, 20, 20, I_MORE, null, true, overlay instanceof Menu).tip(tr("more"), tr("more.hint")).click(() -> openMenu(menuX + 20, TOP));
		// Save: the main action, showing what it costs and why it may not be possible.
		int cost = editor.cost();
		boolean free = creative() || cost == 0, pay = affordable();
		Component label =
				pending ? tr("saving_short") : !editor.dirty ? tr("saved_state") : free ? tr("save") : tr("save_cost", cost);
		int sw = font.width(label) + (editor.dirty || pending ? 14 : 30);
		r -= sw + 2;
		boolean enabled = editor.dirty && !pending && pay;
		boolean hover = enabled && over(mx, my, r, 2, sw, 18);
		int bg = !editor.dirty || pending ? 0xff19272f : !pay ? 0xff4a2a2a : hover ? 0xff26877b : 0xff1e6f66;
		g.fill(r, 2, r + sw, 20, bg);
		int tx = r + 7;
		if (!editor.dirty && !pending) {
			icon(g, I_CHECK, r + 5, 3, GOOD);
			tx = r + 23;
		}
		g.drawString(font, label, tx, 7, !editor.dirty || pending ? MUTED : !pay ? DANGER : 0xffffffff, false);
		Hot save = hot(r, 2, sw, 18);
		save.enabled = enabled;
		if (!editor.dirty) save.tip(tr("saved_state"), tr("saved_state.hint"));
		else if (!pay) save.tip(tr("save"), tr("pigment_short", cost, pigment()), tr("pigment"));
		else save.tip(tr("save"), tr(free ? "save.hint_free" : "save.hint", cost), tr("save.keys"));
		save.click(() -> send(0));
		// Left side: name, history, which surface is being painted.
		int faceW = Math.max(font.width(tr("face.0")), font.width(tr("face.1"))) + 12;
		int sideW = Math.max(font.width(tr("side.0")), font.width(tr("side.1"))) + 12;
		int fixed = 44 + 8 + faceW * 2 + (board ? 0 : sideW * 2 + 6);
		int tw = Math.max(40, Math.min(160, r - 10 - fixed - 4));
		title.visible = true;
		title.setX(4);
		title.setY(3);
		title.setWidth(tw);
		if (!title.isFocused() && !title.getValue().equals(editor.design.title)) title.setValue(editor.design.title);
		int x = 4 + tw + 4;
		button(g, mx, my, x, 1, 20, 20, I_UNDO, null, editor.canUndo(), false).tip(tr("undo"), tr("undo.hint")).click(editor::undo);
		button(g, mx, my, x + 22, 1, 20, 20, I_REDO, null, editor.canRedo(), false).tip(tr("redo"), tr("redo.hint")).click(editor::redo);
		x += 44 + 8;
		if (!board) {
			for (int side : new int[] {1, 0}) {
				int target = editor.surface & 1 | side << 1;
				button(g, mx, my, x, 3, sideW, 16, -1, tr("side." + side), true, editor.surface >> 1 == side)
						.tip(tr("side." + side), tr("side.hint"))
						.click(() -> switchSurface(target));
				x += sideW;
			}
			x += 6;
		}
		for (int face = 0; face < 2; face++) {
			int target = editor.surface & 2 | face;
			button(g, mx, my, x, 3, faceW, 16, -1, tr("face." + face), true, (editor.surface & 1) == face)
					.tip(tr("face." + face), tr("face.hint"))
					.click(() -> switchSurface(target));
			x += faceW;
		}
	}

	private void switchSurface(int target) {
		endDrag();
		editor.surface(target);
	}

	private void tools(GuiGraphics g, int mx, int my) {
		g.fill(0, TOP, leftW, canvasB, PANEL);
		g.fill(leftW - 1, TOP, leftW, canvasB, LINE);
		if (editor == null) return;
		int cols = leftW == 26 ? 1 : 2;
		Mode[] modes = Mode.values();
		boolean alt = hasAltDown() && editor.mode != Mode.EYEDROPPER;
		for (int i = 0; i < modes.length; i++) {
			Mode m = modes[i];
			int x = 3 + i % cols * 22, y = TOP + 4 + i / cols * 22;
			boolean on = alt ? m == Mode.EYEDROPPER : editor.mode == m;
			button(g, mx, my, x, y, 20, 20, m.icon, null, true, on)
					.tip(tr("tool." + m.id()).append(" (" + m.key + ")"), tr("tool." + m.id() + ".hint"))
					.click(() -> {
						endDrag();
						editor.mode(m);
					});
		}
	}

	private void options(GuiGraphics g, int mx, int my) {
		g.fill(canvasL, TOP, canvasR, canvasT, 0xff1a2933);
		g.fill(canvasL, canvasT - 1, canvasR, canvasT, LINE);
		textBox.visible = false;
		if (editor == null) return;
		g.enableScissor(canvasL, TOP, canvasR, canvasT);
		int y = TOP + 3;
		ox = canvasL + 4;
		Mode m = editor.mode;
		Mark sel = editor.selected();
		if (sel != null && (m == Mode.SELECT || m == Mode.TEXT || m == Mode.STENCIL || m == Mode.EYEDROPPER)) {
			selectionOptions(g, mx, my, sel, y);
		} else {
			switch (m) {
				case SELECT, EYEDROPPER -> note(g, tr("hint." + m.id()), y);
				case SHAPE -> {
					Tool[] kinds = {Tool.LINE, Tool.RECTANGLE, Tool.ELLIPSE};
					int[] icons = {I_LINE, I_RECT, I_ELLIPSE};
					for (int i = 0; i < 3; i++) {
						Tool k = kinds[i];
						if (!room(18)) break;
						button(g, mx, my, ox, y - 1, 18, 16, icons[i], null, true, editor.shape == k)
								.tip(tr("tool." + k.name().toLowerCase(Locale.ROOT)), tr("shape.hint"))
								.click(() -> editor.shape = k);
						ox += 18;
					}
					ox += 6;
				}
				case STENCIL -> stencilPicker(g, mx, my, y);
				case TEXT -> textField(y, editor.text);
				case GRADIENT -> {
					if (room(52)) {
						colorChip(g, mx, my, ox, y, Target.PRIMARY);
						g.drawString(font, "→", ox + 17, y + 3, MUTED, false);
						colorChip(g, mx, my, ox + 25, y, Target.SECONDARY);
						button(g, mx, my, ox + 41, y - 1, 16, 16, I_SWAP, null, true, false)
								.tip(tr("swap_colors"), tr("swap_colors.hint"))
								.click(editor::swapColors);
						ox += 63;
					}
				}
				case TAPE -> {
					int w = font.width(tr("untape")) + 12;
					if (room(w)) {
						button(g, mx, my, ox, y - 1, w, 16, -1, tr("untape"), editor.taped(), false)
								.tip(tr("untape"), tr("untape.hint"))
								.click(editor::untape);
						ox += w + 6;
					}
				}
				default -> {}
			}
			if (m.sized() && (m != Mode.SHAPE || editor.shape == Tool.LINE)) sizeSlider(g, mx, my, y);
			if (m.tinted()) opacitySlider(g, mx, my, y);
			if (m.mirrored()) mirrors(g, mx, my, y);
		}
		g.disableScissor();
	}

	private void note(GuiGraphics g, Component text, int y) {
		g.drawString(font, font.plainSubstrByWidth(text.getString(), canvasR - ox - 4), ox, y + 4, MUTED, false);
	}

	private void textField(int y, String value) {
		int w = Math.min(96, canvasR - ox - 4);
		if (w < 30) return;
		textBox.visible = true;
		textBox.setX(ox);
		textBox.setY(y);
		textBox.setWidth(w);
		if (!textBox.isFocused() && !textBox.getValue().equals(value)) textBox.setValue(value);
		ox += w + 6;
	}

	private void stencilPicker(GuiGraphics g, int mx, int my, int y) {
		for (int i = 0; i < BoardRaster.STENCILS.size() && i < 8; i++) {
			if (!room(16)) break;
			String name = BoardRaster.STENCILS.get(i);
			boolean on = editor.stencil.equals(name);
			boolean hover = over(mx, my, ox, y - 1, 16, 16);
			g.fill(ox, y - 1, ox + 16, y + 15, on ? ACTIVE : hover ? HOVER : BUTTON);
			if (on) g.renderOutline(ox, y - 1, 16, 16, ACCENT);
			int c = editor.primary;
			g.setColor((c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, 1);
			g.blit(stencilLocation, ox, y - 1, (float) (i * 16), 0f, 16, 16, 128, 16);
			g.setColor(1, 1, 1, 1);
			hot(ox, y - 1, 16, 16).tip(tr("stencil." + name), tr("stencil.hint")).click(() -> editor.stencil(name));
			ox += 17;
		}
		ox += 5;
	}

	private void sizeSlider(GuiGraphics g, int mx, int my, int y) {
		if (!room(72)) return;
		Mode range = editor.sizeRange();
		slider(g, mx, my, ox, y, 72, tr("label.size"), editor::size, range.min, range.max, editor::size, Integer::toString,
				tip(tr("label.size"), tr("label.size.hint")));
		ox += 76;
	}

	private void opacitySlider(GuiGraphics g, int mx, int my, int y) {
		if (!room(72)) return;
		slider(g, mx, my, ox, y, 72, tr("label.opacity"), editor::opacity, 1, 255, editor::opacity,
				v -> Math.round(v * 100 / 255f) + "%", tip(tr("label.opacity"), tr("label.opacity.hint")));
		ox += 76;
	}

	private void mirrors(GuiGraphics g, int mx, int my, int y) {
		if (!room(38)) return;
		ox += 2;
		button(g, mx, my, ox, y - 1, 18, 16, I_MIRROR_X, null, true, editor.mirrorX)
				.tip(tr("symmetry.1"), tr("symmetry.1.hint"))
				.click(() -> editor.mirrorX ^= true);
		button(g, mx, my, ox + 19, y - 1, 18, 16, I_MIRROR_Y, null, true, editor.mirrorY)
				.tip(tr("symmetry.2"), tr("symmetry.2.hint"))
				.click(() -> editor.mirrorY ^= true);
		ox += 42;
	}

	private record Act(int icon, String label, String key, Runnable run) {}

	private void selectionOptions(GuiGraphics g, int mx, int my, Mark sel, int y) {
		if (sel.tool() == Tool.TEXT) textField(y, sel.text());
		if (sel.tool() == Tool.STENCIL) stencilPicker(g, mx, my, y);
		List<Act> acts =
				List.of(
						new Act(I_CCW, null, "sel.rotate_left", () -> editor.rotateSelected(-15)),
						new Act(I_CW, null, "sel.rotate_right", () -> editor.rotateSelected(15)),
						new Act(-1, "−", "sel.shrink", () -> editor.scaleSelected(0.9)),
						new Act(-1, "+", "sel.grow", () -> editor.scaleSelected(1 / 0.9)),
						new Act(I_UP, null, "sel.raise", () -> editor.orderSelected(true)),
						new Act(I_DOWN, null, "sel.lower", () -> editor.orderSelected(false)),
						new Act(I_TRASH, null, "sel.delete", editor::deleteSelected));
		for (Act a : acts) {
			if (!room(18)) break;
			button(g, mx, my, ox, y - 1, 18, 16, a.icon, a.label == null ? null : Component.literal(a.label), true, false)
					.tip(tr(a.key), tr(a.key + ".hint"))
					.click(a.run);
			ox += 18;
		}
		ox += 6;
		if (Editor.sizedMark(sel)) sizeSlider(g, mx, my, y);
		opacitySlider(g, mx, my, y);
	}

	private void colorChip(GuiGraphics g, int mx, int my, int x, int y, Target target) {
		boolean hover = over(mx, my, x, y, 14, 14);
		swatch(g, x, y, 14, 14, target == Target.PRIMARY ? editor.primary : editor.secondary, hover);
		hot(x, y, 14, 14)
				.tip(tr(target == Target.PRIMARY ? "primary" : "secondary"), tr("color.hint"))
				.click(() -> openPicker(target, x, y + 16));
	}

	private void canvas(GuiGraphics g, int mx, int my) {
		g.fill(canvasL, canvasT, canvasR, canvasB, CANVAS);
		if (editor == null) {
			Component text = tr("loading");
			g.drawString(font, text, (canvasL + canvasR - font.width(text)) / 2, (canvasT + canvasB) / 2, MUTED, false);
			return;
		}
		g.enableScissor(canvasL, canvasT, canvasR, canvasB);
		if (threeDMain) {
			board3d(g, (canvasL + canvasR) / 2.0, (canvasT + canvasB) / 2.0,
					(float) Math.min((canvasB - canvasT) * 0.48, (canvasR - canvasL - 12) * 0.5), spin);
			Component hint = tr("preview_hint");
			g.drawString(font, hint, (canvasL + canvasR - font.width(hint)) / 2, canvasT + 6, MUTED, false);
		} else flat(g, mx, my);
		g.disableScissor();
		viewControls(g, mx, my);
		pip(g, mx, my);
		int y = canvasT + 6;
		for (Toast t : toasts) {
			int w = Math.min(canvasR - canvasL - 16, font.width(t.text) + 16);
			int x = (canvasL + canvasR - w) / 2;
			g.fill(x, y, x + w, y + 16, 0xf0101b23);
			g.fill(x, y, x + 2, y + 16, t.color);
			g.drawString(font, font.plainSubstrByWidth(t.text.getString(), w - 12), x + 8, y + 4, t.color, false);
			y += 18;
		}
	}

	private void docPose(GuiGraphics g, BoardCanvasView view) {
		g.pose().translate(view.centerX(), view.centerY(), 0);
		g.pose().mulPose(Axis.ZP.rotationDegrees(view.quarterTurns() * 90));
		g.pose().scale((float) view.scale(), (float) view.scale(), 1);
		g.pose().translate(-BoardDesign.WIDTH / 2f, -BoardDesign.HEIGHT / 2f, 0);
	}

	/** Whether the cursor is on bare canvas, not over a control drawn on top of it. */
	private boolean bare(int mx, int my) {
		if (!inCanvas(mx, my) || overlay != null) return false;
		Hot h = pressedHot(mx, my);
		return h == null;
	}

	private void flat(GuiGraphics g, int mx, int my) {
		BoardCanvasView view = view();
		BoardCanvasView.Point doc = view.toDocument(mx, my);
		int px = (int) Math.floor(doc.x()), py = (int) Math.floor(doc.y());
		boolean inDoc = px >= 0 && px < BoardDesign.WIDTH && py >= 0 && py < BoardDesign.HEIGHT;
		boolean free = bare(mx, my);
		boolean picking = editor.mode == Mode.EYEDROPPER || hasAltDown() || hasControlDown();
		Mark sel = editor.selected();
		boolean ghost =
				free && inDoc && drag == Drag.NONE && !picking && !spaceDown
						&& (editor.mode == Mode.TEXT || editor.mode == Mode.STENCIL)
						&& (sel == null || handleAt(mx, my) == 0)
						&& ghost(px, py);
		g.pose().pushPose();
		docPose(g, view);
		g.fill(-1, -1, BoardDesign.WIDTH + 1, BoardDesign.HEIGHT + 1, 0x22000000);
		g.blit(canvasLocation, 0, 0, 0f, 0f, BoardDesign.WIDTH, BoardDesign.HEIGHT, BoardDesign.WIDTH, BoardDesign.HEIGHT);
		if (ghost) {
			g.setColor(1, 1, 1, 0.7f);
			g.blit(ghostLocation, 0, 0, 0f, 0f, BoardDesign.WIDTH, BoardDesign.HEIGHT, BoardDesign.WIDTH, BoardDesign.HEIGHT);
			g.setColor(1, 1, 1, 1);
		}
		if (!hideBindings && editor.surface % 2 == 0) {
			if (board) {
				g.fill(17, 148, 111, 190, 0x99536571);
				g.fill(17, 321, 111, 363, 0x99536571);
			} else g.fill(25, 270, 103, 310, 0x99536571);
		}
		List<Mark> marks = editor.layer().marks;
		int from = 0;
		for (int i = 0; i < marks.size(); i++) if (marks.get(i).tool() == Tool.UNTAPE) from = i + 1;
		for (int i = from; i < marks.size(); i++) {
			Mark m = marks.get(i);
			if (m.tool() != Tool.TAPE || m.points().length < 4) continue;
			int[] p = m.points();
			g.fill(Math.min(p[0], p[2]), Math.min(p[1], p[3]), Math.max(p[0], p[2]) + 1, Math.max(p[1], p[3]) + 1, 0x77f3dc88);
		}
		g.pose().popPose();
		// Mirror guides show where the copy will land.
		if (editor.mode.mirrored()) {
			if (editor.mirrorX) guide(g, view, BoardDesign.WIDTH / 2.0, 0, BoardDesign.WIDTH / 2.0, BoardDesign.HEIGHT);
			if (editor.mirrorY) guide(g, view, 0, BoardDesign.HEIGHT / 2.0, BoardDesign.WIDTH, BoardDesign.HEIGHT / 2.0);
		}
		if (editor.mode == Mode.SELECT && free && drag == Drag.NONE && inDoc) {
			int[] hit = editor.pick(doc.x(), doc.y(), 3 / view.scale());
			if (hit != null && (hit[0] != editor.selLayer || hit[1] != editor.selMark))
				outline(g, view, MarkShape.box(editor.layer(hit[0]).marks.get(hit[1])), 0x99ffffff, false);
		}
		if (sel != null) outline(g, view, MarkShape.box(sel), ACCENT, true);
		if (!free && drag != Drag.PAINT) return;
		if (picking) {
			cross(g, mx, my, 0xffffffff);
			if (inDoc) {
				int c = pixels[px + py * BoardDesign.WIDTH];
				if ((c >>> 24) != 0) swatch(g, mx + 8, my - 18, 12, 12, c, false);
			}
			return;
		}
		Mode m = editor.mode;
		if (m == Mode.PEN || m == Mode.BRUSH || m == Mode.SPRAY || m == Mode.ERASER || m == Mode.SHAPE && editor.shape == Tool.LINE) {
			int size = editor.sizeOf(m);
			double r = (m == Mode.PEN ? Math.max(1, size / 2) : size) * view.scale();
			if (r < 3) cross(g, mx, my, 0xddffffff);
			else circle(g, mx, my, r, 0xddffffff);
		} else if (m != Mode.SELECT && !ghost) cross(g, mx, my, 0xddffffff);
	}

	private void guide(GuiGraphics g, BoardCanvasView view, double ax, double ay, double bx, double by) {
		BoardCanvasView.Point a = view.toScreen(ax, ay), b = view.toScreen(bx, by);
		int x0 = (int) Math.round(Math.min(a.x(), b.x())), x1 = (int) Math.round(Math.max(a.x(), b.x()));
		int y0 = (int) Math.round(Math.min(a.y(), b.y())), y1 = (int) Math.round(Math.max(a.y(), b.y()));
		if (x1 - x0 > y1 - y0) for (int x = x0; x < x1; x += 6) g.fill(x, y0, Math.min(x1, x + 3), y0 + 1, 0x88ffffff);
		else for (int y = y0; y < y1; y += 6) g.fill(x0, y, x0 + 1, Math.min(y1, y + 3), 0x88ffffff);
	}

	private void cross(GuiGraphics g, int x, int y, int color) {
		g.fill(x - 4, y, x - 1, y + 1, color);
		g.fill(x + 2, y, x + 5, y + 1, color);
		g.fill(x, y - 4, x + 1, y - 1, color);
		g.fill(x, y + 2, x + 1, y + 5, color);
	}

	private void circle(GuiGraphics g, double cx, double cy, double r, int color) {
		int n = (int) Math.max(16, Math.min(120, r * 3));
		for (int i = 0; i < n; i++) {
			double a = i * Math.PI * 2 / n;
			int x = (int) Math.round(cx + Math.cos(a) * r), y = (int) Math.round(cy + Math.sin(a) * r);
			g.fill(x, y, x + 1, y + 1, color);
		}
	}

	/** Draws a mark's box in screen space, with scale and rotate handles when it is selected. */
	private void outline(GuiGraphics g, BoardCanvasView view, MarkShape.Box b, int color, boolean handles) {
		BoardCanvasView.Point c = view.toScreen(b.cx(), b.cy());
		int hx = (int) Math.round(b.hx() * view.scale()) + 1, hy = (int) Math.round(b.hy() * view.scale()) + 1;
		g.pose().pushPose();
		g.pose().translate(c.x(), c.y(), 0);
		g.pose().mulPose(Axis.ZP.rotationDegrees(b.angle() + view.quarterTurns() * 90));
		g.renderOutline(-hx, -hy, hx * 2, hy * 2, color);
		if (handles) {
			for (int sx : new int[] {-1, 1})
				for (int sy : new int[] {-1, 1}) {
					int x = sx * hx - (sx > 0 ? 1 : 0), y = sy * hy - (sy > 0 ? 1 : 0);
					g.fill(x - 3, y - 3, x + 4, y + 4, color);
					g.fill(x - 2, y - 2, x + 3, y + 3, 0xffffffff);
				}
			g.fill(0, -hy - 11, 1, -hy, color);
			g.fill(-3, -hy - 17, 4, -hy - 10, color);
			g.fill(-2, -hy - 16, 3, -hy - 11, 0xffffffff);
		}
		g.pose().popPose();
	}

	/** Which part of the selection is under the cursor: 0 none, 1 body, 2 a corner, 3 the rotate knob. */
	private int handleAt(double mx, double my) {
		Mark sel = editor.selected();
		if (sel == null || threeDMain) return 0;
		BoardCanvasView view = view();
		MarkShape.Box b = MarkShape.box(sel);
		BoardCanvasView.Point c = view.toScreen(b.cx(), b.cy());
		double hx = Math.round(b.hx() * view.scale()) + 1, hy = Math.round(b.hy() * view.scale()) + 1;
		double a = Math.toRadians(b.angle() + view.quarterTurns() * 90), co = Math.cos(a), si = Math.sin(a);
		double dx = mx - c.x(), dy = my - c.y();
		double u = dx * co + dy * si, v = -dx * si + dy * co;
		if (Math.hypot(u, v + hy + 13) <= 5) return 3;
		if (Math.abs(Math.abs(u) - hx) <= 4 && Math.abs(Math.abs(v) - hy) <= 4) return 2;
		if (Math.abs(u) <= hx + 2 && Math.abs(v) <= hy + 2) return 1;
		return 0;
	}

	private void board3d(GuiGraphics g, double cx, double cy, float s, double yaw) {
		g.flush();
		Lighting.setupForEntityInInventory();
		g.pose().pushPose();
		g.pose().translate(cx, cy, 150);
		g.pose().scale(s, -s, s);
		g.pose().mulPose(Axis.XP.rotationDegrees(-65));
		g.pose().mulPose(Axis.YP.rotationDegrees((float) yaw));
		if (editor.surface % 2 == 1) g.pose().mulPose(Axis.ZP.rotationDegrees(180));
		WorkshopRenderer.renderBoard(preview, g.pose(), g.bufferSource(), 0xf000f0, hideBindings);
		g.flush();
		g.pose().popPose();
		Lighting.setupFor3DItems();
		// The model wrote depth; clear it so the flat UI drawn afterwards is never hidden behind it.
		RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
	}

	private void viewControls(GuiGraphics g, int mx, int my) {
		int x = canvasL + 4, y = canvasB - 22;
		if (!threeDMain) {
			button(g, mx, my, x, y, 18, 18, I_CCW, null, true, false).tip(tr("view.ccw"), tr("view.ccw.hint")).click(() -> rotateCanvas(-1)).safe();
			button(g, mx, my, x + 19, y, 18, 18, I_CW, null, true, false).tip(tr("view.cw"), tr("view.cw.hint")).click(() -> rotateCanvas(1)).safe();
			button(g, mx, my, x + 38, y, 18, 18, I_FIT, null, true, false).tip(tr("view.fit"), tr("view.fit.hint")).click(this::resetView).safe();
			String z = Math.round(zoom * 100) + "%";
			int zw = Math.max(30, font.width(z) + 8);
			button(g, mx, my, x + 57, y, zw, 18, -1, Component.literal(z), true, false).tip(tr("view.zoom"), tr("view.zoom.hint")).click(this::fitView).safe();
			x += 57 + zw + 5;
		}
		button(g, mx, my, x, y, 18, 18, I_BINDINGS, null, true, !hideBindings)
				.tip(tr("view.bindings"), tr("bindings_hint"))
				.click(() -> hideBindings ^= true)
				.safe();
		button(g, mx, my, x + 19, y, 18, 18, I_CUBE, null, true, showPip)
				.tip(tr("view.pip"), tr("view.pip.hint"))
				.click(() -> showPip ^= true)
				.safe();
	}

	private void pip(GuiGraphics g, int mx, int my) {
		if (!showPip) return;
		int[] r = pipRect();
		int x = r[0], y = r[1], w = r[2], h = r[3];
		boolean hover = over(mx, my, x, y, w, h) || drag == Drag.PIP;
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, hover ? ACCENT : LINE);
		g.fill(x, y, x + w, y + h, 0xff0d171e);
		g.enableScissor(x, y, x + w, y + h);
		if (threeDMain) {
			double s = Math.min((w - 10) / (double) BoardDesign.WIDTH, (h - 14) / (double) BoardDesign.HEIGHT);
			int bw = (int) Math.round(BoardDesign.WIDTH * s), bh = (int) Math.round(BoardDesign.HEIGHT * s);
			g.blit(canvasLocation, x + (w - bw) / 2, y + 10 + (h - 10 - bh) / 2, bw, bh, 0f, 0f, BoardDesign.WIDTH, BoardDesign.HEIGHT,
					BoardDesign.WIDTH, BoardDesign.HEIGHT);
		} else board3d(g, x + w / 2.0, y + h / 2.0 + 4, (float) Math.min(h * 0.46, w * 0.5), spin);
		g.disableScissor();
		g.drawString(font, tr(threeDMain ? "pip.flat" : "pip.3d"), x + 4, y + 3, MUTED, false);
		Hot hot = hot(x, y, w, h).tip(tr("view.pip"), tr(threeDMain ? "pip.flat.hint" : "pip.3d.hint")).safe();
		hot.pip = true;
	}

	private void panel(GuiGraphics g, int mx, int my) {
		int x0 = canvasR;
		g.fill(x0, TOP, width, canvasB, PANEL);
		g.fill(x0, TOP, x0 + 1, canvasB, LINE);
		listArea = new int[4];
		boardArea = new int[4];
		if (editor == null) return;
		int x = x0 + 6, w = rightW - 12, y = TOP + 5;
		// Colours: what the next stroke uses, a fixed palette and the colours used lately.
		boolean hp = over(mx, my, x, y, 24, 18), hs = over(mx, my, x + 28, y + 5, 16, 13);
		swatch(g, x + 28, y + 5, 16, 13, editor.secondary, hs);
		swatch(g, x, y, 24, 18, editor.primary, hp);
		int py = y;
		hot(x, y, 24, 18).tip(tr("primary"), tr("color.hint")).click(() -> openPicker(Target.PRIMARY, x, py + 20));
		hot(x + 28, y + 5, 16, 13).tip(tr("secondary"), tr("secondary.hint")).click(() -> openPicker(Target.SECONDARY, x, py + 20));
		button(g, mx, my, x + 47, y + 1, 18, 16, I_SWAP, null, true, false).tip(tr("swap_colors"), tr("swap_colors.hint")).click(editor::swapColors);
		String code = hexOf(editor.primary);
		if (x + 69 + font.width(code) <= x + w) g.drawString(font, code, x + 69, y + 5, MUTED, false);
		y += 22;
		int cell = w / 8;
		for (int i = 0; i < COLORS.length; i++) {
			int c = COLORS[i], cx = x + i % 8 * cell, cy = y + i / 8 * cell;
			swatch(g, cx, cy, cell - 1, cell - 1, c, over(mx, my, cx, cy, cell - 1, cell - 1) || (editor.primary | 0xff000000) == c);
			Hot hot = hot(cx, cy, cell - 1, cell - 1).tip(tr("palette"), tr("palette.hint")).click(() -> pickColor(c));
			hot.right = () -> editor.secondary = c;
		}
		y += cell * 2 + 1;
		if (!editor.recent.isEmpty()) {
			for (int i = 0; i < editor.recent.size() && i < 8; i++) {
				int c = editor.recent.get(i), cx = x + i * cell;
				swatch(g, cx, y, cell - 1, cell - 4, c, over(mx, my, cx, y, cell - 1, cell - 4));
				Hot hot = hot(cx, y, cell - 1, cell - 4).tip(tr("recent"), tr("palette.hint")).click(() -> pickColor(c));
				hot.right = () -> editor.secondary = c;
			}
			y += cell - 2;
		}
		y += 4;
		g.fill(x0 + 1, y, width, y + 1, LINE);
		y += 3;
		// Tabs.
		int half = (rightW - 8) / 2;
		button(g, mx, my, x0 + 4, y, half, 15, -1, tr("tab.layers"), true, tab == 0).click(() -> tab = 0).safe();
		button(g, mx, my, x0 + 4 + half, y, rightW - 8 - half, 15, -1, tr("tab.board"), true, tab == 1).click(() -> tab = 1).safe();
		y += 18;
		if (tab == 0) layers(g, mx, my, x0 + 4, y, rightW - 8);
		else boardTab(g, mx, my, x0 + 4, y, rightW - 8);
	}

	private void pickColor(int c) {
		editor.color(c);
		editor.remember(c);
		editor.seal();
	}

	private void layers(GuiGraphics g, int mx, int my, int x, int y0, int w) {
		int footer = canvasB - 36;
		List<Integer> rows = new ArrayList<>(editor.layers());
		Collections.reverse(rows);
		int rowH = 16, listH = Math.max(rowH, footer - y0 - 2);
		listMax = Math.max(0, rows.size() * rowH - listH);
		listScroll = BoardDesign.clamp(listScroll, 0, listMax);
		listArea = new int[] {x, y0, x + w, y0 + listH};
		g.enableScissor(x, y0, x + w, y0 + listH);
		rename.visible = false;
		for (int i = 0; i < rows.size(); i++) {
			int ry = y0 + i * rowH - listScroll;
			if (ry + rowH <= y0 || ry >= y0 + listH) continue;
			int index = rows.get(i);
			Layer l = editor.layer(index);
			boolean cur = index == editor.layer;
			boolean hover = over(mx, my, x, ry, w, rowH - 1) && my >= y0 && my < y0 + listH;
			g.fill(x, ry, x + w, ry + rowH - 1, cur ? ACTIVE : hover ? HOVER : BUTTON);
			if (cur) g.fill(x, ry, x + 2, ry + rowH - 1, ACCENT);
			icon(g, l.visible ? I_EYE : I_EYE_OFF, x + 1, ry - 1, l.visible ? TEXT : DIM);
			icon(g, l.locked ? I_LOCK : I_UNLOCK, x + 16, ry - 1, l.locked ? WARN : 0x55ffffff);
			hot(x, ry, 16, rowH - 1).tip(tr(l.visible ? "hide_layer" : "show_layer"), tr("visible.hint")).click(() -> editor.toggleVisible(index));
			hot(x + 16, ry, 16, rowH - 1).tip(tr(l.locked ? "unlock" : "lock"), tr("lock.hint")).click(() -> editor.toggleLock(index));
			String count = Integer.toString(l.marks.size());
			int cw = font.width(count);
			int nameX = x + 34, nameW = w - 34 - cw - 6;
			if (renaming == index) {
				rename.visible = true;
				rename.setX(nameX - 2);
				rename.setY(ry + 1);
				rename.setWidth(w - 34);
			} else {
				g.drawString(font, font.plainSubstrByWidth(l.name, nameW), nameX, ry + 4, l.visible ? TEXT : MUTED, false);
				g.drawString(font, count, x + w - cw - 3, ry + 4, DIM, false);
				Hot row = hot(nameX - 2, ry, w - 32, rowH - 1).tip(Component.literal(l.name), tr("layer.hint", l.marks.size()));
				row.click = () -> {
					endDrag();
					editor.chooseLayer(index);
				};
				row.twice = () -> startRename(index);
			}
		}
		g.disableScissor();
		if (listMax > 0) {
			int track = listH, thumb = Math.max(10, track * track / (track + listMax));
			int ty = y0 + (track - thumb) * listScroll / listMax;
			g.fill(x + w + 1, ty, x + w + 3, ty + thumb, ACCENT);
		}
		// Footer: layer actions and the layer's own opacity.
		int fy = footer;
		List<Integer> own = editor.layers();
		int at = own.indexOf(editor.layer);
		int bw = 20;
		button(g, mx, my, x, fy, bw, 16, I_PLUS, null, editor.design.layers.size() < BoardDesign.MAX_LAYERS, false)
				.tip(tr("add_layer"), tr("add_layer.hint"))
				.click(editor::addLayer);
		button(g, mx, my, x + bw + 1, fy, bw, 16, I_TRASH, null, own.size() > 1, false)
				.tip(tr("remove_layer"), tr("remove_layer.hint"))
				.click(() -> {
					int index = editor.layer;
					Layer l = editor.layer(index);
					if (l.marks.isEmpty()) editor.removeLayer(index);
					else confirm(tr("confirm.delete_layer", l.name, l.marks.size()), () -> editor.removeLayer(index));
				});
		button(g, mx, my, x + (bw + 1) * 2, fy, bw, 16, I_UP, null, at < own.size() - 1, false)
				.tip(tr("layer_up"), tr("layer_up.hint"))
				.click(() -> editor.moveLayer(editor.layer, true));
		button(g, mx, my, x + (bw + 1) * 3, fy, bw, 16, I_DOWN, null, at > 0, false)
				.tip(tr("layer_down"), tr("layer_down.hint"))
				.click(() -> editor.moveLayer(editor.layer, false));
		slider(g, mx, my, x, fy + 19, w, tr("label.layer_opacity"), () -> editor.layer().opacity, 0, 255,
				v -> editor.layerOpacity(editor.layer, v), v -> Math.round(v * 100 / 255f) + "%",
				tip(tr("label.layer_opacity"), tr("label.layer_opacity.hint")));
	}

	private void startRename(int index) {
		renaming = index;
		rename.setValue(editor.layer(index).name);
		rename.visible = true;
		setFocused(rename);
		rename.moveCursorToEnd(false);
		rename.setHighlightPos(0);
	}

	private void commitRename() {
		if (renaming >= 0 && renaming < editor.design.layers.size()) {
			String name = rename.getValue().trim();
			if (!name.isEmpty()) editor.rename(renaming, name);
			editor.seal();
		}
		renaming = -1;
		rename.visible = false;
	}

	private void boardTab(GuiGraphics g, int mx, int my, int x, int y0, int w) {
		boardArea = new int[] {x, y0, x + w, canvasB};
		g.enableScissor(x - 4, y0, width, canvasB);
		int y = y0 + 2 - boardScroll;
		y = header(g, tr("board.paint"), x, y);
		y = colorRow(g, mx, my, x, y, w, tr("base_color"), surfaceName(editor.surface), editor.design.base[editor.surface], Target.BASE);
		y = colorRow(g, mx, my, x, y, w, tr("edge_color"), null, editor.design.edge, Target.EDGE);
		y = colorRow(g, mx, my, x, y, w, tr("binding_color"), null, editor.design.binding, Target.BINDING);
		y = header(g, tr("board.finish"), x, y + 4);
		Finish[] finishes = Finish.values();
		int bw = (w - 1) / 2;
		for (int i = 0; i < finishes.length; i++) {
			Finish f = finishes[i];
			String id = f.name().toLowerCase(Locale.ROOT);
			button(g, mx, my, x + i % 2 * (bw + 1), y + i / 2 * 17, bw, 16, -1, tr("finish." + id), true, editor.design.finish == f)
					.tip(tr("finish." + id), tr("finish." + id + ".hint"))
					.click(() -> editor.finish(f));
		}
		y += (finishes.length + 1) / 2 * 17 + 2;
		y = header(g, tr("board.presets"), x, y + 2);
		int tw = (w - 4) / 3;
		String[] names = {"alpine", "race", "aurora"};
		for (int i = 0; i < 3; i++) {
			Mark grad = Editor.preset(i, editor.board).getFirst();
			int tx = x + i * (tw + 2);
			boolean hover = over(mx, my, tx, y, tw, 34);
			g.fill(tx, y, tx + tw, y + 24, hover ? 0xffffffff : 0xff0b141a);
			g.fillGradient(tx + 1, y + 1, tx + tw - 1, y + 23, grad.color(), grad.second());
			Component n = tr("preset." + names[i]);
			g.drawString(font, font.plainSubstrByWidth(n.getString(), tw), tx + (tw - Math.min(tw, font.width(n))) / 2, y + 26, hover ? TEXT : MUTED, false);
			int kind = i;
			hot(tx, y, tw, 34).tip(n, tr("preset.hint")).click(() -> editor.preset(kind));
		}
		y += 38;
		y = header(g, tr("board.copy"), x, y + 2);
		Component copyTo = surfaceName(editor.copyTarget(false)), mirrorTo = surfaceName(editor.copyTarget(true));
		button(g, mx, my, x, y, w, 16, -1, Component.literal(font.plainSubstrByWidth(tr("copy_to", copyTo).getString(), w - 6)), true, false)
				.tip(tr("copy_to", copyTo), tr("copy_face.hint"))
				.click(() -> confirm(tr("confirm.copy", copyTo), () -> editor.copyFace(false)));
		y += 17;
		button(g, mx, my, x, y, w, 16, -1, Component.literal(font.plainSubstrByWidth(tr("mirror_to", mirrorTo).getString(), w - 6)), true, false)
				.tip(tr("mirror_to", mirrorTo), tr("mirror_pair.hint"))
				.click(() -> confirm(tr("confirm.copy", mirrorTo), () -> editor.copyFace(true)));
		y += 20;
		g.disableScissor();
		boardMax = Math.max(0, y + boardScroll - canvasB);
		boardScroll = BoardDesign.clamp(boardScroll, 0, boardMax);
	}

	private int header(GuiGraphics g, Component text, int x, int y) {
		g.drawString(font, text, x, y + 2, MUTED, false);
		return y + 13;
	}

	private int colorRow(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, Component detail, int color, Target target) {
		boolean hover = over(mx, my, x, y, w, 15);
		g.fill(x, y, x + w, y + 15, hover ? HOVER : BUTTON);
		String text = label.getString() + (detail == null ? "" : " · " + detail.getString());
		g.drawString(font, font.plainSubstrByWidth(text, w - 34), x + 4, y + 4, TEXT, false);
		swatch(g, x + w - 26, y + 2, 23, 11, color, false);
		hot(x, y, w, 15).tip(label, tr(target.name().toLowerCase(Locale.ROOT) + ".hint")).click(() -> openPicker(target, x - 40, y + 17));
		return y + 16;
	}

	private void status(GuiGraphics g) {
		int y = canvasB;
		g.fill(0, y, width, height, BAR);
		g.fill(0, y, width, y + 1, LINE);
		if (editor == null) return;
		Component hint =
				editor.selected() != null && (editor.mode == Mode.SELECT || editor.mode == Mode.TEXT || editor.mode == Mode.STENCIL)
						? tr("hint.selected")
						: hasAltDown() ? tr("hint.eyedropper") : tr("hint." + editor.mode.id());
		String right = (editor.dirty ? "● " + tr("unsaved_badge").getString() : "✓ " + tr("saved_badge").getString())
				+ "  ·  " + tr("marks_count", editor.design.marks(), BoardDesign.MAX_MARKS).getString();
		int rw = font.width(right);
		g.drawString(font, font.plainSubstrByWidth(hint.getString(), width - rw - 16), 5, y + 3, MUTED, false);
		g.drawString(font, right, width - rw - 5, y + 3, editor.dirty ? WARN : GOOD, false);
	}

	// ---------------------------------------------------------------- overlays

	private enum Target {
		PRIMARY, SECONDARY, BASE, EDGE, BINDING
	}

	private abstract static class Overlay {
		int x, y, w, h;

		abstract void draw(GuiGraphics g, int mx, int my);

		void closed() {}

		boolean modal() {
			return false;
		}

		boolean in(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	private void closeOverlay() {
		if (overlay == null) return;
		Overlay o = overlay;
		overlay = null;
		o.closed();
	}

	private void panelBox(GuiGraphics g, Overlay o) {
		g.fill(o.x - 1, o.y - 1, o.x + o.w + 1, o.y + o.h + 1, 0xff3b5463);
		g.fill(o.x, o.y, o.x + o.w, o.y + o.h, 0xff15232c);
		hot(o.x, o.y, o.w, o.h);
	}

	private void openPicker(Target target, int x, int y) {
		closeOverlay();
		overlay = new Picker(target, x, y);
	}

	private final class Picker extends Overlay {
		final Target target;
		float hue, sat, val;

		Picker(Target target, int ax, int ay) {
			this.target = target;
			w = 164;
			h = editor.recent.isEmpty() ? 108 : 122;
			x = BoardDesign.clamp(ax, 2, width - w - 2);
			y = ay + h > height - 2 ? Math.max(2, ay - h - 20) : ay;
			load(current());
			hex.setValue(hexOf(current()));
			hex.visible = true;
		}

		int current() {
			return switch (target) {
				case PRIMARY -> editor.primary;
				case SECONDARY -> editor.secondary;
				case BASE -> editor.design.base[editor.surface];
				case EDGE -> editor.design.edge;
				case BINDING -> editor.design.binding;
			};
		}

		void load(int c) {
			float[] hsv = java.awt.Color.RGBtoHSB(c >> 16 & 255, c >> 8 & 255, c & 255, null);
			if (hsv[1] > 0.01f && hsv[2] > 0.01f) hue = hsv[0];
			sat = hsv[1];
			val = hsv[2];
		}

		void apply(int c) {
			c |= 0xff000000;
			switch (target) {
				case PRIMARY -> editor.color(c);
				case SECONDARY -> editor.secondary = c;
				case BASE -> editor.base(c);
				case EDGE -> editor.edge(c);
				case BINDING -> editor.binding(c);
			}
			if (!hex.isFocused()) hex.setValue(hexOf(c));
		}

		void set(int c) {
			load(c);
			apply(c);
		}

		boolean inSv(double mx, double my) {
			return mx >= x + 6 && mx < x + 106 && my >= y + 6 && my < y + 66;
		}

		boolean inHue(double mx, double my) {
			return mx >= x + 6 && mx < x + 106 && my >= y + 69 && my < y + 79;
		}

		void dragSv(double mx, double my) {
			sat = (float) Math.max(0, Math.min(1, (mx - x - 6) / 99));
			val = (float) Math.max(0, Math.min(1, 1 - (my - y - 6) / 59));
			apply(hsb(hue, sat, val));
		}

		void dragHue(double mx) {
			hue = (float) Math.max(0, Math.min(0.999, (mx - x - 6) / 100));
			apply(hsb(hue, sat, val));
		}

		@Override
		void draw(GuiGraphics g, int mx, int my) {
			panelBox(g, this);
			int sx = x + 6, sy = y + 6;
			for (int i = 0; i < 100; i++) g.fillGradient(sx + i, sy, sx + i + 1, sy + 60, hsb(hue, i / 99f, 1), 0xff000000);
			int kx = sx + Math.round(sat * 99), ky = sy + Math.round((1 - val) * 59);
			g.renderOutline(kx - 2, ky - 2, 5, 5, val > 0.5f ? 0xff000000 : 0xffffffff);
			for (int i = 0; i < 100; i++) g.fill(sx + i, y + 70, sx + i + 1, y + 78, hsb(i / 100f, 1, 1));
			int hx = sx + Math.round(hue * 100);
			g.fill(hx - 1, y + 69, hx + 1, y + 79, 0xffffffff);
			swatch(g, x + 112, y + 6, 46, 20, current(), false);
			hex.setX(x + 112);
			hex.setY(y + 32);
			hex.setWidth(46);
			Component label = tr("target." + target.name().toLowerCase(Locale.ROOT));
			g.drawString(font, font.plainSubstrByWidth(label.getString(), 46), x + 112, y + 52, MUTED, false);
			for (int i = 0; i < COLORS.length; i++) {
				int c = COLORS[i], cx = x + 6 + i % 8 * 19, cy = y + 84 + i / 8 * 11;
				swatch(g, cx, cy, 18, 10, c, over(mx, my, cx, cy, 18, 10));
				hot(cx, cy, 18, 10).click(() -> set(c));
			}
			for (int i = 0; i < editor.recent.size() && i < 8; i++) {
				int c = editor.recent.get(i), cx = x + 6 + i * 19, cy = y + 108;
				swatch(g, cx, cy, 18, 10, c, over(mx, my, cx, cy, 18, 10));
				hot(cx, cy, 18, 10).tip(tr("recent")).click(() -> set(c));
			}
		}

		@Override
		void closed() {
			editor.seal();
			if (target == Target.PRIMARY) editor.remember(editor.primary);
			hex.visible = false;
			if (getFocused() == hex) setFocused(null);
		}
	}

	private record Entry(Component label, List<Component> tip, boolean enabled, Runnable run) {}

	private void openMenu(int right, int top) {
		if (overlay instanceof Menu) {
			closeOverlay();
			return;
		}
		closeOverlay();
		boolean pay = affordable();
		List<Entry> entries = new ArrayList<>();
		Component take = tr(editor.dirty ? "save_take" : "take");
		entries.add(new Entry(take, pay ? tip(take, tr("save_take.hint")) : tip(take, tr("pigment_short", editor.cost(), pigment())),
				!pending && pay, () -> send(3)));
		boolean paper = hasPaper();
		entries.add(new Entry(tr("template_paper"), tip(tr("template_paper"), tr(paper ? "template.hint" : "paper")),
				!pending && pay && paper, () -> send(1)));
		entries.add(null);
		entries.add(new Entry(tr("flip_world"), tip(tr("flip_world"), tr("flip_world.hint")), !pending, this::flip));
		entries.add(new Entry(tr("discard"), tip(tr("discard"), tr("discard.hint")), editor.dirty && !pending,
				() -> confirm(tr("confirm.discard"), () -> {
					editor.discard();
					title.setValue(editor.design.title);
				})));
		overlay = new Menu(right, top, entries);
	}

	private final class Menu extends Overlay {
		final List<Entry> entries;

		Menu(int right, int top, List<Entry> entries) {
			this.entries = entries;
			int wide = 120;
			for (Entry e : entries) if (e != null) wide = Math.max(wide, font.width(e.label) + 20);
			w = wide;
			h = 4;
			for (Entry e : entries) h += e == null ? 5 : 16;
			x = Math.max(2, right - w);
			y = top;
		}

		@Override
		void draw(GuiGraphics g, int mx, int my) {
			panelBox(g, this);
			int ry = y + 2;
			for (Entry e : entries) {
				if (e == null) {
					g.fill(x + 4, ry + 2, x + w - 4, ry + 3, LINE);
					ry += 5;
					continue;
				}
				boolean hover = e.enabled && over(mx, my, x + 2, ry, w - 4, 16);
				if (hover) g.fill(x + 2, ry, x + w - 2, ry + 16, HOVER);
				g.drawString(font, e.label, x + 8, ry + 4, e.enabled ? TEXT : DIM, false);
				Hot hot = hot(x + 2, ry, w - 4, 16).tip(e.tip);
				hot.enabled = e.enabled;
				hot.click = () -> {
					closeOverlay();
					e.run.run();
				};
				ry += 16;
			}
		}
	}

	private void confirm(Component message, Runnable yes) {
		closeOverlay();
		overlay = new Confirm(message, yes);
	}

	private final class Confirm extends Overlay {
		final List<FormattedCharSequence> lines;
		final Runnable yes;

		Confirm(Component message, Runnable yes) {
			this.yes = yes;
			lines = font.split(message, 196);
			w = 212;
			h = 16 + lines.size() * 10 + 26;
			x = (width - w) / 2;
			y = (height - h) / 2;
		}

		@Override
		boolean modal() {
			return true;
		}

		@Override
		void draw(GuiGraphics g, int mx, int my) {
			g.fill(0, 0, width, height, 0x99000000);
			hot(0, 0, width, height);
			panelBox(g, this);
			int ty = y + 10;
			for (FormattedCharSequence l : lines) {
				g.drawString(font, l, x + 8, ty, TEXT, false);
				ty += 10;
			}
			int by = y + h - 22;
			button(g, mx, my, x + w - 116, by, 52, 16, -1, tr("confirm.cancel"), true, false).click(this::cancel);
			button(g, mx, my, x + w - 60, by, 52, 16, -1, tr("confirm.ok"), true, true).click(this::accept);
		}

		void accept() {
			closeOverlay();
			yes.run();
		}

		void cancel() {
			closeOverlay();
		}
	}

	// ---------------------------------------------------------------- input

	/** The topmost control under a point, from the frame last drawn. */
	private Hot pressedHot(double mx, double my) {
		for (int i = hots.size() - 1; i >= 0; i--) if (hots.get(i).in(mx, my)) return hots.get(i);
		return null;
	}

	private EditBox boxAt(double mx, double my) {
		if (overlay != null && overlay.modal()) return null;
		for (EditBox b : new EditBox[] {hex, rename, textBox, title})
			if (b.visible && mx >= b.getX() && mx < b.getX() + b.getWidth() && my >= b.getY() && my < b.getY() + b.getHeight()) {
				if (overlay != null && b != hex && overlay.in(mx, my)) continue;
				return b;
			}
		return null;
	}

	/** Ends whatever press is in progress, committing it. */
	private void endDrag() {
		if (editor != null) {
			if (editor.stroking()) editor.finish();
			if (editor.grabbing()) editor.release();
			if (drag == Drag.SLIDER) editor.seal();
		}
		drag = Drag.NONE;
		dragHot = null;
	}

	@Override
	public boolean mouseClicked(double mx, double my, int button) {
		EditBox box = boxAt(mx, my);
		if (box != null) {
			if (renaming >= 0 && box != rename) commitRename();
			if (overlay != null && box != hex) closeOverlay();
			setFocused(box);
			box.mouseClicked(mx, my, button);
			return true;
		}
		if (getFocused() instanceof EditBox focused) {
			if (focused == rename) commitRename();
			if (editor != null) editor.seal();
			setFocused(null);
		}
		if (editor == null) {
			Hot h = pressedHot(mx, my);
			if (h != null && h.click != null && h.safe) h.click.run();
			return true;
		}
		pressX = mx;
		pressY = my;
		pressMoved = false;
		if (overlay != null) {
			if (overlay instanceof Picker p && button == 0) {
				if (p.inSv(mx, my)) {
					drag = Drag.SV;
					p.dragSv(mx, my);
					return true;
				}
				if (p.inHue(mx, my)) {
					drag = Drag.HUE;
					p.dragHue(mx);
					return true;
				}
			}
			Hot h = pressedHot(mx, my);
			if (h != null && h.overlay) {
				if (h.enabled && button == 0 && h.click != null) h.click.run();
				return true;
			}
			if (!overlay.modal()) closeOverlay();
			return true;
		}
		Hot h = pressedHot(mx, my);
		if (h != null) return press(h, mx, button);
		if (inCanvas(mx, my)) canvasPress(mx, my, button);
		return true;
	}

	private boolean press(Hot h, double mx, int button) {
		if (!h.enabled || pending && !h.safe) return true;
		if (button == 1 && h.right != null) {
			h.right.run();
			return true;
		}
		if (h.pip && button == 0) {
			drag = Drag.PIP;
			return true;
		}
		if (button != 0) return true;
		if (h.slide != null) {
			drag = Drag.SLIDER;
			dragHot = h;
			h.slide.accept(fraction(h, mx));
			return true;
		}
		long now = Util.getMillis();
		if (h.twice != null && h.same(lastClick) && now - lastClickAt < 400) {
			lastClick = null;
			h.twice.run();
			return true;
		}
		lastClick = h;
		lastClickAt = now;
		if (h.click != null) h.click.run();
		return true;
	}

	private static double fraction(Hot h, double mx) {
		return Math.max(0, Math.min(1, (mx - h.x - 1) / Math.max(1, h.w - 2)));
	}

	private void canvasPress(double mx, double my, int button) {
		if (button == 1 || button == 2 || spaceDown) {
			drag = Drag.PAN;
			return;
		}
		if (button != 0) return;
		if (threeDMain) {
			drag = Drag.SPIN;
			return;
		}
		if (pending) return;
		BoardCanvasView view = view();
		BoardCanvasView.Point d = view.toDocument(mx, my);
		int x = (int) Math.floor(d.x()), y = (int) Math.floor(d.y());
		boolean inDoc = x >= 0 && x < BoardDesign.WIDTH && y >= 0 && y < BoardDesign.HEIGHT;
		if (editor.mode == Mode.EYEDROPPER || hasAltDown() || hasControlDown()) {
			if (inDoc && (pixels[x + y * BoardDesign.WIDTH] >>> 24) != 0) {
				int c = pixels[x + y * BoardDesign.WIDTH];
				if (editor.mode == Mode.EYEDROPPER) editor.picked(c);
				else {
					editor.color(c);
					editor.remember(editor.primary);
					editor.seal();
				}
			}
			return;
		}
		int handle = handleAt(mx, my);
		Mode m = editor.mode;
		if (handle != 0 && (m == Mode.SELECT || m == Mode.TEXT || m == Mode.STENCIL)) {
			grab(view, mx, my, d, handle);
			return;
		}
		if (m == Mode.SELECT) {
			int[] hit = editor.pick(d.x(), d.y(), 3 / view.scale());
			if (hit == null) {
				editor.deselect();
				return;
			}
			editor.select(hit[0], hit[1]);
			grab(view, mx, my, d, 1);
			return;
		}
		if (!inDoc) return;
		if (editor.selected() != null) editor.deselect();
		if (editor.stroke(x, y)) drag = editor.stroking() ? Drag.PAINT : Drag.NONE;
	}

	private void grab(BoardCanvasView view, double mx, double my, BoardCanvasView.Point d, int handle) {
		if (!editor.grab()) return;
		MarkShape.Box b = MarkShape.box(editor.grabbed());
		BoardCanvasView.Point c = view.toScreen(b.cx(), b.cy());
		grabX = d.x();
		grabY = d.y();
		grabCenterX = c.x();
		grabCenterY = c.y();
		grabDist = Math.max(2, Math.hypot(mx - c.x(), my - c.y()));
		grabAngle = Math.atan2(my - c.y(), mx - c.x());
		drag = handle == 3 ? Drag.ROTATE : handle == 2 ? Drag.SCALE : Drag.MOVE;
	}

	@Override
	public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
		if (drag == Drag.NONE) {
			if (getFocused() instanceof EditBox box && box.isFocused()) return box.mouseDragged(mx, my, button, dx, dy);
			return true;
		}
		if (Math.hypot(mx - pressX, my - pressY) > 3) pressMoved = true;
		switch (drag) {
			case PAN -> {
				panX += dx;
				panY += dy;
			}
			case SPIN -> spin += dx * 0.8;
			case PIP -> {
				if (pressMoved) spin += dx * 0.8;
			}
			case SLIDER -> {
				if (dragHot != null) dragHot.slide.accept(fraction(dragHot, mx));
			}
			case SV -> {
				if (overlay instanceof Picker p) p.dragSv(mx, my);
			}
			case HUE -> {
				if (overlay instanceof Picker p) p.dragHue(mx);
			}
			case PAINT -> {
				BoardCanvasView.Point d = view().toDocument(mx, my);
				editor.drag(
						BoardDesign.clamp((int) Math.floor(d.x()), 0, BoardDesign.WIDTH - 1),
						BoardDesign.clamp((int) Math.floor(d.y()), 0, BoardDesign.HEIGHT - 1),
						hasShiftDown());
			}
			case MOVE -> {
				BoardCanvasView.Point d = view().toDocument(mx, my);
				editor.transform((int) Math.round(d.x() - grabX), (int) Math.round(d.y() - grabY), 1, 0);
			}
			case SCALE -> {
				double s = Math.hypot(mx - grabCenterX, my - grabCenterY) / grabDist;
				editor.transform(0, 0, Math.max(0.05, Math.min(20, s)), 0);
			}
			case ROTATE -> {
				double deg = Math.toDegrees(Math.atan2(my - grabCenterY, mx - grabCenterX) - grabAngle);
				int r = (int) Math.round(deg);
				if (hasShiftDown()) r = Math.round(r / 15f) * 15;
				editor.transform(0, 0, 1, r);
			}
			default -> {}
		}
		return true;
	}

	@Override
	public boolean mouseReleased(double mx, double my, int button) {
		if (drag == Drag.NONE) {
			if (getFocused() instanceof EditBox box && box.isFocused()) return box.mouseReleased(mx, my, button);
			return true;
		}
		if (drag == Drag.PIP && !pressMoved) threeDMain ^= true;
		endDrag();
		return true;
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
		if (editor == null || overlay != null || drag != Drag.NONE) return true;
		int dir = vertical > 0 ? 1 : vertical < 0 ? -1 : 0;
		Hot h = pressedHot(mx, my);
		if (h != null && h.wheel != null) {
			h.wheel.accept(dir);
			editor.seal();
			return true;
		}
		if (tab == 0 && in(listArea, mx, my)) {
			listScroll = BoardDesign.clamp(listScroll - dir * 16, 0, listMax);
			return true;
		}
		if (tab == 1 && in(boardArea, mx, my)) {
			boardScroll = BoardDesign.clamp(boardScroll - dir * 20, 0, boardMax);
			return true;
		}
		if (!inCanvas(mx, my) || threeDMain || h != null && h.pip) return true;
		BoardCanvasView old = view();
		zoom = Math.max(0.5, Math.min(12, zoom * Math.pow(1.2, vertical)));
		BoardCanvasView next = old.rescaleAt(view().scale(), mx, my);
		panX += next.centerX() - old.centerX();
		panY += next.centerY() - old.centerY();
		return true;
	}

	private static boolean in(int[] r, double x, double y) {
		return x >= r[0] && x < r[2] && y >= r[1] && y < r[3];
	}

	@Override
	public boolean keyPressed(int key, int scan, int modifiers) {
		if (getFocused() instanceof EditBox box && box.isFocused()) {
			if (key == GLFW.GLFW_KEY_ESCAPE) {
				if (box == rename) {
					renaming = -1;
					rename.visible = false;
				}
				setFocused(null);
				return true;
			}
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_TAB) {
				if (box == rename) commitRename();
				if (editor != null) editor.seal();
				setFocused(null);
				return true;
			}
			box.keyPressed(key, scan, modifiers);
			return true;
		}
		if (key == GLFW.GLFW_KEY_ESCAPE) {
			if (overlay != null) closeOverlay();
			else if (drag != Drag.NONE) {
				if (editor != null && editor.live()) editor.cancel();
				drag = Drag.NONE;
				dragHot = null;
			} else if (editor != null && editor.selected() != null) editor.deselect();
			else onClose();
			return true;
		}
		if (editor == null) return true;
		if (overlay instanceof Confirm c) {
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) c.accept();
			return true;
		}
		if (hasControlDown()) {
			if (key == GLFW.GLFW_KEY_Z && !pending) {
				endDrag();
				if (hasShiftDown()) editor.redo();
				else editor.undo();
			} else if (key == GLFW.GLFW_KEY_Y && !pending) {
				endDrag();
				editor.redo();
			} else if (key == GLFW.GLFW_KEY_S) {
				if (editor.dirty) send(0);
				else toast(tr("saved_state"), GOOD);
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_SPACE) {
			spaceDown = true;
			return true;
		}
		if (key == GLFW.GLFW_KEY_HOME) {
			resetView();
			return true;
		}
		if (key == GLFW.GLFW_KEY_R) {
			if (!threeDMain) rotateCanvas(hasShiftDown() ? -1 : 1);
			return true;
		}
		if (pending || drag != Drag.NONE) return true;
		switch (key) {
			case GLFW.GLFW_KEY_DELETE, GLFW.GLFW_KEY_BACKSPACE -> editor.deleteSelected();
			case GLFW.GLFW_KEY_LEFT -> editor.nudgeSelected(hasShiftDown() ? -8 : -1, 0);
			case GLFW.GLFW_KEY_RIGHT -> editor.nudgeSelected(hasShiftDown() ? 8 : 1, 0);
			case GLFW.GLFW_KEY_UP -> editor.nudgeSelected(0, hasShiftDown() ? -8 : -1);
			case GLFW.GLFW_KEY_DOWN -> editor.nudgeSelected(0, hasShiftDown() ? 8 : 1);
			case GLFW.GLFW_KEY_LEFT_BRACKET, GLFW.GLFW_KEY_RIGHT_BRACKET -> {
				if (editor.sizeRange().sized()) {
					int size = editor.size(), step = Math.max(1, size / 6);
					editor.size(size + (key == GLFW.GLFW_KEY_RIGHT_BRACKET ? step : -step));
					editor.seal();
				}
			}
			case GLFW.GLFW_KEY_X -> editor.swapColors();
			case GLFW.GLFW_KEY_F -> switchSurface(editor.surface ^ 1);
			default -> {
				for (Mode m : Mode.values())
					if (key == GLFW.GLFW_KEY_A + (m.key - 'A')) editor.mode(m);
			}
		}
		return true;
	}

	@Override
	public boolean keyReleased(int key, int scan, int modifiers) {
		if (key == GLFW.GLFW_KEY_SPACE) spaceDown = false;
		return true;
	}

	@Override
	public boolean charTyped(char c, int modifiers) {
		if (getFocused() instanceof EditBox box && box.isFocused()) box.charTyped(c, modifiers);
		return true;
	}

	// ---------------------------------------------------------------- colour helpers

	private static int hsb(float h, float s, float b) {
		return 0xff000000 | java.awt.Color.HSBtoRGB(h, s, b) & 0xffffff;
	}

	private static String hexOf(int c) {
		return String.format(Locale.ROOT, "#%06X", c & 0xffffff);
	}

	private static Integer parseHex(String v) {
		String s = v.startsWith("#") ? v.substring(1) : v;
		if (s.length() != 6) return null;
		try {
			return 0xff000000 | Integer.parseInt(s, 16);
		} catch (NumberFormatException ex) {
			return null;
		}
	}

	/** Kept for the handheld paint tool's screen. */
	public static final class Slider extends AbstractSliderButton {
		private final String key;
		private final int min, max;
		private final IntConsumer callback;

		public Slider(int x, int y, int width, String key, int initial, int min, int max, IntConsumer callback) {
			super(x, y, width, 18, Component.empty(), (initial - min) / (double) (max - min));
			this.key = key;
			this.min = min;
			this.max = max;
			this.callback = callback;
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(tr(key, number()));
		}

		private int number() {
			return min + (int) Math.round(value * (max - min));
		}

		@Override
		protected void applyValue() {
			callback.accept(number());
		}
	}

	// ---------------------------------------------------------------- development probe

	void probe(int phase) {
		if (editor == null) return;
		if (phase == 0) tab = 0;
		if (phase == 1) threeDMain = true;
		if (phase == 2) {
			threeDMain = false;
			// The corner preview would sit over the strokes below; paint through real mouse input.
			showPip = false;
			hots = new ArrayList<>();
			rotateCanvas(1);
			title.setValue("工坊验证 · 雪");
			textBox.setValue("滑雪");
			editor.text("滑雪");
			editor.mode(Mode.TEXT);
			editor.size(16);
			editor.primary = 0xfff3dc91;
			BoardCanvasView.Point at = view().toScreen(64.5, 110.5);
			mouseClicked(at.x(), at.y(), 0);
			mouseReleased(at.x(), at.y(), 0);
			editor.mode(Mode.BRUSH);
			editor.size(5);
			editor.primary = 0xffeff8ed;
			at = view().toScreen(35.5, 210.5);
			mouseClicked(at.x(), at.y(), 0);
			for (int i = 1; i <= 8; i++) {
				BoardCanvasView.Point next = view().toScreen(35.5 + i * 3, 210.5 + i * 4);
				mouseDragged(next.x(), next.y(), 0, next.x() - at.x(), next.y() - at.y());
				at = next;
			}
			mouseReleased(at.x(), at.y(), 0);
			probeRotation();
			showPip = true;
		}
		if (phase == 3) send(1);
		if (phase == 4) {
			try {
				BoardDesign draft = editor.design.copy();
				draft.title = "草稿恢复验证";
				boolean written = WorkshopClient.saveDraft(source, revision, draft);
				BoardDesign restored = WorkshopClient.loadDraft(source, revision);
				boolean recovered = restored != null && Arrays.equals(draft.encode(), restored.encode());
				WorkshopClient.deleteDraft(source, revision);
				boolean removed = WorkshopClient.loadDraft(source, revision) == null;
				var report = new com.google.gson.JsonObject();
				report.addProperty("draft_written", written);
				report.addProperty("draft_restored", recovered);
				report.addProperty("draft_deleted_after_save", removed);
				var folder = minecraft.gameDirectory.toPath().resolve("workshop-evidence");
				java.nio.file.Files.createDirectories(folder);
				java.nio.file.Files.writeString(folder.resolve("client.json"), report.toString());
				if (!written || !recovered || !removed) throw new IOException("Draft validation failed");
			} catch (IOException ex) {
				Ski.LOGGER.error("Workshop client validation failed", ex);
			}
		}
	}

	private void probeRotation() {
		try {
			byte[] original = editor.design.encode();
			int steps = editor.undo.size();
			for (int i = 0; i < 4; i++) rotateCanvas(1);
			boolean viewOnly = Arrays.equals(original, editor.design.encode()) && editor.undo.size() == steps;
			Mark stroke = editor.layer().marks.getLast();
			int[] expected = new int[18];
			for (int i = 0; i <= 8; i++) {
				expected[i * 2] = 35 + i * 3;
				expected[i * 2 + 1] = 210 + i * 4;
			}
			boolean painted = Arrays.equals(expected, stroke.points());
			BoardCanvasView.Point start = view().toScreen(35.5, 210.5);
			BoardCanvasView.Point end = view().toScreen(39.5, 204.5);
			editor.mode(Mode.SELECT);
			mouseClicked(start.x(), start.y(), 0);
			mouseDragged(end.x(), end.y(), 0, end.x() - start.x(), end.y() - start.y());
			mouseReleased(end.x(), end.y(), 0);
			boolean moved = Arrays.equals(stroke.moved(4, -6, 1, 0).points(), editor.layer().marks.getLast().points());
			editor.undo();
			editor.mode(Mode.BRUSH);
			boolean restored = Arrays.equals(original, editor.design.encode());
			BoardCanvasView.Point cursor = view().toScreen(58.5, 240.5);
			mouseScrolled(cursor.x(), cursor.y(), 0, 2);
			BoardCanvasView.Point zoomed = view().toDocument(cursor.x(), cursor.y());
			boolean anchored = Math.abs(zoomed.x() - 58.5) < 1.0E-8 && Math.abs(zoomed.y() - 240.5) < 1.0E-8;
			mouseClicked(cursor.x(), cursor.y(), 1);
			mouseDragged(cursor.x() + 12, cursor.y() - 7, 1, 12, -7);
			mouseReleased(cursor.x() + 12, cursor.y() - 7, 1);
			BoardCanvasView.Point panned = view().toDocument(cursor.x() + 12, cursor.y() - 7);
			boolean pan = Math.abs(panned.x() - 58.5) < 1.0E-8 && Math.abs(panned.y() - 240.5) < 1.0E-8;
			fitView();
			var report = new com.google.gson.JsonObject();
			report.addProperty("rotated_view_without_design_or_history_changes", viewOnly);
			report.addProperty("horizontal_stroke_coordinates", painted);
			report.addProperty("rotated_mark_drag", moved);
			report.addProperty("undo_preserves_design", restored);
			report.addProperty("zoom_keeps_cursor_anchor", anchored);
			report.addProperty("pan_follows_mouse", pan);
			var folder = minecraft.gameDirectory.toPath().resolve("workshop-evidence");
			java.nio.file.Files.createDirectories(folder);
			java.nio.file.Files.writeString(folder.resolve("rotation.json"), report.toString());
			if (!viewOnly || !painted || !moved || !restored || !anchored || !pan)
				throw new IOException("Canvas rotation validation failed");
		} catch (IOException ex) {
			Ski.LOGGER.error("Workshop rotation validation failed", ex);
		}
	}
}
