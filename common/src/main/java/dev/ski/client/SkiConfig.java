package dev.ski.client;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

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

	@Nullable
	private static Path file;

	private SkiConfig() {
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
		} catch (IOException | IllegalArgumentException e) {
			Ski.LOGGER.warn("Nothing is to be made of {}, and it is done without", file, e);
		}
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
		try (Writer writer = Files.newBufferedWriter(file)) {
			kept.store(writer, "Ski: route_reach is how far a way down may go, in blocks, from " + REACH_LEAST + " to " + REACH_MOST
					+ "; route_gentle is how much a way may drop for each block along before a gentler one is liked better, from " + GENTLE_LEAST + " to " + GENTLE_MOST
					+ "; minimap is whether there is a map in the corner of the screen; snow is how much of it skis throw up, in hundredths, from 0 to " + SNOW_MOST);
		} catch (IOException e) {
			Ski.LOGGER.warn("{} could not be written", file, e);
		}
	}
}
