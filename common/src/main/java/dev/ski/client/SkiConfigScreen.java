package dev.ski.client;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Where a player sets what {@link SkiConfig} keeps: got to from the list of mods. */
public class SkiConfigScreen extends Screen {
	/** What the way down can be set to reach, in blocks. */
	private static final int[] REACHES = {64, 96, 128, 160, 256, 384, 512, 768, 1024, 1536, 2048, 3072, 4096};
	/** How steep a way can be set to be liked, as how many blocks along there are to be to one down: the last is as steep as may be. */
	private static final float[] GENTLES = {6, 4, 3, 2, 1.5F, 1, 1 / SkiConfig.GENTLE_MOST};
	/** How much snow the skis can be set to throw up, in hundredths, a step of the slider apart. */
	private static final int SNOW_STEP = 25;
	private static final int WIDTH = 310, HALF = 150, WHITE = 0xFFFFFF, GREY = 0xA0A0A0;

	@Nullable
	private final Screen parent;
	private MultiLineLabel note = MultiLineLabel.EMPTY, gentleNote = MultiLineLabel.EMPTY;
	/** How far down the screen the second of the notes is. */
	private int gentleNoteY;

	public SkiConfigScreen(@Nullable Screen parent) {
		super(Component.translatable("screen.ski.config"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		note = MultiLineLabel.create(font, Component.translatable("option.ski.route_reach.note"), WIDTH);
		gentleNote = MultiLineLabel.create(font, Component.translatable("option.ski.route_gentle.note"), WIDTH);
		addRenderableWidget(new Reach(width / 2 - WIDTH / 2, 40));
		int y = 66 + note.getLineCount() * (font.lineHeight + 2) + 6;
		addRenderableWidget(new Gentle(width / 2 - WIDTH / 2, y));
		gentleNoteY = y + 26;
		y = gentleNoteY + gentleNote.getLineCount() * (font.lineHeight + 2) + 6;
		// Two to a row, for the screen not to run out of room.
		addRenderableWidget(CycleButton.onOffBuilder(SkiConfig.minimap).create(width / 2 - WIDTH / 2, y, HALF, 20, Component.translatable("option.ski.minimap"),
				(button, shown) -> SkiConfig.minimap = shown));
		addRenderableWidget(new Snow(width / 2 + WIDTH / 2 - HALF, y));
		addRenderableWidget(CycleButton.booleanBuilder(Component.translatable("option.ski.view.level"), Component.translatable("option.ski.view.over")).withInitialValue(SkiConfig.level)
				.create(width / 2 - WIDTH / 2, y + 24, HALF, 20, Component.translatable("option.ski.view"), (button, level) -> SkiConfig.level = level));
		addRenderableWidget(Button.builder(Component.translatable("option.ski.radio.open"), button -> {
			SkiConfig.save();
			minecraft.setScreen(new SkiRadioScreen(this));
		}).bounds(width / 2 + WIDTH / 2 - HALF, y + 24, HALF, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).bounds(width / 2 - 100, height - 30, 200, 20).build());
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		super.render(graphics, mouseX, mouseY, partialTick);
		graphics.drawCenteredString(font, title, width / 2, 15, WHITE);
		note.renderLeftAligned(graphics, width / 2 - WIDTH / 2, 66, font.lineHeight + 2, GREY);
		gentleNote.renderLeftAligned(graphics, width / 2 - WIDTH / 2, gentleNoteY, font.lineHeight + 2, GREY);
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

	/** Slides from no snow thrown up to the most of it. */
	private static final class Snow extends AbstractSliderButton {
		Snow(int x, int y) {
			super(x, y, HALF, 20, CommonComponents.EMPTY, (double) SkiConfig.snow / SkiConfig.SNOW_MOST);
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(SkiConfig.snow == 0 ? Component.translatable("option.ski.snow.none") : Component.translatable("option.ski.snow", SkiConfig.snow));
		}

		@Override
		protected void applyValue() {
			SkiConfig.snow = (int) Math.round(value * SkiConfig.SNOW_MOST / SNOW_STEP) * SNOW_STEP;
		}
	}

	/** Slides from the gentlest that a way can be liked to the steepest. */
	private static final class Gentle extends AbstractSliderButton {
		Gentle(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, 0);
			int nearest = 0;
			for (int i = 1; i < GENTLES.length; i++) {
				if (Math.abs(1 / GENTLES[i] - SkiConfig.gentle) < Math.abs(1 / GENTLES[nearest] - SkiConfig.gentle)) {
					nearest = i;
				}
			}
			value = (double) nearest / (GENTLES.length - 1);
			updateMessage();
		}

		private int set() {
			return (int) Math.round(value * (GENTLES.length - 1));
		}

		@Override
		protected void updateMessage() {
			float along = GENTLES[set()];
			setMessage(set() == GENTLES.length - 1 ? Component.translatable("option.ski.route_gentle.any")
					: Component.translatable("option.ski.route_gentle", along == (int) along ? String.valueOf((int) along) : String.valueOf(along)));
		}

		@Override
		protected void applyValue() {
			SkiConfig.gentle = 1 / GENTLES[set()];
		}
	}
}
