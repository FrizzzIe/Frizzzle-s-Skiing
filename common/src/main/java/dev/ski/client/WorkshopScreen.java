package dev.ski.client;

import com.mojang.blaze3d.platform.*;
import com.mojang.math.Axis;

import dev.ski.*;
import dev.ski.paint.*;
import dev.ski.paint.BoardDesign.*;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import org.lwjgl.glfw.GLFW;

import java.io.*;
import java.util.*;
import java.util.function.IntConsumer;

/** A game-native studio with a precise canvas and the actual live board model. */
public final class WorkshopScreen extends AbstractContainerScreen<WorkshopMenu> {
    public static final int[] COLORS = {
        0xffedf5f7,
        0xff172631,
        0xffe95158,
        0xffffab48,
        0xffffde62,
        0xff7bd78a,
        0xff26b9cc,
        0xff668bf1,
        0xffa776e6,
        0xffe981b4,
        0xff804e36,
        0xffa5aeb7,
        0xff294b6a,
        0xff19745e,
        0xff593552,
        0xff000000
    };
    private static final int LIGHT = 0xffe9f3f7, MUTED = 0xff91a7b4, ACCENT = 0xff51cbbb;
    private BoardDesign design, baseline;
    private ItemStack source = ItemStack.EMPTY, preview = ItemStack.EMPTY;
    private final ArrayDeque<byte[]> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private int revision,
            surface,
            layerIndex,
            page,
            layerScroll,
            color = COLORS[6],
            second = COLORS[8],
            radius = 10,
            opacity = 180,
            symmetry,
            angle,
            canvasTurns,
            selected = -1;
    private Tool tool = Tool.SPRAY;
    private String stencil = "lightning", status = "loading";
    private boolean dirty,
            renderDirty = true,
            threeD,
            hideBindings,
            moving,
            pending,
            strokeHeld,
            panning,
            previewRotating;
    private double zoom = 1, panX, panY, rotation = 25, lastMouseX, lastMouseY;
    private int panelLeft, panelRight, canvasTop, canvasBottom, ticks, pendingAt, draftAt;
    private int leftScroll, rightScroll, leftScrollMax, rightScrollMax;
    private Mark live;
    private byte[] beforeStroke;
    private EditBox name, hex, text, layerName;
    private DynamicTexture canvasTexture;
    private ResourceLocation canvasLocation;
    private final List<AbstractWidget> editingWidgets = new ArrayList<>();

    public WorkshopScreen(WorkshopMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 0;
        imageHeight = 0;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("workshop.ski." + key, args);
    }

    @Override
    protected void init() {
        super.init();
        build();
    }

    private Button button(String key, int x, int y, int w, int h, Runnable action) {
        Button b =
                addRenderableWidget(
                        Button.builder(
                                        tr(key),
                                        v -> {
                                            if (!pending) action.run();
                                        })
                                .bounds(x, y, w, h)
                                .tooltip(Tooltip.create(tr(key + ".hint")))
                                .build());
        editingWidgets.add(b);
        return b;
    }

    private Button literal(String label, int x, int y, int w, int h, Runnable action) {
        Button b =
                addRenderableWidget(
                        Button.builder(
                                        Component.literal(label),
                                        v -> {
                                            if (!pending) action.run();
                                        })
                                .bounds(x, y, w, h)
                                .build());
        editingWidgets.add(b);
        return b;
    }

    private void build() {
        clearWidgets();
        editingWidgets.clear();
        panelLeft = 116;
        panelRight = width - 142;
        canvasTop = 51;
        canvasBottom = height - 47;
        name =
                addRenderableWidget(
                        new EditBox(
                                font,
                                Math.min(118, width / 4),
                                9,
                                Math.max(60, width - 304),
                                20,
                                tr("name")));
        name.setMaxLength(64);
        name.setValue(design == null ? "" : design.title);
        name.setResponder(
                v -> {
                    if (design != null && !pending && !design.title.equals(v)) {
                        design.title = v;
                        changed();
                    }
                });
        editingWidgets.add(name);
        button("save", width - 166, 9, 76, 20, () -> save(false));
        button("template", width - 86, 9, 78, 20, () -> save(true));
        button("undo", 8, 33, 48, 16, () -> history(false));
        button("redo", 60, 33, 48, 16, () -> history(true));
        Tool[] tools =
                Arrays.stream(Tool.values()).filter(t -> t != Tool.UNTAPE).toArray(Tool[]::new);
        for (int i = 0; i < tools.length; i++) {
            Tool choice = tools[i];
            Button b =
                    button(
                            "tool." + choice.name().toLowerCase(Locale.ROOT),
                            8 + i % 2 * 52,
                            55 + i / 2 * 20,
                            48,
                            18,
                            () -> {
                                tool = choice;
                                moving = false;
                                build();
                            });
            if (tool == choice && !moving) b.setMessage(b.getMessage().copy().withColor(ACCENT));
        }
        int y = 55 + ((tools.length + 1) / 2) * 20;
        editingWidgets.add(
                addRenderableWidget(
                        new Slider(8, y + 3, 100, "radius", radius, 1, 64, v -> radius = v)));
        editingWidgets.add(
                addRenderableWidget(
                        new Slider(8, y + 25, 100, "opacity", opacity, 1, 255, v -> opacity = v)));
        button(
                "symmetry." + symmetry,
                8,
                y + 49,
                100,
                18,
                () -> {
                    symmetry = (symmetry + 1) % 3;
                    build();
                });
        button(
                "untape",
                8,
                y + 71,
                100,
                18,
                () -> action(() -> design.add(layer(), mark(Tool.UNTAPE, new int[] {0, 0}))));
        for (int i = 0; i < 3; i++) {
            final int tab = i;
            Button b =
                    button(
                            new String[] {"colors", "layers", "decals"}[i],
                            panelRight + i * 44,
                            33,
                            42,
                            16,
                            () -> {
                                page = tab;
                                build();
                            });
            if (page == i) b.setMessage(b.getMessage().copy().withColor(ACCENT));
        }
        if (page == 0) colors();
        else if (page == 1) layers();
        else decals();
        scrollPanels();
        if (!threeD) {
            button("rotate_left", panelLeft, 33, 24, 16, () -> rotateCanvas(-1));
            button("rotate_right", panelLeft + 28, 33, 24, 16, () -> rotateCanvas(1));
            if (panelRight - 8 - panelLeft >= 80)
                button("reset_view", panelLeft + 56, 33, 24, 16, this::resetView);
        }
        boolean compact = width < 400;
        int faceX = compact ? 8 : panelLeft;
        button(
                "face." + (surface % 2),
                faceX,
                height - 39,
                60,
                18,
                () -> {
                    surface ^= 1;
                    chooseLayer();
                    renderDirty = true;
                    build();
                });
        boolean board = source.getItem() instanceof SkisItem item && item.gear == SkiGear.BOARD;
        if (!board)
            button(
                    "side." + (surface / 2),
                    faceX + 64,
                    height - 39,
                    56,
                    18,
                    () -> {
                        surface ^= 2;
                        chooseLayer();
                        renderDirty = true;
                        build();
                    });
        button(
                threeD ? "canvas" : "preview",
                compact ? (board ? 72 : 132) : Math.max(panelLeft + 64, panelRight - 66),
                height - 39,
                62,
                18,
                () -> {
                    threeD = !threeD;
                    build();
                });
        Button bindings =
                literal(
                        hideBindings ? "◉" : "▣",
                        panelRight - 24,
                        canvasTop + 3,
                        20,
                        18,
                        () -> hideBindings = !hideBindings);
        bindings.setTooltip(Tooltip.create(tr("bindings_hint")));
        button(
                "close",
                width - (compact ? 108 : 134),
                height - 39,
                compact ? 100 : 126,
                18,
                this::onClose);
        enable();
    }

