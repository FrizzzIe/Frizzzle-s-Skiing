package dev.ski.probe;

import java.util.ServiceLoader;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;

import net.minecraft.server.MinecraftServer;

/**
 * Where the development aids in common/src/dev are let in. They are in every run started from Gradle and in
 * no jar, so a player's game finds none and does nothing at each of these.
 */
public interface Probes {
	Probes NONE = new Probes() {
	};

	default void serverStarted(MinecraftServer server) {
	}

	default void serverTick(MinecraftServer server) {
	}

	/** A data run, which has the classes of the client and no window. */
	default void dataRun() {
	}

	/** The guess of a country's ground has been made, and is about to be drawn over what was seen of it. */
	default void guessed(Ground seen, Guess guess) {
	}

	static Probes get() {
		return Found.PROBES;
	}

	/** The one of the kind that the dev source set has, or none. */
	static <T> T find(Class<T> kind, T none) {
		return ServiceLoader.load(kind, kind.getClassLoader()).findFirst().orElse(none);
	}

	final class Found {
		private static final Probes PROBES = find(Probes.class, NONE);

		private Found() {
		}
	}
}
