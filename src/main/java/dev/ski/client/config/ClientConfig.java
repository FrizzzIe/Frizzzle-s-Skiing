package dev.ski.client.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.StringJoiner;

import dev.ski.core.route.Route;
import dev.ski.core.route.RouteRecommender;
import org.jetbrains.annotations.Nullable;

import dev.ski.Ski;
import dev.ski.client.input.Radio;
import dev.ski.rider.Tricks;
import dev.ski.rider.Wall;
import net.minecraft.util.Mth;

/** What a player has set for themselves, kept in a file between one time that the game is played and the next. */
public final class ClientConfig {
	/** The least and the most that {@link #reach} can be set to. */
	public static final int REACH_LEAST = 64, REACH_MOST = Route.REACH_MOST;
	/** How far around the player a way down may go, in blocks. */
	public static int reach = 1024;
	/** The least and the most that {@link #recommendReach} can be set to, in blocks. */
	public static final int RECOMMEND_REACH_LEAST = RouteRecommender.REACH_LEAST, RECOMMEND_REACH_MOST = RouteRecommender.REACH_MOST;
	/** How far around the player automatic route recommendations search, in blocks. */
	public static int recommendReach = RouteRecommender.REACH;
	/** The least and the most that {@link #gentle} can be set to: the most is as good as no saying. */
	public static final float GENTLE_LEAST = 0.1F, GENTLE_MOST = 16;
	/** How much a way may drop for each block along before that is held against it. */
	public static float gentle = Route.GENTLE;
	public static Route.Mode routeMode = Route.Mode.BALANCED;
	/** Whether a skier has a map of what is around them in the corner of the screen. */
	public static boolean minimap = true;
	/** The most that {@link #snow} can be set to. */
	public static final int SNOW_MOST = 200;
	/** How much snow skis are seen to throw up, in hundredths of what they do if nothing is said: none of it at 0. */
	public static int snow = 100;
	/** The most that {@link #body} can be set to. */
	public static final int BODY_MOST = 200;
	/**
	 * How much a skier's body is seen to do of its own weight, in hundredths of what it does if nothing is said:
	 * to give in a turn and bend at the hips, to take a landing a part at a time, to fold up in a flip. At 0 it
	 * is held as stiff as it used to be. See {@link dev.ski.rider.Body}.
	 */
	public static int body = 100;
	/** The most that {@link #fallLook} can be set to. */
	public static final int FALL_LOOK_MOST = 100;
	/** How much of the way to where a fall through the air is taking a skier their own view is drawn, in hundredths: not at all at 0. */
	public static int fallLook = 30;
	/** Whether the view from a skier's own eyes stays level when they turn over in the air, where it would go over with them. */
	public static boolean level;
	/** Whether ground too steep for skis to stand on as a slope is ridden as a wall, up to straight up and over: experimental, off by default. See {@code Wall}. */
	public static boolean walls = false;
	/** Whether custom ski and snowboard meshes emit per-part motion vectors to Nano XeSS when installed: experimental, off by default. */
	public static boolean xessMotion = false;
	/** Maximum body-axis turn rate including a tuck, in degrees per second. */
	public static final int AIR_RATE_LEAST = 60, AIR_RATE_MOST = 1440;
	public static int airRate = Math.round(Tricks.AIR_RATE);
	/** Whether a radio is listened to, of the kind that model aircraft are flown with, or any other thing with sticks: see {@link Radio}. Opt-in so ordinary gamepads do not take over controls. */
	public static boolean radio = false;
	/** What the one that is listened to calls itself, or nothing for whichever is found first. */
	public static String radioName = "";
	/**
	 * Which of its channels each of the sticks is on, and whether that one runs backwards, in the order of
	 * {@link Radio#ROLL}. Defaults match the user's transmitter: channel 2 is left throttle, channel 3
	 * is right pitch. The array stores zero-based channels for roll, pitch, yaw and throttle.
	 */
	public static final int[] radioChannel = {0, 2, 3, 1};
	public static final boolean[] radioBackwards = new boolean[Radio.STICKS];
	/** Layout 2 separates left throttle from right pitch and moves jumping to pitch. */
	static final int RADIO_LAYOUT = 2;
	/** What each channel reads with its stick as far one way as it goes, and as far the other. */
	public static final float[] radioLow = new float[Radio.CHANNELS], radioHigh = new float[Radio.CHANNELS];
	/** The most that {@link #radioDead} can be set to. */
	public static final float DEAD_MOST = 0.3F;
	/** How far from its middle a stick is taken to be there still, of all the way that it goes. */
	public static float radioDead = 0.05F;
	/** How much less a stick does near its middle than its place there would have it do, from nothing less to as little as can be. */
	public static float radioExpo = 0.3F;
	/** The least and the most that {@link #radioTurn} can be set to. */
	public static final float TURN_LEAST = 2, TURN_MOST = 25;
	/** How fast a skier on the ground turns with the stick for it right over, in degrees a tick. */
	public static float radioTurn = 6;
	/** Whether the sticks go on doing what they do on the ground for a moment after it has dropped away: see {@link Radio}. */
	public static boolean radioGrace = true;
	/** A USB button or a spare switch channel for jump; -1 leaves jumping on the pitch stick. */
	public static int radioJumpButton = -1, radioJumpChannel = -1;
	public static float radioJumpRest = -1, radioJumpActive = 1;