    private void scrollPanels() {
        int low = height - 47;
        leftScrollMax = rightScrollMax = 0;
        for (AbstractWidget w : editingWidgets)
            if (w.getY() >= 55) {
                if (w.getX() < panelLeft)
                    leftScrollMax = Math.max(leftScrollMax, w.getY() + w.getHeight() - low);
                else if (w.getX() >= panelRight)
                    rightScrollMax = Math.max(rightScrollMax, w.getY() + w.getHeight() - low);
            }
        leftScroll = BoardDesign.clamp(leftScroll, 0, leftScrollMax);
        rightScroll = BoardDesign.clamp(rightScroll, 0, rightScrollMax);
        for (AbstractWidget w : editingWidgets)
            if (w.getY() >= 55) {
                int shift =
                        w.getX() < panelLeft
                                ? leftScroll
                                : w.getX() >= panelRight ? rightScroll : 0;
                w.setY(w.getY() - shift);
                w.visible = w.getY() >= 55 && w.getY() + w.getHeight() <= low;
            }
    }

    private void colors() {
        for (int i = 0; i < COLORS.length; i++) {
            final int c = COLORS[i];
            Button b =
                    literal(
                            "■",
                            panelRight + (i % 8) * 16,
                            57 + (i / 8) * 22,
                            15,
                            19,
                            () -> {
                                color = c;
                                if (hex != null) hex.setValue(String.format("%06X", c & 0xffffff));
                            });
            b.setMessage(Component.literal("■").withColor(c));
        }
        hex = addRenderableWidget(new EditBox(font, panelRight, 107, 130, 18, tr("color")));
        hex.setMaxLength(6);
        hex.setValue(String.format("%06X", color & 0xffffff));
        hex.setResponder(
                v -> {
                    if (v.matches("[0-9a-fA-F]{6}")) color = 0xff000000 | Integer.parseInt(v, 16);
                });
        editingWidgets.add(hex);
        button(
                "second_color",
                panelRight,
                130,
                64,
                18,
                () -> {
                    second = color;
                    status = "second_set";
                });
        button(
                "swap_colors",
                panelRight + 68,
                130,
                62,
                18,
                () -> {
                    int c = color;
                    color = second;
                    second = c;
                    build();
                });
        button(
                "base_color",
                panelRight,
                154,
                64,
                18,
                () -> action(() -> design.base[surface] = color));
        button("edge_color", panelRight + 68, 154, 62, 18, () -> action(() -> design.edge = color));
        button(
                "binding_color",
                panelRight,
                176,
                64,
                18,
                () -> action(() -> design.binding = color));
        button(
                "finish."
                        + (design == null
                                ? "matte"
                                : design.finish.name().toLowerCase(Locale.ROOT)),
                panelRight + 68,
                176,
                62,
                18,
                () ->
                        action(
                                () -> {
                                    design.finish =
                                            Finish.values()[
                                                    (design.finish.ordinal() + 1)
                                                            % Finish.values().length];
                                    build();
                                }));
        button("copy_face", panelRight, 203, 64, 18, () -> copyFace(false));
        button("mirror_pair", panelRight + 68, 203, 62, 18, () -> copyFace(true));
        button(
                "flip_world",
                panelRight,
                227,
                130,
                18,
                () -> {
                    if (design != null)
                        WorkshopClient.send.accept(
                                new WorkshopPayload(
                                        menu.containerId, revision, 0, 2, 0, 1, new byte[0]));
                });
    }

