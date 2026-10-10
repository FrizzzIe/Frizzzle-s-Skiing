package dev.ski.client;

import dev.ski.paint.*;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;

public final class PaintToolScreen extends Screen {
    private final InteractionHand hand;
    private int color, radius, opacity;
    private EditBox hex;

    public PaintToolScreen(InteractionHand hand) {
        super(Component.translatable("screen.ski.paint_tool"));
        this.hand = hand;
    }

    @Override
    protected void init() {
        var stack = minecraft.player.getItemInHand(hand);
        color = PaintTool.color(stack);
        radius = PaintTool.radius(stack);
        opacity = PaintTool.opacity(stack);
        int x = width / 2 - 110, y = height / 2 - 90;
        int[] colors = WorkshopScreen.COLORS;
        for (int i = 0; i < colors.length; i++) {
            final int c = colors[i];
            addRenderableWidget(
                    Button.builder(
                                    Component.literal("■").withColor(c),
                                    b -> {
                                        color = c;
                                        hex.setValue(String.format("%06X", c & 0xffffff));
                                    })
                            .bounds(x + (i % 8) * 28, y + 25 + (i / 8) * 24, 24, 20)
                            .build());
        }
        hex =
                addRenderableWidget(
                        new EditBox(
                                font,
                                x,
                                y + 77,
                                220,
                                20,
                                Component.translatable("workshop.ski.color")));
        hex.setMaxLength(6);
        hex.setValue(String.format("%06X", color & 0xffffff));
        hex.setResponder(
                v -> {
                    if (v.matches("[0-9a-fA-F]{6}")) color = 0xff000000 | Integer.parseInt(v, 16);
                });
        addRenderableWidget(
                new WorkshopScreen.Slider(
                        x, y + 103, 220, "radius", radius, 1, 48, v -> radius = v));
        addRenderableWidget(
                new WorkshopScreen.Slider(
                        x, y + 129, 220, "opacity", opacity, 1, 255, v -> opacity = v));
        addRenderableWidget(
                Button.builder(Component.translatable("gui.done"), b -> onClose())
                        .bounds(x, y + 155, 220, 20)
                        .build());
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        g.fill(0, 0, width, height, 0xdd101b25);
        super.render(g, mx, my, dt);
        g.drawCenteredString(font, title, width / 2, height / 2 - 87, 0xffeef6fa);
        g.fill(width / 2 + 115, height / 2 - 13, width / 2 + 133, height / 2 + 7, color);
    }

    @Override
    public void onClose() {
        WorkshopClient.tool.accept(
                new ToolPayload(hand == InteractionHand.OFF_HAND, color, radius, opacity));
        minecraft.setScreen(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