	static {
		calibrate();
	}

	@Nullable
	private static Path file;

	private ClientConfig() {
	}

	/** Forgets how far the sticks were found to go, and takes them to go as far as they are meant to. */
	public static void calibrate() {
		Arrays.fill(radioLow, -1);
		Arrays.fill(radioHigh, 1);
	}

	/** To be called once, when the client starts, with the folder that such files are kept in. */
	public static void load(Path folder) {
		file = folder.resolve(Ski.MOD_ID + ".properties");
		if (!Files.isRegularFile(file)) {
			return;
		}
		Properties kept = new Properties();
		try (Reader reader = Files.newBufferedReader(file)) {
			kept.load(reader);
			reach = Mth.clamp(Integer.parseInt(kept.getProperty("route_reach", String.valueOf(reach)).trim()), REACH_LEAST, REACH_MOST);
			recommendReach = Mth.clamp(Integer.parseInt(kept.getProperty("recommend_reach", String.valueOf(recommendReach)).trim()), RECOMMEND_REACH_LEAST, RECOMMEND_REACH_MOST);
			gentle = Mth.clamp(Float.parseFloat(kept.getProperty("route_gentle", String.valueOf(gentle)).trim()), GENTLE_LEAST, GENTLE_MOST);
			routeMode = Route.Mode.parse(kept.getProperty("route_mode", "balanced"));
			minimap = Boolean.parseBoolean(kept.getProperty("minimap", String.valueOf(minimap)).trim());
			snow = Mth.clamp(Integer.parseInt(kept.getProperty("snow", String.valueOf(snow)).trim()), 0, SNOW_MOST);
			body = Mth.clamp(Integer.parseInt(kept.getProperty("body_motion", String.valueOf(body)).trim()), 0, BODY_MOST);
			level = Boolean.parseBoolean(kept.getProperty("view_level", String.valueOf(level)).trim());
			walls = Boolean.parseBoolean(kept.getProperty("wall_ride", String.valueOf(walls)).trim());
			xessMotion = Boolean.parseBoolean(kept.getProperty("xess_motion", String.valueOf(xessMotion)).trim());
			fallLook = Mth.clamp(Integer.parseInt(kept.getProperty("view_fall", String.valueOf(fallLook)).trim()), 0, FALL_LOOK_MOST);
			airRate = Mth.clamp(Integer.parseInt(kept.getProperty("air_rate", String.valueOf(airRate)).trim()), AIR_RATE_LEAST, AIR_RATE_MOST);
			radio = Boolean.parseBoolean(kept.getProperty("radio", String.valueOf(radio)).trim());
			radioName = kept.getProperty("radio_name", radioName).trim();
			radioDead = Mth.clamp(Float.parseFloat(kept.getProperty("radio_dead", String.valueOf(radioDead)).trim()), 0, DEAD_MOST);
			radioExpo = Mth.clamp(Float.parseFloat(kept.getProperty("radio_expo", String.valueOf(radioExpo)).trim()), 0, 1);
			radioTurn = Mth.clamp(Float.parseFloat(kept.getProperty("radio_turn", String.valueOf(radioTurn)).trim()), TURN_LEAST, TURN_MOST);
			radioGrace = Boolean.parseBoolean(kept.getProperty("radio_grace", String.valueOf(radioGrace)).trim());
			String[] channels = several(kept, "radio_channels", Radio.STICKS), backwards = several(kept, "radio_backwards", Radio.STICKS);
			for (int i = 0; i < Radio.STICKS; i++) {
				radioChannel[i] = channels == null ? radioChannel[i] : Mth.clamp(Integer.parseInt(channels[i]), 0, Radio.CHANNELS - 1);
				radioBackwards[i] = backwards == null ? radioBackwards[i] : Boolean.parseBoolean(backwards[i]);
			}
			radioJumpButton = Mth.clamp(Integer.parseInt(kept.getProperty("radio_jump_button", "-1").trim()), -1, Radio.BUTTONS - 1);
			radioJumpChannel = Mth.clamp(Integer.parseInt(kept.getProperty("radio_jump_channel", "-1").trim()), -1, Radio.CHANNELS - 1);
			radioJumpRest = Float.parseFloat(kept.getProperty("radio_jump_rest", "-1").trim());
			radioJumpActive = Float.parseFloat(kept.getProperty("radio_jump_active", "1").trim());
			if (radioJumpButton >= 0 || !Float.isFinite(radioJumpRest) || !Float.isFinite(radioJumpActive)
					|| Math.abs(radioJumpActive - radioJumpRest) < Radio.TRAVEL || !Radio.spare(radioJumpChannel, radioChannel)) {
				radioJumpChannel = -1;
			}
			// The old defaults had this transmitter's two vertical sticks exchanged. Keep reversals with their channels.
			boolean migrated = Integer.parseInt(kept.getProperty("radio_layout", "1").trim()) < RADIO_LAYOUT
					&& channels != null && radioChannel[Radio.PITCH] == 1 && radioChannel[Radio.THROTTLE] == 2;
			if (migrated) {
				radioChannel[Radio.PITCH] = 2;
				radioChannel[Radio.THROTTLE] = 1;
				boolean pitchBackwards = radioBackwards[Radio.PITCH];
				radioBackwards[Radio.PITCH] = radioBackwards[Radio.THROTTLE];
				radioBackwards[Radio.THROTTLE] = pitchBackwards;
			}
			String[] low = several(kept, "radio_low", Radio.CHANNELS), high = several(kept, "radio_high", Radio.CHANNELS);
			for (int i = 0; low != null && high != null && i < Radio.CHANNELS; i++) {
				float from = Float.parseFloat(low[i]), to = Float.parseFloat(high[i]);
				// A stick that is not known to go anywhere is not to be made anything of.
				if (to - from >= Radio.TRAVEL) {
					radioLow[i] = from;
					radioHigh[i] = to;
				}
			}
			if (migrated) save();
		} catch (IOException | IllegalArgumentException e) {
			Ski.LOGGER.warn("Nothing is to be made of {}, and it is done without", file, e);
		}
	}