    private void layers() {
        if (design == null) return;
        List<Integer> indices = layerIndices();
        layerScroll = Math.max(0, Math.min(layerScroll, Math.max(0, indices.size() - 4)));
        button(
                "previous",
                panelRight,
                56,
                28,
                16,
                () -> {
                    layerScroll--;
                    build();
                });
        button(
                "next",
                panelRight + 102,
                56,
                28,
                16,
                () -> {
                    layerScroll++;
                    build();
                });
        for (int row = 0; row < 4 && row + layerScroll < indices.size(); row++) {
            int index = indices.get(row + layerScroll);
            Layer l = design.layers.get(index);
            Button b =
                    literal(
                            (l.visible ? "● " : "○ ") + (l.locked ? "▣ " : "") + l.name,
                            panelRight,
                            77 + row * 20,
                            130,
                            18,
                            () -> {
                                layerIndex = index;
                                selected = -1;
                                build();
                            });
            if (index == layerIndex) b.setMessage(b.getMessage().copy().withColor(ACCENT));
        }
        layerName =
                addRenderableWidget(new EditBox(font, panelRight, 161, 130, 18, tr("layer_name")));
        layerName.setMaxLength(32);
        layerName.setValue(layer().name);
        layerName.setResponder(
                v -> {
                    if (!pending && !layer().name.equals(v)) {
                        layer().name = v;
                        changed();
                    }
                });
        editingWidgets.add(layerName);
        editingWidgets.add(
                addRenderableWidget(
                        new Slider(
                                panelRight,
                                183,
                                130,
                                "layer_opacity",
                                layer().opacity,
                                0,
                                255,
                                v -> {
                                    layer().opacity = v;
                                    changed();
                                })));
        button(
                "add_layer",
                panelRight,
                205,
                64,
                18,
                () ->
                        action(
                                () -> {
                                    if (design.layers.size() >= BoardDesign.MAX_LAYERS)
                                        throw new IllegalStateException("capacity");
                                    design.layers.add(
                                            new Layer(
                                                    Integer.toString(indices.size() + 1), surface));
                                    layerIndex = design.layers.size() - 1;
                                    layerScroll = indices.size() - 3;
                                    build();
                                }));
        button(
                "remove_layer",
                panelRight + 68,
                205,
                62,
                18,
                () ->
                        action(
                                () -> {
                                    if (indices.size() <= 1)
                                        throw new IllegalStateException("last_layer");
                                    design.layers.remove(layerIndex);
                                    chooseLayer();
                                    build();
                                }));
        button(
                layer().visible ? "hide_layer" : "show_layer",
                panelRight,
                227,
                42,
                18,
                () ->
                        action(
                                () -> {
                                    layer().visible = !layer().visible;
                                    build();
                                }));
        button(
                layer().locked ? "unlock" : "lock",
                panelRight + 44,
                227,
                42,
                18,
                () ->
                        action(
                                () -> {
                                    layer().locked = !layer().locked;
                                    build();
                                }));
        literal("↑", panelRight + 88, 227, 20, 18, () -> reorder(1));
        literal("↓", panelRight + 110, 227, 20, 18, () -> reorder(-1));
    }

    private void decals() {
        String[] stencils = {
            "lightning", "mountain", "snowflake", "star", "checker", "stripes", "wave", "heart"
        };
        for (int i = 0; i < stencils.length; i++) {
            String s = stencils[i];
            Button b =
                    button(
                            "stencil." + s,
                            panelRight + (i % 2) * 68,
                            57 + (i / 2) * 22,
                            62,
                            18,
                            () -> {
                                stencil = s;
                                tool = Tool.STENCIL;
                                moving = false;
                                build();
                            });
            if (stencil.equals(s) && tool == Tool.STENCIL)
                b.setMessage(b.getMessage().copy().withColor(ACCENT));
        }
        String previous = text == null ? "SKI" : text.getValue();
        text = addRenderableWidget(new EditBox(font, panelRight, 151, 130, 18, tr("lettering")));
        text.setMaxLength(96);
        text.setValue(previous);
        editingWidgets.add(text);
        button(
                "lettering",
                panelRight,
                173,
                64,
                18,
                () -> {
                    tool = Tool.TEXT;
                    moving = false;
                    build();
                });
        button(
                moving ? "drawing" : "move",
                panelRight + 68,
                173,
                62,
                18,
                () -> {
                    moving = !moving;
                    build();
                });
        literal("↶", panelRight, 197, 30, 18, () -> transform(1, -15));
        literal("↷", panelRight + 34, 197, 30, 18, () -> transform(1, 15));
        literal("−", panelRight + 68, 197, 30, 18, () -> transform(0.85, 0));
        literal("+", panelRight + 102, 197, 28, 18, () -> transform(1.18, 0));
        button("preset.alpine", panelRight, 225, 42, 18, () -> preset(0));
        button("preset.race", panelRight + 44, 225, 42, 18, () -> preset(1));
        button("preset.aurora", panelRight + 88, 225, 42, 18, () -> preset(2));
    }

    private List<Integer> layerIndices() {
        List<Integer> out = new ArrayList<>();
        if (design != null)
            for (int i = 0; i < design.layers.size(); i++)
                if (design.layers.get(i).surface == surface) out.add(i);
        return out;
    }

    private void chooseLayer() {
        if (design == null) return;
        for (int i = design.layers.size() - 1; i >= 0; i--)
            if (design.layers.get(i).surface == surface) {
                layerIndex = i;
                selected = -1;
                return;
            }
        if (design.layers.size() < BoardDesign.MAX_LAYERS) {
            design.layers.add(new Layer("1", surface));
            layerIndex = design.layers.size() - 1;
        } else {
            surface = design.layers.get(0).surface;
            layerIndex = 0;
        }
        selected = -1;
    }

    private Layer layer() {
        return design.layers.get(layerIndex);
    }

    private Mark mark(Tool t, int[] points) {
        return new Mark(
                t,
                color,
                second,
                radius,
                opacity,
                angle,
                t == Tool.TEXT
                        ? (text == null ? "SKI" : text.getValue())
                        : t == Tool.STENCIL ? stencil : "",
                points);
    }

