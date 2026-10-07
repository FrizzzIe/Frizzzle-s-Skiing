package dev.ski.client;

import java.nio.FloatBuffer;
import java.util.Arrays;

import org.lwjgl.glfw.GLFW;

import dev.ski.SkiState;
import dev.ski.SkisItem;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * A radio of the kind that model aircraft are flown with, plugged in to be a joystick, which is what such a
 * radio says it is when asked: or any other thing with sticks. A stick is somewhere between one end of its way
 * and the other, where a key is down or up, and a skier who has two of them has a say in how hard they do
 * what a key would have them do with all their might.
 *
 * <p>There are four things that the sticks say, named as those who fly with them name them. On the ground,
 * {@link #ROLL} turns the skier, and {@link #YAW} throws their skis round, which is faster than edges hold;
 * {@link #PITCH} pushed forward has them push with their poles, and pulled back, brake as hard as it is pulled.
 * In the air, pitch turns them over forwards or backwards and roll sideways, as fast as the stick is far from
 * its middle, and yaw turns them round. {@link #HEIGHT} is the stick that stays where it is put, and how high
 * it is put is how high the skier stands: low is a tuck, in which all of that turning goes faster, and from
 * low, a stick that is pushed up fast is a jump.
 *
 * <p>The game is asked for what the sticks say, through the library that it has for its window, and has no
 * part in it otherwise.
 */
public final class SkiRadio {
	/** The sticks, in the order that what is set for them is kept in. */
	public static final int ROLL = 0, PITCH = 1, YAW = 2, HEIGHT = 3, STICKS = 4;
	/** How many channels of a radio are looked at: those that it has sticks and knobs on, the rest being switches. */
	public static final int CHANNELS = 8;
	/** How far a channel has to be seen to go, of the 2 that it should, to be taken for one that a stick moves. */
	static final float TRAVEL = 0.6F;

	/** How fast the yaw stick throws the skis round on the ground, and turns the skier in the air, in degrees a tick. */
	private static final float PIVOT = 10, SPIN = 17;
	/** A skier who is tucked up turns this much faster in the air, as they turn over faster. */
	private static final float SPIN_TUCK = 1.4F;
	/**
	 * For this many ticks after the ground has dropped away the sticks go on doing what they do on it. Skis
	 * are off the ground for a moment at every bump, and a skier who was turning, or pushing, is not to be
	 * turned over for it.
	 */
	private static final int GRACE = 4;
	/** How far forward the pitch stick is pushed for the poles to be used. */
	private static final float PUSH = 0.3F;
	/** How far down the skier is, of all the way, from which they are tucked and bent for a jump, and up to where they stay so. */
	private static final float BENT = 0.6F, RISEN = 0.4F;
	/** How fast they come up for that to be a jump, in all the way a tick, taken over the last few. */
	private static final float POP = 0.15F;
	/** How long it is between one look for what is plugged in and the next, in nanoseconds. */
	private static final long LOOK = 1_000_000_000L;

	/** Which joystick is listened to, as the library numbers them, or -1 for none; what it calls itself; and how many channels it has. */
	private static int device = -1;
	private static String name = "";
	private static int channels;
	/** What its channels read, as they come, and what the sticks say, as made of that. */
	private static final float[] raw = new float[CHANNELS], stick = new float[STICKS];
	private static long looked, polled;

	/** The stick that the next channel to be moved is to be given to, or -1; and whether how far they all go is being found out. */
	private static int binding = -1;
	private static boolean calibrating;
	/** The least and the most that each channel has read since either of those began. */
	private static final float[] least = new float[CHANNELS], most = new float[CHANNELS];

	/** For how many ticks the skier has been in the air; how far down they were a tick ago, and whether that was bent; how fast they have come up. */
	private static int aloft;
	private static float crouched, rise;
	private static boolean low;

	private SkiRadio() {
	}

	/** Whether there is a radio, and it is listened to. */
	public static boolean on() {
		return SkiConfig.radio && device >= 0;
	}

	/** What the radio calls itself, or nothing if there is none. */
	public static String name() {
		return device < 0 ? "" : name;
	}

	public static int channels() {
		return channels;
	}

	/** What a channel reads, from -1 to 1 if it keeps to what it should. */
	public static float raw(int channel) {
		return channel < channels ? raw[channel] : 0;
	}

	/** What a stick says, from -1 to 1: to the right, forward, to the right and up, if more than none. */
	public static float stick(int which) {
		return device < 0 ? 0 : stick[which];
	}

	/** Where between the ends of its way a channel is that reads {@code value}, from -1 to 1. */
	static float scaled(float value, float low, float high) {
		return high - low < 1.0E-3F ? 0 : Mth.clamp((value - low) / (high - low) * 2 - 1, -1, 1);
	}

	/**
	 * What a stick that comes back to its middle says, being at {@code value}: nothing for as long as it is
	 * within {@code dead} of there, which a stick that is let go may be, and from there on all the way to 1;
	 * and with {@code expo} of that given over to its cube, which is less near the middle and no less at the end.
	 */
	static float centred(float value, float dead, float expo) {
		float far = Math.abs(value);
		if (far <= dead) {
			return 0;
		}
		far = Math.min(1, (far - dead) / (1 - dead));
		return Math.copySign(far * (1 - expo) + far * far * far * expo, value);
	}

	/** How fast a skier turns for where the sticks are, in degrees a tick, to the right if positive. */
	static float turning(boolean flying, boolean tucked, float roll, float yaw, float carve) {
		if (flying) {
			return yaw * SPIN * (tucked ? SPIN_TUCK : 1);
		}
		return Mth.clamp(roll * carve + yaw * PIVOT, -PIVOT, PIVOT);
	}

	/**
	 * Called before each frame is drawn. The sticks are read here and not once a tick, for what turns the
	 * skier to be as quick about it as a mouse is.
	 */
	public static void frame() {
		Minecraft minecraft = Minecraft.getInstance();
		boolean watched = minecraft.screen instanceof SkiRadioScreen;
		if (!SkiConfig.radio && !watched) {
			device = -1;
			return;
		}
		long now = Util.getNanos();
		// No more is made up for than two ticks, whatever held the game up for longer.
		float ticks = Math.min((now - polled) / 5.0E7F, 2);
		polled = now;
		read(now);
		LocalPlayer player = minecraft.player;
		if (!on() || player == null || minecraft.screen != null || minecraft.isPaused() || !SkisItem.wornBy(player) || !SkiState.able(player)) {
			return;
		}
		SkiState state = SkiState.of(player);
		float turn = turning(aloft > GRACE, player.isShiftKeyDown(), state.skiing ? stick[ROLL] : 0, stick[YAW], SkiConfig.radioTurn);
		if (turn != 0) {
			// As a mouse turns them, which is by so many of its own steps.
			player.turn(turn * ticks / 0.15, 0);
		}
	}

	/** Finds the radio, if it is not known where it is, and reads its channels. */
	private static void read(long now) {
		if (device >= 0 && !GLFW.glfwJoystickPresent(device)) {
			device = -1;
		}
		if ((device < 0 || !SkiConfig.radioName.isEmpty() && !name.equals(SkiConfig.radioName)) && now - looked > LOOK) {
			looked = now;
			find(false);
		}
		FloatBuffer axes = device < 0 ? null : GLFW.glfwGetJoystickAxes(device);
		if (axes == null) {
			device = -1;
			channels = 0;
			binding = -1;
			Arrays.fill(stick, 0);
			return;
		}
		channels = Math.min(CHANNELS, axes.remaining());
		for (int i = 0; i < channels; i++) {
			raw[i] = axes.get(axes.position() + i);
			least[i] = Math.min(least[i], raw[i]);
			most[i] = Math.max(most[i], raw[i]);
			if (binding >= 0 && most[i] - least[i] > TRAVEL) {
				// Wherever it was moved to is forward for it, or to the right, or up.
				bind(binding, i, raw[i] - least[i] < most[i] - raw[i]);
				binding = -1;
			}
		}
		for (int i = 0; i < STICKS; i++) {
			int channel = SkiConfig.radioChannel[i];
			float at = channel < channels ? scaled(raw[channel], SkiConfig.radioLow[channel], SkiConfig.radioHigh[channel]) : 0;
			at = SkiConfig.radioBackwards[i] ? -at : at;
			stick[i] = i == HEIGHT ? at : centred(at, SkiConfig.radioDead, SkiConfig.radioExpo);
		}
	}

	/**
	 * Looks for the one that is to be listened to: that of the name that is set, or the one there is already,
	 * or the first that there is.
	 *
	 * @param other whether it is to be another than the one there is, whatever it is called: the next, as they are numbered
	 */
	private static void find(boolean other) {
		int first = -1, next = -1;
		for (int id = GLFW.GLFW_JOYSTICK_1; id <= GLFW.GLFW_JOYSTICK_LAST; id++) {
			if (!GLFW.glfwJoystickPresent(id)) {
				continue;
			}
			if (!other && !SkiConfig.radioName.isEmpty() && SkiConfig.radioName.equals(GLFW.glfwGetJoystickName(id))) {
				take(id);
				return;
			}
			first = first < 0 ? id : first;
			next = next < 0 && id > device ? id : next;
		}
		if (other || device < 0) {
			take(next >= 0 ? next : first);
		}
	}

	private static void take(int id) {
		String called = id < 0 ? null : GLFW.glfwGetJoystickName(id);
		device = id;
		name = called == null ? "" : called;
	}

	/** Listens to the next of what is plugged in, where there is more than one such thing, and from here on to that. */
	static void next() {
		find(true);
		SkiConfig.radioName = name();
	}

	/** Gives a stick the channel that it is on, and the stick that had that one, if any, the one that this had. */
	private static void bind(int which, int channel, boolean backwards) {
		for (int i = 0; i < STICKS; i++) {
			if (i != which && SkiConfig.radioChannel[i] == channel) {
				SkiConfig.radioChannel[i] = SkiConfig.radioChannel[which];
			}
		}
		SkiConfig.radioChannel[which] = channel;
		SkiConfig.radioBackwards[which] = backwards;
	}

	/** From here on what each channel reads is taken note of, as far as it goes either way. */
	private static void note() {
		for (int i = 0; i < CHANNELS; i++) {
			least[i] = most[i] = raw(i);
		}
	}

	/** The stick that is waited for to be moved, to be told by that which channel it is on, or -1. */
	static int binding() {
		return binding;
	}

	/** Waits for a stick to be moved as far as it goes, forward or to the right or up, or with -1 no longer waits for any. */
	static void bind(int which) {
		binding = which;
		calibrating = false;
		note();
	}

	static boolean calibrating() {
		return calibrating;
	}

	/**
	 * Begins to find out how far the sticks go, or is done with it: they are to be taken as far every way as
	 * they go in between. One that was not moved is taken to go as far as it should.
	 */
	static void calibrate(boolean begin) {
		if (calibrating && !begin) {
			SkiConfig.calibrate();
			for (int i = 0; i < channels; i++) {
				if (most[i] - least[i] >= TRAVEL) {
					SkiConfig.radioLow[i] = least[i];
					SkiConfig.radioHigh[i] = most[i];
				}
			}
		}
		calibrating = begin;
		binding = -1;
		note();
	}

	/**
	 * Called each tick for the player of this client, when the keys that move them have been read and
	 * before they are moved: the sticks have their say where the keys have none.
	 *
	 * @param input what the keys had to say, and what is made of it and of the sticks together
	 */
	static void tick(LocalPlayer player, SkiState state, Input input) {
		aloft = state.skiing && state.airborne ? aloft + 1 : 0;
		float crouch = (1 - stick[HEIGHT]) / 2;
		boolean bent = low;
		low = false;
		rise = rise * 0.5F + crouched - crouch;
		crouched = crouch;
		if (!on() || !SkisItem.wornBy(player)) {
			return;
		}
		float roll = stick[ROLL], pitch = stick[PITCH];
		if (!state.skiing) {
			// Skis that are not on anything to slide on are walked in, and the stick that turned them goes sideways.
			input.forwardImpulse = Math.abs(pitch) > Math.abs(input.forwardImpulse) ? pitch : input.forwardImpulse;
			input.leftImpulse = Math.abs(roll) > Math.abs(input.leftImpulse) ? -roll : input.leftImpulse;
			return;
		}
		if (aloft > GRACE) {
			state.weight = state.weight != 0 ? state.weight : pitch;
			state.side = state.side != 0 ? state.side : roll;
		}
		if (input.forwardImpulse == 0 && pitch > PUSH) {
			input.forwardImpulse = 1;
		} else if (input.forwardImpulse == 0 && pitch < 0) {
			input.forwardImpulse = -1;
			state.plough = -pitch;
		}
		low = crouch > (bent ? RISEN : BENT);
		if (low) {
			input.shiftKeyDown = true;
			input.jumping = true;
		} else if (bent) {
			// Up again: with a will, or not.
			state.eased = rise < POP;
		}
	}
}
