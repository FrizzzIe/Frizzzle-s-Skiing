package dev.ski.client.config;

import dev.ski.client.render.NanoXessMotion;
import org.jetbrains.annotations.Nullable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Opt-in experimental features, all disabled by default until verified across environments. */
public class ExperimentalScreen extends Screen {
	private static final int WIDTH = 310, WHITE = 0xFFFFFF, GREY = 0xA0A0A0;

	@Nullable
	private final Screen parent;
	private MultiLineLabel note = MultiLineLabel.EMPTY;

	public ExperimentalScreen(@Nullable Screen parent) {
		super(Component.translatable("screen.ski.experimental"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		note = MultiLineLabel.create(font, Component.translatable("screen.ski.experimental.note"), WIDTH);
		int left = width / 2 - WIDTH / 2;
		int y = 40 + note.getLineCount() * (font.lineHeight + 2) + 10;
		addRenderableWidget(CycleButton.onOffBuilder(ClientConfig.walls)
				.withTooltip(on -> Tooltip.create(Component.translatable("option.ski.walls.note")))
				.create(left, y, WIDTH, 20, Component.translatable("option.ski.walls"), (button, on) -> ClientConfig.walls = on));
		Component xessTooltip = NanoXessMotion.available()
				? Component.translatable("option.ski.xess_motion.note")
				: Component.translatable("option.ski.xess_motion.missing");
		addRenderableWidget(CycleButton.onOffBuilder(ClientConfig.xessMotion)
				.withTooltip(on -> Tooltip.create(xessTooltip))
				.create(left, y + 26, WIDTH, 20, Component.translatable("option.ski.xess_motion"), (button, on) -> ClientConfig.xessMotion = on));
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).bounds(width / 2 - 100, height - 30, 200, 20).build());
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		super.render(graphics, mouseX, mouseY, partialTick);
		graphics.drawCenteredString(font, title, width / 2, 15, WHITE);
		note.renderLeftAligned(graphics, width / 2 - WIDTH / 2, 36, font.lineHeight + 2, GREY);
	}

	@Override
	public void onClose() {
		ClientConfig.save();
		minecraft.setScreen(parent);
	}
}
