package dev.ski.client.config;

import dev.ski.core.route.Route;
import org.jetbrains.annotations.Nullable;

import dev.ski.client.input.RadioScreen;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Where a player sets what {@link ClientConfig} keeps: got to from the list of mods. */
public class ConfigScreen extends Screen {
	/** What the way down can be set to reach, in blocks. */
	private static final int[] REACHES = {64, 96, 128, 160, 256, 384, 512, 768, 1024, 1536, 2048, 3072, 4096};
	/** How steep a way can be set to be liked, as how many blocks along there are to be to one down: the last is as steep as may be. */
	private static final float[] GENTLES = {6, 4, 3, 2, 1.5F, 1, 1 / ClientConfig.GENTLE_MOST};
	/** How much snow the skis can be set to throw up, in hundredths, a step of the slider apart. */
	private static final int SNOW_STEP = 25;
	/** As much as a step is of how much the body can be set to do of its own weight. */
	private static final int BODY_STEP = 10;
	/** As much as a step is of how far the view can be set to be drawn down a fall. */
	private static final int FALL_LOOK_STEP = 10;
	private static final int WIDTH = 310, HALF = 150, WHITE = 0xFFFFFF, GREY = 0xA0A0A0;

	@Nullable
	private final Screen parent;
	private MultiLineLabel note = MultiLineLabel.EMPTY, gentleNote = MultiLineLabel.EMPTY;
	/** How far down the screen the second of the notes is. */
	private int gentleNoteY;

	public ConfigScreen(@Nullable Screen parent) {
		super(Component.translatable("screen.ski.config"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		note = MultiLineLabel.create(font, Component.translatable("option.ski.route_reach.note"), WIDTH);
		gentleNote = MultiLineLabel.create(font, Component.translatable("option.ski.route_gentle.note"), WIDTH);
		int gentleY = 66 + note.getLineCount() * (font.lineHeight + 2) + 6;
		gentleNoteY = gentleY + 26;
		int y = gentleNoteY + gentleNote.getLineCount() * (font.lineHeight + 2) + 6;
		if (y + 140 > height - 40) {
			// Keep every setting reachable at large GUI scales; the full notes remain in tooltips.
			note = gentleNote = MultiLineLabel.EMPTY;
			gentleY = 66;
			y = 92;
		}
		Gentle gentle = new Gentle(width / 2 - WIDTH / 2, gentleY);
		// The kind of way that is shown is picked on the map, and the fastest has no use for this.
		if (ClientConfig.routeMode == Route.Mode.FAST) {
			gentle.active = false;
			gentle.setTooltip(Tooltip.create(Component.translatable("option.ski.route_gentle.fast")));
		}
		addRenderableWidget(new Reach(width / 2 - WIDTH / 2, 40));
		addRenderableWidget(gentle);
		// Two to a row, for the screen not to run out of room.
		addRenderableWidget(CycleButton.onOffBuilder(ClientConfig.minimap).create(width / 2 - WIDTH / 2, y, HALF, 20, Component.translatable("option.ski.minimap"),
				(button, shown) -> ClientConfig.minimap = shown));
		addRenderableWidget(new Snow(width / 2 + WIDTH / 2 - HALF, y));
		addRenderableWidget(CycleButton.booleanBuilder(Component.translatable("option.ski.view.level"), Component.translatable("option.ski.view.over")).withInitialValue(ClientConfig.level)
				.create(width / 2 - WIDTH / 2, y + 24, HALF, 20, Component.translatable("option.ski.view"), (button, level) -> ClientConfig.level = level));
		addRenderableWidget(Button.builder(Component.translatable("option.ski.radio.open"), button -> {
			ClientConfig.save();
			minecraft.setScreen(new RadioScreen(this));
		}).bounds(width / 2 + WIDTH / 2 - HALF, y + 24, HALF, 20).build());
		addRenderableWidget(new AirRate(width / 2 - WIDTH / 2, y + 48));
		addRenderableWidget(new Body(width / 2 - WIDTH / 2, y + 72));
		addRenderableWidget(new FallLook(width / 2 - WIDTH / 2, y + 96));
		addRenderableWidget(Button.builder(Component.translatable("option.ski.experimental.open"), button -> {
			ClientConfig.save();
			minecraft.setScreen(new ExperimentalScreen(this));
		}).tooltip(Tooltip.create(Component.translatable("option.ski.experimental.note"))).bounds(width / 2 - WIDTH / 2, y + 120, WIDTH, 20).build());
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
		ClientConfig.save();
		minecraft.setScreen(parent);
	}

	/** Slides from the least that the way can reach to the most, by way of the rest. */
	private static final class Reach extends AbstractSliderButton {
		Reach(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, 0);
			setTooltip(Tooltip.create(Component.translatable("option.ski.route_reach.note")));
			// As near as it can be put to what is set, which may be something that was written into the file.
			int nearest = 0;
			for (int i = 1; i < REACHES.length; i++) {
				if (Math.abs(REACHES[i] - ClientConfig.reach) < Math.abs(REACHES[nearest] - ClientConfig.reach)) {
					nearest = i;
				}
			}
			value = (double) nearest / (REACHES.length - 1);
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("option.ski.route_reach", ClientConfig.reach));
		}

		@Override
		protected void applyValue() {
			ClientConfig.reach = REACHES[(int) Math.round(value * (REACHES.length - 1))];
		}
	}

