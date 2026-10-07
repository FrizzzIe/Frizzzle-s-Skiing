package dev.ski.client;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.StringJoiner;

import org.jetbrains.annotations.Nullable;

import dev.ski.Ski;
import dev.ski.SkiRoute;
import net.minecraft.util.Mth;

/** What a player has set for themselves, kept in a file between one time that the game is played and the next. */
public final class SkiConfig {
	/** The least and the most that {@link #reach} can be set to. */
	public static final int REACH_LEAST = 64, REACH_MOST = SkiRoute.REACH_MOST;
	/** How far around the player a way down may go, in blocks. */
	public static int reach = 1024;
	/** The least and the most that {@link #gentle} can be set to: the most is as good as no saying. */
	public static final float GENTLE_LEAST = 0.1F, GENTLE_MOST = 16;
	/** How much a way may drop for each block along before that is held against it. */
	public static float gentle = SkiRoute.GENTLE;
	/** Whether a skier has a map of what is around them in the corner of the screen. */
	public static boolean minimap = true;
	/** The most that {@link #snow} can be set to. */
	public static final int SNOW_MOST = 200;
	/** How much snow skis are seen to throw up, in hundredths of what they do if nothing is said: none of it at 0. */
	public static int snow = 100;
	/** Whether the view from a skier's own eyes stays level when they turn over in the air, where it would go over with them. */
	public static boolean level;
	/** Whether a radio is listened to, of the kind that model aircraft are flown with, or any other thing with sticks: see {@link SkiRadio}. */
	public static boolean radio = true;
	/** What the one that is listened to calls itself, or nothing for whichever is found first. */
	public static String radioName = "";
	/**
	 * Which of its channels each of the sticks is on, and whether that one runs backwards, in the order of
	 * {@link SkiRadio#ROLL}. Unless told otherwise they are where a radio puts them that has not been told
	 * otherwise either: aileron, elevator, throttle, rudder.
	 */
	public static final int[] radioChannel = {0, 1, 3, 2};
	public static final boolean[] radioBackwards = new boolean[SkiRadio.STICKS];
	/** What each channel reads with its stick as far one way as it goes, and as far the other. */
	public static final float[] radioLow = new float[SkiRadio.CHANNELS], radioHigh = new float[SkiRadio.CHANNELS];
	/** The most that {@link #radioDead} can be set to. */
	public static final float DEAD_MOST = 0.3F;
	/** How far from its middle a stick is taken to be there still, of all the way that it goes. */
	public static float radioDead = 0.05F;
	/** How much less a stick does near its middle than its place there would have it do, from nothing less to as little as can be. */
	public static float radioExpo = 0.3F;
	/** The least and the most that {@link #radioTurn} can be set to. */
	public static final float TURN_LEAST = 2, TURN_MOST = 10;
	/** How fast a skier on the ground turns with the stick for it right over, in degrees a tick. */
	public static float radioTurn = 6;

	static {
		calibrate();
	}

	@Nullable
	private static Path file;

	private SkiConfig() {
	}

	/** Forgets how far the sticks were found to go, and takes them to go as far as they are meant to. */
	static void calibrate() {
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
			gentle = Mth.clamp(Float.parseFloat(kept.getProperty("route_gentle", String.valueOf(gentle)).trim()), GENTLE_LEAST, GENTLE_MOST);
			minimap = Boolean.parseBoolean(kept.getProperty("minimap", String.valueOf(minimap)).trim());
			snow = Mth.clamp(Integer.parseInt(kept.getProperty("snow", String.valueOf(snow)).trim()), 0, SNOW_MOST);
			level = Boolean.parseBoolean(kept.getProperty("view_level", String.valueOf(level)).trim());
			radio = Boolean.parseBoolean(kept.getProperty("radio", String.valueOf(radio)).trim());
			radioName = kept.getProperty("radio_name", radioName).trim();
			radioDead = Mth.clamp(Float.parseFloat(kept.getProperty("radio_dead", String.valueOf(radioDead)).trim()), 0, DEAD_MOST);
			radioExpo = Mth.clamp(Float.parseFloat(kept.getProperty("radio_expo", String.valueOf(radioExpo)).trim()), 0, 1);
			radioTurn = Mth.clamp(Float.parseFloat(kept.getProperty("radio_turn", String.valueOf(radioTurn)).trim()), TURN_LEAST, TURN_MOST);
			String[] channels = several(kept, "radio_channels", SkiRadio.STICKS), backwards = several(kept, "radio_backwards", SkiRadio.STICKS);
			for (int i = 0; i < SkiRadio.STICKS; i++) {
				radioChannel[i] = channels == null ? radioChannel[i] : Mth.clamp(Integer.parseInt(channels[i]), 0, SkiRadio.CHANNELS - 1);
				radioBackwards[i] = backwards == null ? radioBackwards[i] : Boolean.parseBoolean(backwards[i]);
			}
			String[] low = several(kept, "radio_low", SkiRadio.CHANNELS), high = several(kept, "radio_high", SkiRadio.CHANNELS);
			for (int i = 0; low != null && high != null && i < SkiRadio.CHANNELS; i++) {
				float from = Float.parseFloat(low[i]), to = Float.parseFloat(high[i]);
				// A stick that is not known to go anywhere is not to be made anything of.
				if (to - from >= SkiRadio.TRAVEL) {
					radioLow[i] = from;
					radioHigh[i] = to;
				}
			}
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
		kept.setProperty("route_gentle", String.valueOf(gentle));
		kept.setProperty("minimap", String.valueOf(minimap));
		kept.setProperty("snow", String.valueOf(snow));
		kept.setProperty("view_level", String.valueOf(level));
		kept.setProperty("radio", String.valueOf(radio));
		kept.setProperty("radio_name", radioName);
		kept.setProperty("radio_dead", String.valueOf(radioDead));
		kept.setProperty("radio_expo", String.valueOf(radioExpo));
		kept.setProperty("radio_turn", String.valueOf(radioTurn));
		StringJoiner channels = new StringJoiner(","), backwards = new StringJoiner(","), low = new StringJoiner(","), high = new StringJoiner(",");
		for (int i = 0; i < SkiRadio.STICKS; i++) {
			channels.add(String.valueOf(radioChannel[i]));
			backwards.add(String.valueOf(radioBackwards[i]));
		}
		for (int i = 0; i < SkiRadio.CHANNELS; i++) {
			low.add(String.valueOf(radioLow[i]));
			high.add(String.valueOf(radioHigh[i]));
		}
		kept.setProperty("radio_channels", channels.toString());
		kept.setProperty("radio_backwards", backwards.toString());
		kept.setProperty("radio_low", low.toString());
		kept.setProperty("radio_high", high.toString());
		try (Writer writer = Files.newBufferedWriter(file)) {
			kept.store(writer, "Ski: route_reach is how far a way down may go, in blocks, from " + REACH_LEAST + " to " + REACH_MOST
					+ "; route_gentle is how much a way may drop for each block along before a gentler one is liked better, from " + GENTLE_LEAST + " to " + GENTLE_MOST
					+ "; minimap is whether there is a map in the corner of the screen; snow is how much of it skis throw up, in hundredths, from 0 to " + SNOW_MOST
					+ "; view_level is whether the view stays level when the skier turns over in the air; radio is whether a radio or a joystick is listened to, and the rest"
					+ " of what begins so is best set in the game, where it can be seen what the sticks do");
		} catch (IOException e) {
			Ski.LOGGER.warn("{} could not be written", file, e);
		}
	}
}