    private void remember() {
        try {
            undo.addLast(design.encode());
            while (undo.size() > 40) undo.removeFirst();
            redo.clear();
        } catch (IOException ex) {
            status = "capacity";
        }
    }

    private void action(Runnable action) {
        if (design == null || pending) return;
        remember();
        try {
            action.run();
            design.encode();
            changed();
        } catch (IllegalStateException | IllegalArgumentException | IOException ex) {
            byte[] old = undo.pollLast();
            if (old != null)
                try {
                    design = BoardDesign.decode(old);
                } catch (IOException ignored) {
                }
            status = ex instanceof IllegalStateException ? ex.getMessage() : "capacity";
            chooseLayer();
            renderDirty = true;
        }
    }

    private void changed() {
        dirty = true;
        renderDirty = true;
        draftAt = ticks + 20;
        status = "unsaved";
    }

    private void history(boolean forward) {
        if (design == null || pending) return;
        var from = forward ? redo : undo;
        var to = forward ? undo : redo;
        if (from.isEmpty()) return;
        try {
            to.addLast(design.encode());
            design = BoardDesign.decode(from.removeLast());
            chooseLayer();
            changed();
            build();
        } catch (IOException ex) {
            status = "invalid";
        }
    }

    private void reorder(int direction) {
        List<Integer> indices = layerIndices();
        int index = indices.indexOf(layerIndex), other = index + direction;
        if (other >= 0 && other < indices.size())
            action(
                    () -> {
                        int target = indices.get(other);
                        Collections.swap(design.layers, layerIndex, target);
                        layerIndex = target;
                        build();
                    });
    }

    private void transform(double scale, int rotation) {
        if (design == null) return;
        if (selected < 0) selected = layer().marks.size() - 1;
        int index = selected;
        if (index < 0) return;
        action(
                () -> {
                    if (layer().locked) throw new IllegalStateException("locked");
                    Mark m = layer().marks.get(index);
                    layer().marks.set(index, m.moved(0, 0, scale, rotation));
                });
        angle = Math.floorMod(angle + rotation, 360);
    }

    private void copyFace(boolean mirror) {
        action(
                () -> {
                    int target = mirror ? surface ^ 2 : surface ^ 1;
                    boolean board =
                            source.getItem() instanceof SkisItem item && item.gear == SkiGear.BOARD;
                    if (mirror && board) target = surface ^ 1;
                    List<Layer> copies = new ArrayList<>();
                    for (Layer l : design.layers)
                        if (l.surface == surface) {
                            Layer next = new Layer(l.name, target);
                            next.visible = l.visible;
                            next.opacity = l.opacity;
                            next.locked = l.locked;
                            for (Mark m : l.marks) {
                                int[] xy = m.points().clone();
                                if (mirror)
                                    for (int i = 0; i < xy.length; i += 2) xy[i] = 127 - xy[i];
                                next.marks.add(
                                        new Mark(
                                                m.tool(),
                                                m.color(),
                                                m.second(),
                                                m.radius(),
                                                m.opacity(),
                                                mirror ? Math.floorMod(-m.angle(), 360) : m.angle(),
                                                m.text(),
                                                xy));
                            }
                            copies.add(next);
                        }
                    final int s = target;
                    design.layers.removeIf(l -> l.surface == s);
                    design.layers.addAll(copies);
                    design.base[target] = design.base[surface];
                    chooseLayer();
                    build();
                });
    }

    private void preset(int kind) {
        action(
                () -> {
                    if (design.layers.size() >= BoardDesign.MAX_LAYERS)
                        throw new IllegalStateException("capacity");
                    Layer l = new Layer("Preset", surface);
                    design.layers.add(l);
                    layerIndex = design.layers.size() - 1;
                    design.add(
                            l,
                            new Mark(
                                    Tool.GRADIENT,
                                    kind == 0 ? 0xff203c5b : kind == 1 ? 0xffe44d5c : 0xff172b53,
                                    kind == 0 ? 0xff8ed9d5 : kind == 1 ? 0xffffc051 : 0xff27e6ac,
                                    1,
                                    255,
                                    0,
                                    "",
                                    new int[] {0, 0, 127, 511}));
                    design.add(
                            l,
                            new Mark(
                                    Tool.STENCIL,
                                    0xfff1fafb,
                                    0,
                                    50,
                                    220,
                                    kind == 1 ? 25 : 0,
                                    kind == 0 ? "mountain" : kind == 1 ? "stripes" : "wave",
                                    new int[] {64, 230}));
                    design.add(
                            l,
                            new Mark(
                                    Tool.TEXT,
                                    0xfff1fafb,
                                    0,
                                    16,
                                    255,
                                    0,
                                    "SKI",
                                    new int[] {64, 400}));
                    selected = l.marks.size() - 1;
                    changed();
                    build();
                });
    }

    private void enable() {
        for (AbstractWidget w : editingWidgets) w.active = design != null && !pending;
    }

    @Override
    protected void containerTick() {
        ticks++;
        if (strokeHeld && !moving && tool == Tool.SPRAY && live != null && ticks % 3 == 0) {
            int[] p = live.points();
            if (p.length < 2048 && design.points() < BoardDesign.MAX_POINTS) {
                int[] next = Arrays.copyOf(p, p.length + 2);
                next[next.length - 2] = p[p.length - 2];
                next[next.length - 1] = p[p.length - 1];
                live =
                        new Mark(
                                live.tool(),
                                live.color(),
                                live.second(),
                                live.radius(),
                                live.opacity(),
                                live.angle(),
                                live.text(),
                                next);
                layer().marks.set(selected, live);
                changed();
            }
        }
        if (design == null && !menu.board().isEmpty()) {
            source = menu.board().copy();
            revision = DesignData.revision(source);
            baseline = DesignData.read(source);
            BoardDesign draft = WorkshopClient.loadDraft(source, revision);
            design = draft == null ? baseline.copy() : draft;
            dirty = draft != null;
            status = draft == null ? "ready" : "draft_restored";
            chooseLayer();
            build();
        }
        if (dirty && design != null && ticks >= draftAt) {
            if (!WorkshopClient.saveDraft(source, revision, design)) status = "draft_error";
            draftAt = ticks + 100;
        }
        if (pending && ticks - pendingAt > 240) {
            pending = false;
            status = "timeout";
            enable();
        }
    }

