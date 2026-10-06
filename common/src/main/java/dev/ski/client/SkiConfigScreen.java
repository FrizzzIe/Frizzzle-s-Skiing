package dev.ski.client;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Where a player sets what {@link SkiConfig} keeps: got to from the list of mods. */
public class SkiConfigScreen extends Screen {
	/** What the way down can be set to reach, in blocks. */
	private static final int[] REACHES = {64, 96, 128, 160, 256, 384, 512, 768, 1024, 1536, 2048, 3072, 4096};
	private static final int WIDTH = 310, WHITE = 0xFFFFFF, GREY = 0xA0A0A0;

	@Nullable
	private final Screen parent;
	private MultiLineLabel note = MultiLineLabel.EMPTY;

	public SkiConfigScreen(@Nullable Screen parent) {
		super(Component.translatable("screen.ski.config"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		note = MultiLineLabel.create(font, Component.translatable("option.ski.route_reach.note"), WIDTH);
		addRenderableWidget(new Reach(width / 2 - WIDTH / 2, 50));
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).bounds(width / 2 - 100, height - 30, 200, 20).build());
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		super.render(graphics, mouseX, mouseY, partialTick);
		graphics.drawCenteredString(font, title, width / 2, 20, WHITE);
		note.renderLeftAligned(graphics, width / 2 - WIDTH / 2, 80, font.lineHeight + 2, GREY);
	}

	@Override
	public void onClose() {
		SkiConfig.save();
		minecraft.setScreen(parent);
	}

	/** Slides from the least that the way can reach to the most, by way of the rest. */
	private static final class Reach extends AbstractSliderButton {
		Reach(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, 0);
			// As near as it can be put to what is set, which may be something that was written into the file.
			int nearest = 0;
			for (int i = 1; i < REACHES.length; i++) {
				if (Math.abs(REACHES[i] - SkiConfig.reach) < Math.abs(REACHES[nearest] - SkiConfig.reach)) {
					nearest = i;
				}
			}
			value = (double) nearest / (REACHES.length - 1);
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("option.ski.route_reach", SkiConfig.reach));
		}

		@Override
		protected void applyValue() {
			SkiConfig.reach = REACHES[(int) Math.round(value * (REACHES.length - 1))];
		}
	}
}