	/** The maximum rate of the three airborne body controls, including their existing tuck bonus. */
	private static final class AirRate extends AbstractSliderButton {
		AirRate(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, (double) (ClientConfig.airRate - ClientConfig.AIR_RATE_LEAST) / (ClientConfig.AIR_RATE_MOST - ClientConfig.AIR_RATE_LEAST));
			setTooltip(Tooltip.create(Component.translatable("option.ski.air_rate.note")));
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("option.ski.air_rate", ClientConfig.airRate));
		}

		@Override
		protected void applyValue() {
			ClientConfig.airRate = ClientConfig.AIR_RATE_LEAST + (int) Math.round(value * (ClientConfig.AIR_RATE_MOST - ClientConfig.AIR_RATE_LEAST));
		}
	}

	/** Slides from no snow thrown up to the most of it. */
	private static final class Snow extends AbstractSliderButton {
		Snow(int x, int y) {
			super(x, y, HALF, 20, CommonComponents.EMPTY, (double) ClientConfig.snow / ClientConfig.SNOW_MOST);
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(ClientConfig.snow == 0 ? Component.translatable("option.ski.snow.none") : Component.translatable("option.ski.snow", ClientConfig.snow));
		}

		@Override
		protected void applyValue() {
			ClientConfig.snow = (int) Math.round(value * ClientConfig.SNOW_MOST / SNOW_STEP) * SNOW_STEP;
		}
	}

	/** Slides from a body held stiff to one that is thrown about twice as much as it is if nothing is said. */
	private static final class Body extends AbstractSliderButton {
		Body(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, (double) ClientConfig.body / ClientConfig.BODY_MOST);
			setTooltip(Tooltip.create(Component.translatable("option.ski.body.note")));
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(ClientConfig.body == 0 ? Component.translatable("option.ski.body.none") : Component.translatable("option.ski.body", ClientConfig.body));
		}

		@Override
		protected void applyValue() {
			ClientConfig.body = (int) Math.round(value * ClientConfig.BODY_MOST / BODY_STEP) * BODY_STEP;
		}
	}

	/** Slides from a view that stays where it is put in a fall to one that goes all the way to where the fall is taking it. */
	private static final class FallLook extends AbstractSliderButton {
		FallLook(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, (double) ClientConfig.fallLook / ClientConfig.FALL_LOOK_MOST);
			setTooltip(Tooltip.create(Component.translatable("option.ski.fall_look.note")));
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(ClientConfig.fallLook == 0 ? Component.translatable("option.ski.fall_look.none") : Component.translatable("option.ski.fall_look", ClientConfig.fallLook));
		}

		@Override
		protected void applyValue() {
			ClientConfig.fallLook = (int) Math.round(value * ClientConfig.FALL_LOOK_MOST / FALL_LOOK_STEP) * FALL_LOOK_STEP;
		}
	}

	/** Slides from the gentlest that a way can be liked to the steepest. */
	private static final class Gentle extends AbstractSliderButton {
		Gentle(int x, int y) {
			super(x, y, WIDTH, 20, CommonComponents.EMPTY, 0);
			setTooltip(Tooltip.create(Component.translatable("option.ski.route_gentle.note")));
			int nearest = 0;
			for (int i = 1; i < GENTLES.length; i++) {
				if (Math.abs(1 / GENTLES[i] - ClientConfig.gentle) < Math.abs(1 / GENTLES[nearest] - ClientConfig.gentle)) {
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
			ClientConfig.gentle = 1 / GENTLES[set()];
		}
	}
}