    private void save(boolean template) {
        if (design == null || pending) return;
        if (strokeHeld) endStroke();
        try {
            byte[] data = design.encode();
            int total = (data.length + WorkshopPayload.PART_SIZE - 1) / WorkshopPayload.PART_SIZE,
                    batch = new Random().nextInt();
            pending = true;
            pendingAt = ticks;
            status = "saving";
            enable();
            for (int i = 0; i < total; i++)
                WorkshopClient.send.accept(
                        new WorkshopPayload(
                                menu.containerId,
                                revision,
                                batch,
                                template ? 1 : 0,
                                i,
                                total,
                                Arrays.copyOfRange(
                                        data,
                                        i * WorkshopPayload.PART_SIZE,
                                        Math.min(
                                                data.length,
                                                (i + 1) * WorkshopPayload.PART_SIZE))));
        } catch (IOException ex) {
            status = "capacity";
        }
    }

    public void result(WorkshopResult r) {
        if (r.menu() != menu.containerId) return;
        if (r.message().equals("flipped")) {
            status = "flipped";
            return;
        }
        pending = false;
        status = r.message();
        if (status.equals("saved") || status.equals("template_saved")) {
            WorkshopClient.deleteDraft(source, revision);
            revision = r.revision();
            baseline = design.copy();
            baseline.author = minecraft.player.getName().getString();
            design.author = baseline.author;
            dirty = false;
            renderDirty = true;
            undo.clear();
            redo.clear();
        }
        enable();
    }

    @Override
    public void onClose() {
        if (strokeHeld) endStroke();
        if (dirty && design != null) WorkshopClient.saveDraft(source, revision, design);
        super.onClose();
    }

