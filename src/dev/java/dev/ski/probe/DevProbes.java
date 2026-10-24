package dev.ski.probe;

import dev.ski.core.route.Ground;
import dev.ski.core.route.Guess;

import net.minecraft.server.MinecraftServer;

/** Each probe, run only when the system property for it is set: see the runs in build.fabric.gradle and build.neoforge.gradle. */
public final class DevProbes implements Probes {
	@Override
	public void serverStarted(MinecraftServer server) {
		RideProbe.onServerStarted(server);
		WorkshopProbe.start(server);
	}

	@Override
	public void serverTick(MinecraftServer server) {
		WorkshopProbe.tick(server);
	}

	@Override
	public void dataRun() {
		// The place to try the mixins for the client.
		RideProbe.audit();
	}

	@Override
	public void guessed(Ground seen, Guess guess) {
		if (Boolean.getBoolean("ski.map.benchmark")) MapBenchmark.compare(seen, guess);
	}
}
