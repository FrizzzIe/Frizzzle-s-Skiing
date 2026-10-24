package dev.ski.client.input;

import java.util.ArrayList;
import java.util.List;

import dev.ski.client.config.ClientConfig;
import dev.ski.client.config.ConfigScreen;
import org.jetbrains.annotations.Nullable;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Where a player sets what {@link Radio} makes of their sticks, and sees what it does make of them: got to
 * from {@link ConfigScreen}.
 */
public class RadioScreen extends Screen {
	private static final String[] STICKS = {"roll", "pitch", "yaw", "throttle"};
	private static final int WIDTH = 310, HALF = 150, THIRD = 100, WHITE = 0xFFFFFF, GREY = 0xA0A0A0;
	/** How far apart the sticks are, one below the other, and where across each of them its buttons and its bar are, and how wide. */
	private static final int ROW = 22, BIND = 120, BIND_WIDE = 70, BACKWARDS = 192, BACKWARDS_WIDE = 54, BAR = 250, BAR_WIDE = 60;
	/** What the bars are drawn in: what there is no stick for, what it could be, and what it is. */
	private static final int NONE = 0xFF303030, TROUGH = 0xFF101010, FILL = 0xFFE0E0E0, MIDDLE = 0xFF808080;

	@Nullable
	private final Screen parent;
	private final Button[] bind = new Button[Radio.STICKS];
	private final List<CycleButton<Boolean>> backwards = new ArrayList<>();
	private Button device, calibrate, jump, clearJump;
	/** How far down the screen the first of the buttons is. */
	private int top;