    @Override
    public void removed() {
        if (dirty && design != null) WorkshopClient.saveDraft(source, revision, design);
        if (canvasLocation != null) minecraft.getTextureManager().release(canvasLocation);
        canvasLocation = null;
        canvasTexture = null;
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void renderBg(GuiGraphics g, float dt, int mx, int my) {}

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {}

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float dt) {}

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        g.fill(0, 0, width, height, 0xfa0d1720);
        g.fill(0, 0, width, 31, 0xff1c2c39);
        g.fill(0, 31, panelLeft - 4, height - 43, 0xff14232e);
        g.fill(panelRight - 4, 31, width, height - 43, 0xff14232e);
        g.fill(panelLeft, canvasTop, panelRight - 8, canvasBottom, 0xff243642);
        if (design != null) {
            if (renderDirty) refresh();
            g.enableScissor(panelLeft, canvasTop, panelRight - 8, canvasBottom);
            if (threeD) preview(g);
            else canvas(g, mx, my);
            g.disableScissor();
        }
        super.render(g, mx, my, dt);
        panelScroll(g, panelLeft - 6, leftScroll, leftScrollMax);
        panelScroll(g, width - 6, rightScroll, rightScrollMax);
        g.drawString(font, tr("studio"), 8, 15, LIGHT, false);
        g.drawString(
                font,
                tr(status),
                8,
                height - 15,
                status.endsWith("error") || status.equals("invalid") ? 0xffff9a87 : MUTED,
                false);
        if (design != null) {
            int cost = WorkshopMenu.pigmentCost(baseline, design);
            String detail =
                    tr("cost", cost).getString()
                            + " · "
                            + design.marks()
                            + "/"
                            + BoardDesign.MAX_MARKS;
            g.drawString(font, detail, width - font.width(detail) - 8, height - 15, MUTED, false);
        }
        if (page == 0 && design != null && rightScroll == 0) {
            g.fill(panelRight + 111, 133, panelRight + 129, 145, second);
            g.drawString(font, tr("hex"), panelRight, 95, MUTED, false);
        }
    }

    private void panelScroll(GuiGraphics g, int x, int offset, int maximum) {
        if (maximum <= 0) return;
        int length = canvasBottom - 55;
        int thumb = Math.max(12, length * length / (length + maximum));
        int y = 55 + (length - thumb) * offset / maximum;
        g.fill(x, 55, x + 2, canvasBottom, 0xff314c5a);
        g.fill(x, y, x + 2, y + thumb, ACCENT);
    }

    private void refresh() {
        try {
            boolean board = source.getItem() instanceof SkisItem item && item.gear == SkiGear.BOARD;
            int[] pixels = BoardRaster.render(design, surface, board);
            if (canvasTexture == null) {
                canvasTexture = new DynamicTexture(128, 512, false);
                canvasLocation =
                        minecraft
                                .getTextureManager()
                                .register("ski_workshop_canvas", canvasTexture);
            }
            NativeImage image = canvasTexture.getPixels();
            for (int y = 0; y < 512; y++)
                for (int x = 0; x < 128; x++)
                    image.setPixelRGBA(x, y, BoardTextures.abgr(pixels[x + y * 128]));
            canvasTexture.upload();
            preview = source.copy();
            DesignData.write(preview, design);
            renderDirty = false;
        } catch (IOException ex) {
            status = "capacity";
        }
    }

    private BoardCanvasView view() {
        return BoardCanvasView.fit(
                panelLeft, canvasTop, panelRight - 8, canvasBottom, canvasTurns, zoom, panX, panY);
    }

    private void rotateCanvas(int turns) {
        if (strokeHeld) endStroke();
        canvasTurns = Math.floorMod(canvasTurns + turns, 4);
        fitView();
    }

    private void resetView() {
        if (strokeHeld) endStroke();
        canvasTurns = 0;
        fitView();
    }

    private void fitView() {
        zoom = 1;
        panX = panY = 0;
        panning = false;
    }

    private int[] point(double mx, double my) {
        BoardCanvasView.Point p = view().toDocument(mx, my);
        return new int[] {
            BoardDesign.clamp((int) Math.floor(p.x()), 0, 127),
            BoardDesign.clamp((int) Math.floor(p.y()), 0, 511)
        };
    }

    private boolean inPane(double x, double y) {
        return x >= panelLeft && x < panelRight - 8 && y >= canvasTop && y < canvasBottom;
    }

    private boolean onBoard(double mx, double my) {
        BoardCanvasView.Point p = view().toDocument(mx, my);
        boolean board = source.getItem() instanceof SkisItem item && item.gear == SkiGear.BOARD;
        return BoardRaster.inside((int) Math.floor(p.x()), (int) Math.floor(p.y()), board);
    }

    private void canvas(GuiGraphics g, int mx, int my) {
        BoardCanvasView view = view();
        g.pose().pushPose();
        g.pose().translate(view.centerX(), view.centerY(), 0);
        g.pose().mulPose(Axis.ZP.rotationDegrees(canvasTurns * 90));
        g.pose().scale((float) view.scale(), (float) view.scale(), 1);
        g.pose().translate(-64, -256, 0);
        g.blit(canvasLocation, 0, 0, 0F, 0F, 128, 512, 128, 512);
        if (!hideBindings && surface % 2 == 0) {
            boolean board = source.getItem() instanceof SkisItem item && item.gear == SkiGear.BOARD;
            if (board) {
                g.fill(17, 148, 111, 190, 0x99536571);
                g.fill(17, 321, 111, 363, 0x99536571);
            } else g.fill(25, 270, 103, 310, 0x99536571);
        }
        List<Mark> marks = layer().marks;
        int from = 0;
        for (int i = 0; i < marks.size(); i++) if (marks.get(i).tool() == Tool.UNTAPE) from = i + 1;
        for (int i = from; i < marks.size(); i++) {
            Mark m = marks.get(i);
            if (m.tool() != Tool.TAPE || m.points().length < 4) continue;
            int[] p = m.points();
            g.fill(
                    Math.min(p[0], p[2]),
                    Math.min(p[1], p[3]),
                    Math.max(p[0], p[2]) + 1,
                    Math.max(p[1], p[3]) + 1,
                    0x77f3dc88);
        }
        if (moving && selected >= 0 && selected < marks.size()) {
            Mark m = marks.get(selected);
            int[] p = m.points();
            int minX = p[0], maxX = p[0], minY = p[1], maxY = p[1];
            for (int i = 2; i < p.length; i += 2) {
                minX = Math.min(minX, p[i]);
                maxX = Math.max(maxX, p[i]);
                minY = Math.min(minY, p[i + 1]);
                maxY = Math.max(maxY, p[i + 1]);
            }
            int margin = m.tool() == Tool.TEXT ? m.radius() * 2 : m.radius();
            g.renderOutline(
                    minX - margin,
                    minY - margin,
                    maxX - minX + margin * 2 + 1,
                    maxY - minY + margin * 2 + 1,
                    ACCENT);
        }
        if (inPane(mx, my) && onBoard(mx, my)) {
            int[] p = point(mx, my);
            g.renderOutline(
                    p[0] - radius, p[1] - radius, radius * 2 + 1, radius * 2 + 1, 0xbbffffff);
        }
        g.pose().popPose();
        Component hint = tr("canvas_hint");
        if (font.width(hint) > panelRight - 8 - panelLeft) hint = tr("canvas_hint_short");
        g.drawString(
                font,
                hint,
                (panelLeft + panelRight - 8 - font.width(hint)) / 2,
                canvasBottom - 12,
                MUTED,
                false);
    }

    private void preview(GuiGraphics g) {
        g.flush();
        Lighting.setupForEntityInInventory();
        g.pose().pushPose();
        g.pose()
                .translate(
                        (panelLeft + panelRight - 8) / 2.0, (canvasTop + canvasBottom) / 2.0, 150);
        float s =
                (float)
                        Math.min(
                                (canvasBottom - canvasTop) * 0.48,
                                (panelRight - panelLeft - 12) * 0.5);
        g.pose().scale(s, -s, s);
        g.pose().mulPose(Axis.XP.rotationDegrees(-65));
        g.pose().mulPose(Axis.YP.rotationDegrees((float) rotation));
        if (surface % 2 == 1) g.pose().mulPose(Axis.ZP.rotationDegrees(180));
        WorkshopRenderer.renderBoard(preview, g.pose(), g.bufferSource(), 0xf000f0, hideBindings);
        g.flush();
        g.pose().popPose();
        Lighting.setupFor3DItems();
        g.drawString(
                font,
                tr("preview_hint"),
                (panelLeft + panelRight - 8 - font.width(tr("preview_hint"))) / 2,
                canvasBottom - 12,
                MUTED,
                false);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (editingWidgets.stream().anyMatch(w -> w.visible && w.isMouseOver(mx, my)))
            return super.mouseClicked(mx, my, button);
        if (design == null || pending || !inPane(mx, my)) return super.mouseClicked(mx, my, button);
        setFocused(null);
        lastMouseX = mx;
        lastMouseY = my;
        if (threeD) {
            previewRotating = true;
            return true;
        }
        if (button == 1 || button == 2 || hasAltDown()) {
            panning = true;
            return true;
        }
        if (button != 0 || !onBoard(mx, my)) return false;
        if (hasControlDown()) {
            int[] p = point(mx, my);
            int[] pixels =
                    BoardRaster.render(
                            design,
                            surface,
                            source.getItem() instanceof SkisItem item
                                    && item.gear == SkiGear.BOARD);
            color = pixels[p[0] + p[1] * 128];
            build();
            return true;
        }
        if (layer().locked) {
            status = "locked";
            return true;
        }
        try {
            beforeStroke = design.encode();
        } catch (IOException ex) {
            status = "capacity";
            return true;
        }
        if (moving) {
            int[] p = point(mx, my);
            selected = -1;
            double nearest = Double.MAX_VALUE;
            for (int i = 0; i < layer().marks.size(); i++) {
                Mark m = layer().marks.get(i);
                double dist = Math.hypot(p[0] - m.points()[0], p[1] - m.points()[1]);
                if (dist < nearest && dist <= Math.max(24, m.radius() * 2)) {
                    nearest = dist;
                    selected = i;
                }
            }
            if (selected < 0) return true;
            strokeHeld = true;
            return true;
        }
        live = mark(tool, point(mx, my));
        strokeHeld = true;
        try {
            design.add(layer(), live);
        } catch (IllegalStateException ex) {
            strokeHeld = false;
            status = "capacity";
            return true;
        }
        selected = layer().marks.size() - 1;
        changed();
        if (tool == Tool.FILL || tool == Tool.STENCIL || tool == Tool.TEXT) {
            endStroke();
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (previewRotating) {
            rotation += dx * 0.8;
            return true;
        }
        if (panning) {
            panX += dx;
            panY += dy;
            return true;
        }
        if (!strokeHeld || design == null || pending)
            return super.mouseDragged(mx, my, button, dx, dy);
        if (moving) {
            BoardCanvasView view = view();
            BoardCanvasView.Point delta = view.toDocumentDelta(mx - lastMouseX, my - lastMouseY);
            int deltaX = (int) Math.round(delta.x()), deltaY = (int) Math.round(delta.y());
            if (deltaX != 0 || deltaY != 0) {
                Mark m = layer().marks.get(selected);
                layer().marks.set(selected, m.moved(deltaX, deltaY, 1, 0));
                BoardCanvasView.Point applied = view.toScreenDelta(deltaX, deltaY);
                lastMouseX += applied.x();
                lastMouseY += applied.y();
                changed();
            }
            return true;
        }
        int[] p = point(mx, my), old = live.points(), next;
        if (tool == Tool.RECTANGLE
                || tool == Tool.ELLIPSE
                || tool == Tool.GRADIENT
                || tool == Tool.TAPE
                || tool == Tool.LINE) next = new int[] {old[0], old[1], p[0], p[1]};
        else {
            if (old[old.length - 2] == p[0] && old[old.length - 1] == p[1]) return true;
            if (old.length >= 2048 || design.points() >= BoardDesign.MAX_POINTS) {
                status = "capacity";
                endStroke();
                return true;
            }
            next = Arrays.copyOf(old, old.length + 2);
            next[next.length - 2] = p[0];
            next[next.length - 1] = p[1];
        }
        live =
                new Mark(
                        live.tool(),
                        live.color(),
                        live.second(),
                        live.radius(),
                        live.opacity(),
                        live.angle(),
                        live.text(),
                        next);
        layer().marks.set(selected, live);
        changed();
        return true;
    }

    private void endStroke() {
        if (!strokeHeld) return;
        strokeHeld = false;
        if (!moving && live != null && symmetry != 0) {
            try {
                int[] xy = live.points().clone();
                for (int i = 0; i < xy.length; i += 2) {
                    if (symmetry == 1) xy[i] = 127 - xy[i];
                    else xy[i + 1] = 511 - xy[i + 1];
                }
                design.add(
                        layer(),
                        new Mark(
                                live.tool(),
                                live.color(),
                                live.second(),
                                live.radius(),
                                live.opacity(),
                                Math.floorMod(-live.angle(), 360),
                                live.text(),
                                xy));
            } catch (IllegalStateException ex) {
                status = "capacity";
            }
        }
        try {
            design.encode();
            undo.addLast(beforeStroke);
            while (undo.size() > 40) undo.removeFirst();
            redo.clear();
            changed();
        } catch (IOException ex) {
            try {
                design = BoardDesign.decode(beforeStroke);
            } catch (IOException ignored) {
            }
            status = "capacity";
            renderDirty = true;
        }
        live = null;
        beforeStroke = null;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (strokeHeld) {
            endStroke();
            return true;
        }
        if (panning || previewRotating) {
            panning = previewRotating = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (my >= 55 && my < height - 47 && (mx < panelLeft || mx >= panelRight)) {
            if (mx < panelLeft)
                leftScroll =
                        BoardDesign.clamp(leftScroll - (int) (vertical * 24), 0, leftScrollMax);
            else
                rightScroll =
                        BoardDesign.clamp(rightScroll - (int) (vertical * 24), 0, rightScrollMax);
            build();
            return true;
        }
        if (!inPane(mx, my)) return super.mouseScrolled(mx, my, horizontal, vertical);
        BoardCanvasView old = view();
        zoom = Math.max(0.5, Math.min(12, zoom * Math.pow(1.2, vertical)));
        BoardCanvasView next = old.rescaleAt(view().scale(), mx, my);
        panX += next.centerX() - old.centerX();
        panY += next.centerY() - old.centerY();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (design != null
                && !pending
                && !(getFocused() instanceof EditBox box && box.isFocused())) {
            if (hasControlDown() && key == GLFW.GLFW_KEY_Z) {
                history(hasShiftDown());
                return true;
            }
            if (hasControlDown() && key == GLFW.GLFW_KEY_Y) {
                history(true);
                return true;
            }
            if (key == GLFW.GLFW_KEY_DELETE && selected >= 0) {
                int index = selected;
                action(
                        () -> {
                            if (layer().locked) throw new IllegalStateException("locked");
                            layer().marks.remove(index);
                            selected = -1;
                        });
                return true;
            }
            if (key == GLFW.GLFW_KEY_HOME) {
                resetView();
                return true;
            }
            if (!threeD && key == GLFW.GLFW_KEY_R && !hasControlDown() && !hasAltDown()) {
                rotateCanvas(hasShiftDown() ? -1 : 1);
                return true;
            }
        }
        if (hasControlDown() && key == GLFW.GLFW_KEY_S) {
            save(false);
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    public static final class Slider extends AbstractSliderButton {
        private final String key;
        private final int min, max;
        private final IntConsumer callback;

        public Slider(
                int x,
                int y,
                int width,
                String key,
                int initial,
                int min,
                int max,
                IntConsumer callback) {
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

    void probe(int phase) {
        if (design == null) return;
        if (phase == 0) {
            page = 1;
            build();
        }
        if (phase == 1) {
            threeD = true;
            page = 0;
            build();
        }
        if (phase == 2) {
            threeD = false;
            page = 2;
            build();
            // Exercise the real rotate button, then paint through the transformed mouse input.
            editingWidgets.stream()
                    .filter(w -> w.getMessage().equals(tr("rotate_right")))
                    .map(w -> (Button) w)
                    .findFirst()
                    .orElseThrow()
                    .onPress();
            name.setValue("工坊验证 · 雪");
            text.setValue("滑雪");
            tool = Tool.TEXT;
            radius = 16;
            color = 0xfff3dc91;
            BoardCanvasView.Point at = view().toScreen(64.5, 110.5);
            mouseClicked(at.x(), at.y(), 0);
            mouseReleased(at.x(), at.y(), 0);
            tool = Tool.BRUSH;
            radius = 5;
            color = 0xffeff8ed;
            at = view().toScreen(35.5, 210.5);
            mouseClicked(at.x(), at.y(), 0);
            for (int i = 1; i <= 8; i++) {
                BoardCanvasView.Point next = view().toScreen(35.5 + i * 3, 210.5 + i * 4);
                mouseDragged(next.x(), next.y(), 0, next.x() - at.x(), next.y() - at.y());
                at = next;
            }
            mouseReleased(at.x(), at.y(), 0);
            probeRotation();
        }
        if (phase == 3) save(true);
        if (phase == 4) {
            try {
                BoardDesign draft = design.copy();
                draft.title = "草稿恢复验证";
                boolean written = WorkshopClient.saveDraft(source, revision, draft);
                BoardDesign restored = WorkshopClient.loadDraft(source, revision);
                boolean recovered =
                        restored != null && Arrays.equals(draft.encode(), restored.encode());
                WorkshopClient.deleteDraft(source, revision);
                boolean removed = WorkshopClient.loadDraft(source, revision) == null;
                var report = new com.google.gson.JsonObject();
                report.addProperty("draft_written", written);
                report.addProperty("draft_restored", recovered);
                report.addProperty("draft_deleted_after_save", removed);
                var folder = minecraft.gameDirectory.toPath().resolve("workshop-evidence");
                java.nio.file.Files.createDirectories(folder);
                java.nio.file.Files.writeString(folder.resolve("client.json"), report.toString());
                if (!written || !recovered || !removed)
                    throw new IOException("Draft validation failed");
            } catch (IOException ex) {
                dev.ski.Ski.LOGGER.error("Workshop client validation failed", ex);
            }
        }
    }

    private void probeRotation() {
        try {
            byte[] original = design.encode();
            int steps = undo.size();
            for (int i = 0; i < 4; i++) rotateCanvas(1);
            boolean viewOnly = Arrays.equals(original, design.encode()) && undo.size() == steps;
            Mark stroke = layer().marks.getLast();
            int[] expected = new int[18];
            for (int i = 0; i <= 8; i++) {
                expected[i * 2] = 35 + i * 3;
                expected[i * 2 + 1] = 210 + i * 4;
            }
            boolean painted = Arrays.equals(expected, stroke.points());
            BoardCanvasView.Point start = view().toScreen(35.5, 210.5);
            BoardCanvasView.Point end = view().toScreen(39.5, 204.5);
            moving = true;
            mouseClicked(start.x(), start.y(), 0);
            mouseDragged(end.x(), end.y(), 0, end.x() - start.x(), end.y() - start.y());
            mouseReleased(end.x(), end.y(), 0);
            boolean moved =
                    Arrays.equals(
                            stroke.moved(4, -6, 1, 0).points(), layer().marks.getLast().points());
            history(false);
            moving = false;
            boolean restored = Arrays.equals(original, design.encode());
            BoardCanvasView.Point cursor = view().toScreen(58.5, 240.5);
            mouseScrolled(cursor.x(), cursor.y(), 0, 2);
            BoardCanvasView.Point zoomed = view().toDocument(cursor.x(), cursor.y());
            boolean anchored =
                    Math.abs(zoomed.x() - 58.5) < 1.0E-8 && Math.abs(zoomed.y() - 240.5) < 1.0E-8;
            mouseClicked(cursor.x(), cursor.y(), 1);
            mouseDragged(cursor.x() + 12, cursor.y() - 7, 1, 12, -7);
            mouseReleased(cursor.x() + 12, cursor.y() - 7, 1);
            BoardCanvasView.Point panned = view().toDocument(cursor.x() + 12, cursor.y() - 7);
            boolean pan =
                    Math.abs(panned.x() - 58.5) < 1.0E-8 && Math.abs(panned.y() - 240.5) < 1.0E-8;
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
