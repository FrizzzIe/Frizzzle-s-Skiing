package dev.ski.client.input;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Arrays;

import org.lwjgl.glfw.GLFW;

import dev.ski.client.config.ClientConfig;
import dev.ski.rider.GearItem;
import dev.ski.rider.RiderState;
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
 * {@link #THROTTLE} pushed forward has them push with their poles, and pulled back, brake as hard as it is pulled.
	 * Pulling {@link #PITCH} back on the ground charges a jump, made on letting it return to its middle,
	 * unless a radio button or spare switch has been bound to hold and release the jump instead. Then pitch
	 * has the skier look up and down on the ground; and for as long as the jump is held, the right stick does
	 * nothing, and can be put where it is wanted for the flight, which it has a say in from the moment of the jump:
	 * the skier is wound up against it while it is held, and leaves the ground turning already.
 * In the air, pitch turns them over forwards or backwards and roll sideways, as fast as the stick is far from
 * its middle, and yaw turns them round. A high throttle automatically tucks the skier, in which all of
 * that turning goes faster. Throttle never commands a jump or a flip.
 *
 * <p>The game is asked for what the sticks say, through the library that it has for its window, and has no
 * part in it otherwise.
 */
public final class Radio {
	/** The sticks, in the order that what is set for them is kept in. */
	public static final int ROLL = 0, PITCH = 1, YAW = 2, THROTTLE = 3, STICKS = 4;
	/** How many channels of a radio are looked at: those that it has sticks and knobs on, the rest being switches. */
	public static final int CHANNELS = 8;
	public static final int BUTTONS = 32;
	/** How far a channel has to be seen to go, of the 2 that it should, to be taken for one that a stick moves. */
	public static final float TRAVEL = 0.6F;

	/** How fast the yaw stick throws the skis round on the ground, in degrees a tick. */
	private static final float PIVOT = 10;
	/** How fast the pitch stick has the skier look up and down where it has nothing else to do, in degrees a tick. */
	private static final float NOD = 5;
	/**
	 * For this many ticks after the ground has dropped away the sticks go on doing what they do on it. Skis
	 * are off the ground for a moment at every bump, and a skier who was turning, or pushing, is not to be
	 * turned over for it. It can be set not to be so: see {@link ClientConfig#radioGrace}.
	 */
	private static final int GRACE = 4;
	/** Deflection to start a tuck or charge a jump, and to release it, with hysteresis around the threshold. */
	private static final float BENT = 0.6F, RISEN = 0.4F;
	/** How long it is between one look for what is plugged in and the next, in nanoseconds. */
	private static final long LOOK = 1_000_000_000L;

	/** Which joystick is listened to, as the library numbers them, or -1 for none; what it calls itself; and how many channels it has. */
	private static int device = -1;
	private static String name = "";
	private static int channels, buttons;
	/** What its channels read, as they come, and what the sticks say, as made of that. */
	private static final float[] raw = new float[CHANNELS], stick = new float[STICKS];
	private static final boolean[] pressed = new boolean[BUTTONS];
	private static boolean jumpDown;
	private static final JumpCapture jumpCapture = new JumpCapture();
	private static long looked, polled;

	/** The stick that the next channel to be moved is to be given to, or -1; and whether how far they all go is being found out. */
	private static int binding = -1;
	private static boolean calibrating;
	/** The least and the most that each channel has read since either of those began. */
	private static final float[] least = new float[CHANNELS], most = new float[CHANNELS];

	private static final Controls controls = new Controls();

	private Radio() {
	}

	/** Whether there is a radio, and it is listened to. */
	public static boolean on() {
		return ClientConfig.radio && device >= 0;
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

	/** Ground input goes through ordinary yaw. In flight all three sticks go through the body's attitude. */
	static float turning(boolean flying, float roll, float yaw, float carve) {
		float limit = Math.max(PIVOT, carve);
		return flying ? 0 : Mth.clamp(roll * carve + yaw * PIVOT, -limit, limit);
	}

	/**
	 * How far down the eyes go in a tick for the pitch stick, forward being down as it is the way over in the air:
	 * not at all where the stick is {@code taken} for something else, which is to turn the skier over, or to
	 * charge a jump, or to be set for one that is held.
	 */
	static float nodding(boolean taken, float pitch) {
		return taken ? 0 : pitch * NOD;
	}

	/** A switch must not reuse one of the four movement channels, especially throttle. */
	public static boolean spare(int channel, int[] sticks) {
		if (channel < 0 || channel >= CHANNELS) return false;
		for (int stick : sticks) if (stick == channel) return false;
		return true;
	}

	public static boolean switchDown(float value, float rest, float active, boolean held) {
		if (!Float.isFinite(value) || !Float.isFinite(rest) || !Float.isFinite(active) || Math.abs(active - rest) < TRAVEL) return false;
		return (value - rest) / (active - rest) > (held ? RISEN : BENT);
	}

	/** Learns both genuine USB buttons and transmitter switches exported as spare analog channels. */
	static final class JumpCapture {
		private final float[] origin = new float[CHANNELS];
		private final boolean[] released = new boolean[BUTTONS];
		boolean waiting;
		int button, channel;
		float rest, active;

		void begin(float[] axes, boolean[] keys) {
			System.arraycopy(axes, 0, origin, 0, CHANNELS);
			for (int i = 0; i < BUTTONS; i++) released[i] = !keys[i];
			waiting = true;
		}

		boolean poll(float[] axes, int count, boolean[] keys, int keyCount, int[] sticks) {
			if (!waiting) return false;
			for (int i = 0; i < keyCount; i++) {
				if (!keys[i]) released[i] = true;
				if (keys[i] && released[i]) {
					button = i;
					channel = -1;
					waiting = false;
					return true;
				}
			}
			for (int i = 0; i < count; i++) {
				if (spare(i, sticks) && Math.abs(axes[i] - origin[i]) > TRAVEL) {
					button = -1;
					channel = i;
					rest = origin[i];
					active = axes[i];
					waiting = false;
					return true;
				}
			}
			return false;
		}
	}

	/** Routes flight controls separately from throttle; a shared throttle channel cannot command a flip. */
	static void flight(RiderState state, float[] sticks, int[] channels) {
		float pitch = channels[PITCH] == channels[THROTTLE] ? 0 : sticks[PITCH];
		state.weight = state.weight != 0 ? state.weight : pitch;
		state.side = state.side != 0 ? state.side : sticks[ROLL];
		state.yaw = sticks[YAW];
	}

	/** What the sticks are set to for a jump that is held, or let go in this tick, is what the skier means to turn over into off it, where no key says so. */
	static void ready(RiderState state, float[] sticks, int[] channels) {
		float pitch = channels[PITCH] == channels[THROTTLE] ? 0 : sticks[PITCH];
		state.readyWeight = state.readyWeight != 0 ? state.readyWeight : pitch;
		state.readySide = state.readySide != 0 ? state.readySide : sticks[ROLL];
		state.readyYaw = sticks[YAW];
	}

	/** Tick input without polling hardware, so ground actions and flight controls share the same routing. */
	static final class Controls {
		int aloft;
		/** Whether {@link #GRACE} is given: not to a skier who let go of what they jump by, who meant to leave the ground. */
		boolean graced = true;
		/** Whether the sticks turn the skier over, where they would do what they do on the ground. */
		boolean flying;
		/** Whether a jump is held by what is bound to it, for which the right stick is left alone, to be set for what comes of it. */
		boolean held;
		private boolean charging, tucked, pressed, leapt;

		void reset() {
			aloft = 0;
			charging = tucked = pressed = leapt = flying = held = false;
		}

		void apply(RiderState state, Input input, float[] sticks, int[] channels) {
			apply(state, input, sticks, channels, false, false);
		}

		void apply(RiderState state, Input input, float[] sticks, int[] channels, boolean jumpBound, boolean jumpHeld) {
			state.radioControlled = true;
			if (jumpBound && jumpHeld) input.jumping = true;
			aloft = state.airborne ? aloft + 1 : 0;
			// Let go on the ground, the jump is made in this tick, and the sticks are wanted for it at once.
			boolean let = jumpBound && pressed && !jumpHeld;
			pressed = jumpBound && jumpHeld;
			leapt = state.airborne ? leapt || let : let;
			flying = leapt || state.airborne && aloft > (graced ? GRACE : 0);
			held = pressed && !flying;
			float throttle = sticks[THROTTLE];
			float pitch = channels[PITCH] == channels[THROTTLE] ? 0 : sticks[PITCH];
			if (flying) flight(state, sticks, channels);
			if (held || let) ready(state, sticks, channels);
			if (state.airborne) {
				charging = false;
			} else {
				if (input.forwardImpulse == 0) {
					input.forwardImpulse = throttle;
					if (throttle < 0) state.plough = -throttle;
				}
				charging = !jumpBound && -pitch > (charging ? RISEN : BENT);
				if (charging) input.jumping = true;
			}
			tucked = throttle > (tucked ? RISEN : BENT);
			if (tucked) input.shiftKeyDown = true;
		}
	}

	/**
	 * Reads sticks before each frame. Ground turning is immediate; body-axis flight input is integrated
	 * together in the physics tick, so it does not depend on the frame rate.
	 */
	public static void frame() {
		Minecraft minecraft = Minecraft.getInstance();
		boolean watched = minecraft.screen instanceof RadioScreen;
		if (!ClientConfig.radio && !watched) {
			device = -1;
			return;
		}
		long now = Util.getNanos();
		// No more is made up for than two ticks, whatever held the game up for longer.
		float ticks = Math.min((now - polled) / 5.0E7F, 2);
		polled = now;
		read(now);
		LocalPlayer player = minecraft.player;
		if (!on() || player == null || minecraft.screen != null || minecraft.isPaused() || !GearItem.wornBy(player) || !RiderState.able(player)) {
			return;
		}
		RiderState state = RiderState.of(player);
		float turn = turning(controls.flying, state.skiing && !controls.held ? stick[ROLL] : 0, stick[YAW], ClientConfig.radioTurn);
		float nod = nodding(controls.flying || controls.held || state.skiing && !jumpBound(),
				ClientConfig.radioChannel[PITCH] == ClientConfig.radioChannel[THROTTLE] ? 0 : stick[PITCH]);
		if (turn != 0 || nod != 0) {
			// As a mouse turns them, which is by so many of its own steps.
			player.turn(turn * ticks / 0.15, nod * ticks / 0.15);
		}
	}

	/** Finds the radio, if it is not known where it is, and reads its channels. */
	private static void read(long now) {
		if (device >= 0 && !GLFW.glfwJoystickPresent(device)) {
			device = -1;
		}
		if ((device < 0 || !ClientConfig.radioName.isEmpty() && !name.equals(ClientConfig.radioName)) && now - looked > LOOK) {
			looked = now;
			find(false);
		}
		FloatBuffer axes = device < 0 ? null : GLFW.glfwGetJoystickAxes(device);
		ByteBuffer keys = device < 0 ? null : GLFW.glfwGetJoystickButtons(device);
		if (axes == null && keys == null) {
			device = -1;
			channels = buttons = 0;
			binding = -1;
			jumpCapture.waiting = jumpDown = false;
			Arrays.fill(pressed, false);
			Arrays.fill(stick, 0);
			return;
		}
		channels = axes == null ? 0 : Math.min(CHANNELS, axes.remaining());
		buttons = keys == null ? 0 : Math.min(BUTTONS, keys.remaining());
		for (int i = 0; i < BUTTONS; i++) pressed[i] = i < buttons && keys.get(keys.position() + i) == GLFW.GLFW_PRESS;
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
		if (jumpCapture.poll(raw, channels, pressed, buttons, ClientConfig.radioChannel)) {
			ClientConfig.radioJumpButton = jumpCapture.button;
			ClientConfig.radioJumpChannel = jumpCapture.channel;
			ClientConfig.radioJumpRest = jumpCapture.rest;
			ClientConfig.radioJumpActive = jumpCapture.active;
			jumpDown = false;
		}
		int jumpButton = ClientConfig.radioJumpButton, jumpChannel = ClientConfig.radioJumpChannel;
		jumpDown = jumpButton >= 0 && jumpButton < buttons ? pressed[jumpButton]
				: jumpChannel < channels && spare(jumpChannel, ClientConfig.radioChannel)
						&& switchDown(raw[jumpChannel], ClientConfig.radioJumpRest, ClientConfig.radioJumpActive, jumpDown);
		for (int i = 0; i < STICKS; i++) {
			int channel = ClientConfig.radioChannel[i];
			float at = channel < channels ? scaled(raw[channel], ClientConfig.radioLow[channel], ClientConfig.radioHigh[channel]) : 0;
			at = ClientConfig.radioBackwards[i] ? -at : at;
			stick[i] = centred(at, ClientConfig.radioDead, i == THROTTLE ? 0 : ClientConfig.radioExpo);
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
			if (!other && !ClientConfig.radioName.isEmpty() && ClientConfig.radioName.equals(GLFW.glfwGetJoystickName(id))) {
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
		if (device != id) {
			controls.reset();
			jumpDown = jumpCapture.waiting = false;
			binding = -1;
		}
		String called = id < 0 ? null : GLFW.glfwGetJoystickName(id);
		device = id;
		name = called == null ? "" : called;
	}

	/** Listens to the next of what is plugged in, where there is more than one such thing, and from here on to that. */
	static void next() {
		find(true);
		ClientConfig.radioName = name();
	}

	/** Gives a stick the channel that it is on, and the stick that had that one, if any, the one that this had. */
	private static void bind(int which, int channel, boolean backwards) {
		if (ClientConfig.radioJumpChannel == channel) clearJump();
		for (int i = 0; i < STICKS; i++) {
			if (i != which && ClientConfig.radioChannel[i] == channel) {
				ClientConfig.radioChannel[i] = ClientConfig.radioChannel[which];
			}
		}
		ClientConfig.radioChannel[which] = channel;
		ClientConfig.radioBackwards[which] = backwards;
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
		jumpCapture.waiting = false;
		binding = which;
		calibrating = false;
		note();
	}

	static boolean calibrating() {
		return calibrating;
	}

	static boolean jumpBound() {
		return ClientConfig.radioJumpButton >= 0 || ClientConfig.radioJumpChannel >= 0;
	}

	static boolean bindingJump() { return jumpCapture.waiting; }

	static void bindJump() {
		binding = -1;
		calibrating = false;
		if (jumpCapture.waiting) jumpCapture.waiting = false;
		else jumpCapture.begin(raw, pressed);
	}

	static void clearJump() {
		ClientConfig.radioJumpButton = ClientConfig.radioJumpChannel = -1;
		jumpDown = jumpCapture.waiting = false;
	}

	/**
	 * Begins to find out how far the sticks go, or is done with it: they are to be taken as far every way as
	 * they go in between. One that was not moved is taken to go as far as it should.
	 */
	static void calibrate(boolean begin) {
		jumpCapture.waiting = false;
		if (calibrating && !begin) {
			ClientConfig.calibrate();
			for (int i = 0; i < channels; i++) {
				if (most[i] - least[i] >= TRAVEL) {
					ClientConfig.radioLow[i] = least[i];
					ClientConfig.radioHigh[i] = most[i];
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
	public static void tick(LocalPlayer player, RiderState state, Input input) {
		Minecraft minecraft = Minecraft.getInstance();
		if (!on() || !GearItem.wornBy(player) || minecraft.screen != null || minecraft.isPaused()) {
			controls.reset();
			return;
		}
		float roll = stick[ROLL], throttle = stick[THROTTLE];
		if (!state.skiing) {
			controls.reset();
			if (jumpBound() && jumpDown) input.jumping = true;
			// Skis that are not on anything to slide on are walked in, and the stick that turned them goes sideways.
			input.forwardImpulse = Math.abs(throttle) > Math.abs(input.forwardImpulse) ? throttle : input.forwardImpulse;
			input.leftImpulse = Math.abs(roll) > Math.abs(input.leftImpulse) ? -roll : input.leftImpulse;
			return;
		}
		controls.graced = ClientConfig.radioGrace;
		controls.apply(state, input, stick, ClientConfig.radioChannel, jumpBound(), jumpDown);
	}
}
