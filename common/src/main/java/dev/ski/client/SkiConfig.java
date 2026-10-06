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
		try (Writer writer = Files.newBufferedWriter(file)) {
			kept.store(writer, "Ski: route_reach is how far a way down may go, in blocks, from " + REACH_LEAST + " to " + REACH_MOST);
		} catch (IOException e) {
			Ski.LOGGER.warn("{} could not be written", file, e);
		}
	}
}