	public RadioScreen(@Nullable Screen parent) {
		super(Component.translatable("screen.ski.radio"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int left = width / 2 - WIDTH / 2, right = width / 2 + WIDTH / 2 - HALF;
		top = Math.max(18, height / 2 - 119);
		addRenderableWidget(CycleButton.onOffBuilder(ClientConfig.radio).create(left, top, HALF, 20, Component.translatable("option.ski.radio"), (button, on) -> ClientConfig.radio = on));
		backwards.clear();
		device = addRenderableWidget(Button.builder(CommonComponents.EMPTY, button -> Radio.next()).bounds(right, top, HALF, 20).build());
		for (int i = 0; i < Radio.STICKS; i++) {
			int which = i, y = top + 26 + i * ROW;
			bind[i] = addRenderableWidget(Button.builder(CommonComponents.EMPTY, button -> Radio.bind(Radio.binding() == which ? -1 : which)).bounds(left + BIND, y, BIND_WIDE, 20).build());
			backwards.add(addRenderableWidget(CycleButton.onOffBuilder(ClientConfig.radioBackwards[i]).create(left + BACKWARDS, y, BACKWARDS_WIDE, 20,
					Component.translatable("option.ski.radio.backwards"), (button, on) -> ClientConfig.radioBackwards[which] = on)));
		}
		int jumpY = top + 30 + Radio.STICKS * ROW;
		jump = addRenderableWidget(Button.builder(CommonComponents.EMPTY, button -> Radio.bindJump()).bounds(left + BIND, jumpY, BACKWARDS + BACKWARDS_WIDE - BIND, 20).build());
		jump.setTooltip(Tooltip.create(Component.translatable("option.ski.radio.jump.note")));
		clearJump = addRenderableWidget(Button.builder(Component.translatable("option.ski.radio.jump.clear"), button -> Radio.clearJump()).bounds(left + BAR, jumpY, BAR_WIDE, 20).build());
		int y = jumpY + 24;
		addRenderableWidget(new Dead(left, y));
		addRenderableWidget(new Expo(left + THIRD + 5, y));
		addRenderableWidget(CycleButton.onOffBuilder(ClientConfig.radioGrace).create(left + WIDTH - THIRD, y, THIRD, 20, Component.translatable("option.ski.radio.grace"), (button, on) -> ClientConfig.radioGrace = on))
				.setTooltip(Tooltip.create(Component.translatable("option.ski.radio.grace.note")));
		addRenderableWidget(new Turn(left, y + 24));
		calibrate = addRenderableWidget(Button.builder(CommonComponents.EMPTY, button -> Radio.calibrate(!Radio.calibrating())).bounds(right, y + 24, HALF, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).bounds(width / 2 - 100, height - 24, 200, 20).build());
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
		// What is on the buttons is what the sticks have just been found to be, which they may have been by being moved.
		String name = Radio.name();
		device.setMessage(name.isEmpty() ? Component.translatable("option.ski.radio.none") : Component.literal(name));
		calibrate.setMessage(Component.translatable(Radio.calibrating() ? "option.ski.radio.calibrating" : "option.ski.radio.calibrate"));
		jump.setMessage(Radio.bindingJump() ? Component.translatable("option.ski.radio.jump.move")
				: ClientConfig.radioJumpButton >= 0 ? Component.translatable("option.ski.radio.button", ClientConfig.radioJumpButton + 1)
						: ClientConfig.radioJumpChannel >= 0 ? Component.translatable("option.ski.radio.channel", ClientConfig.radioJumpChannel + 1)
								: Component.translatable("option.ski.radio.jump.pitch"));
		jump.active = !name.isEmpty();
		clearJump.active = Radio.jumpBound() || Radio.bindingJump();
		for (int i = 0; i < Radio.STICKS; i++) {
			bind[i].setMessage(Radio.binding() == i ? Component.translatable("option.ski.radio." + STICKS[i] + ".move")
					: Component.translatable("option.ski.radio.channel", ClientConfig.radioChannel[i] + 1));
			backwards.get(i).setValue(ClientConfig.radioBackwards[i]);
		}
		super.render(graphics, mouseX, mouseY, partialTick);
		graphics.drawCenteredString(font, title, width / 2, top - 13, WHITE);
		int left = width / 2 - WIDTH / 2;
		for (int i = 0; i < Radio.STICKS; i++) {
			int y = top + 26 + i * ROW;
			graphics.drawString(font, Component.translatable("option.ski.radio." + STICKS[i]), left, y + 1, WHITE);
			String action = i == Radio.PITCH && Radio.jumpBound() ? "option.ski.radio.pitch.does.bound" : "option.ski.radio." + STICKS[i] + ".does";
			graphics.drawString(font, Component.translatable(action), left, y + 11, GREY);
			bar(graphics, left + BAR, y + 6, BAR_WIDE, 8, Radio.stick(i), Radio.name().isEmpty() ? NONE : TROUGH);
		}
		int jumpY = top + 30 + Radio.STICKS * ROW;
		graphics.drawString(font, Component.translatable("option.ski.radio.jump"), left, jumpY + 1, WHITE);
		graphics.drawString(font, Component.translatable("option.ski.radio.jump.does"), left, jumpY + 11, GREY);
		// All that the radio has to say, as it comes, for it to be seen that it says anything.
		int y = top + 106 + Radio.STICKS * ROW, wide = (WIDTH - (Radio.CHANNELS - 1) * 4) / Radio.CHANNELS;
		if (y + 15 > height - 30) return;
		for (int i = 0; i < Radio.CHANNELS; i++) {
			int x = left + i * (wide + 4);
			graphics.drawCenteredString(font, String.valueOf(i + 1), x + wide / 2, y, GREY);
			bar(graphics, x, y + 10, wide, 5, Radio.raw(i), i < Radio.channels() ? TROUGH : NONE);
		}
	}

	/** Draws how far from its middle something is, from -1 at the left to 1 at the right. */
	private static void bar(GuiGraphics graphics, int x, int y, int wide, int high, float value, int trough) {
		graphics.fill(x, y, x + wide, y + high, trough);
		int middle = x + wide / 2, at = middle + Math.round(Math.max(-1, Math.min(1, value)) * (wide / 2));
		graphics.fill(Math.min(middle, at), y, Math.max(middle, at), y + high, FILL);
		graphics.fill(middle, y - 1, middle + 1, y + high + 1, MIDDLE);
	}

	@Override
	public void onClose() {
		Radio.calibrate(false);
		ClientConfig.save();
		minecraft.setScreen(parent);
	}

	/** Slides from a stick that is heard wherever it is to one that is not for some way round its middle. */
	private static final class Dead extends AbstractSliderButton {
		Dead(int x, int y) {
			super(x, y, THIRD, 20, CommonComponents.EMPTY, ClientConfig.radioDead / ClientConfig.DEAD_MOST);
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("option.ski.radio.dead", Math.round(ClientConfig.radioDead * 100)));
		}

		@Override
		protected void applyValue() {
			ClientConfig.radioDead = (float) Math.round(value * ClientConfig.DEAD_MOST * 100) / 100;
		}
	}

	/** Slides from a stick that does as much as it is moved to one that does next to nothing near its middle. */
	private static final class Expo extends AbstractSliderButton {
		Expo(int x, int y) {
			super(x, y, THIRD, 20, CommonComponents.EMPTY, ClientConfig.radioExpo);
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("option.ski.radio.expo", Math.round(ClientConfig.radioExpo * 100)));
		}

		@Override
		protected void applyValue() {
			ClientConfig.radioExpo = (float) Math.round(value * 20) / 20;
		}
	}

	/** Slides from the slowest that a skier can be set to turn on the ground to the fastest, said in degrees a second. */
	private static final class Turn extends AbstractSliderButton {
		Turn(int x, int y) {
			super(x, y, HALF, 20, CommonComponents.EMPTY, (ClientConfig.radioTurn - ClientConfig.TURN_LEAST) / (ClientConfig.TURN_MOST - ClientConfig.TURN_LEAST));
			updateMessage();
		}

		@Override
		protected void updateMessage() {
			setMessage(Component.translatable("option.ski.radio.turn", Math.round(ClientConfig.radioTurn * 20)));
		}

		@Override
		protected void applyValue() {
			ClientConfig.radioTurn = Math.round((ClientConfig.TURN_LEAST + value * (ClientConfig.TURN_MOST - ClientConfig.TURN_LEAST)) * 20) / 20F;
		}
	}
}