	/** What was kept under a name as so many things with commas between them, or null if it was not, or was not so many. */
	@Nullable
	private static String[] several(Properties kept, String name, int many) {
		String[] found = kept.getProperty(name, "").split(",");
		if (found.length != many) {
			return null;
		}
		for (int i = 0; i < many; i++) {
			found[i] = found[i].trim();
		}
		return found;
	}

	/** Keeps what is set now. */
	public static void save() {
		if (file == null) {
			return;
		}
		Properties kept = new Properties();
		kept.setProperty("route_reach", String.valueOf(reach));
		kept.setProperty("recommend_reach", String.valueOf(recommendReach));
		kept.setProperty("route_gentle", String.valueOf(gentle));
		kept.setProperty("route_mode", routeMode.key());
		kept.setProperty("minimap", String.valueOf(minimap));
		kept.setProperty("snow", String.valueOf(snow));
		kept.setProperty("body_motion", String.valueOf(body));
		kept.setProperty("view_level", String.valueOf(level));
		kept.setProperty("wall_ride", String.valueOf(walls));
		kept.setProperty("xess_motion", String.valueOf(xessMotion));
		kept.setProperty("view_fall", String.valueOf(fallLook));
		kept.setProperty("air_rate", String.valueOf(airRate));
		kept.setProperty("radio", String.valueOf(radio));
		kept.setProperty("radio_name", radioName);
		kept.setProperty("radio_dead", String.valueOf(radioDead));
		kept.setProperty("radio_expo", String.valueOf(radioExpo));
		kept.setProperty("radio_turn", String.valueOf(radioTurn));
		kept.setProperty("radio_grace", String.valueOf(radioGrace));
		kept.setProperty("radio_jump_button", String.valueOf(radioJumpButton));
		kept.setProperty("radio_jump_channel", String.valueOf(radioJumpChannel));
		kept.setProperty("radio_jump_rest", String.valueOf(radioJumpRest));
		kept.setProperty("radio_jump_active", String.valueOf(radioJumpActive));
		kept.setProperty("radio_layout", String.valueOf(RADIO_LAYOUT));
		StringJoiner channels = new StringJoiner(","), backwards = new StringJoiner(","), low = new StringJoiner(","), high = new StringJoiner(",");
		for (int i = 0; i < Radio.STICKS; i++) {
			channels.add(String.valueOf(radioChannel[i]));
			backwards.add(String.valueOf(radioBackwards[i]));
		}
		for (int i = 0; i < Radio.CHANNELS; i++) {
			low.add(String.valueOf(radioLow[i]));
			high.add(String.valueOf(radioHigh[i]));
		}
		kept.setProperty("radio_channels", channels.toString());
		kept.setProperty("radio_backwards", backwards.toString());
		kept.setProperty("radio_low", low.toString());
		kept.setProperty("radio_high", high.toString());
		try (Writer writer = Files.newBufferedWriter(file)) {
			kept.store(writer, "Frizzzle's Skiing: route_reach is how far a way down may go, in blocks, from " + REACH_LEAST + " to " + REACH_MOST
					+ "; route_gentle is how much a way may drop for each block along before a gentler one is liked better, from " + GENTLE_LEAST + " to " + GENTLE_MOST
					+ "; minimap is whether there is a map in the corner of the screen; snow is how much of it skis throw up, in hundredths, from 0 to " + SNOW_MOST
					+ "; body_motion is how much the body gives, bends and folds of its own weight, in hundredths, from 0 to " + BODY_MOST
					+ "; view_level is whether the view stays level when the skier turns over in the air; wall_ride is whether steep walls can be ridden (experimental, off by default); xess_motion is whether custom gear motion vectors are sent to Nano XeSS (experimental, off by default); radio is whether a radio or a joystick is listened to (off by default), and the rest"
					+ " of what begins so is best set in the game, where it can be seen what the sticks do");
		} catch (IOException e) {
			Ski.LOGGER.warn("{} could not be written", file, e);
		}
	}
}
