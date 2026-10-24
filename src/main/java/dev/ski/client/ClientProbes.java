package dev.ski.client;

import dev.ski.probe.Probes;
import net.minecraft.client.Minecraft;

/** The client's side of {@link Probes}. */
public interface ClientProbes {
	ClientProbes NONE = new ClientProbes() {
	};

	default void tick(Minecraft mc) {
	}

	static ClientProbes get() {
		return Found.PROBES;
	}

	final class Found {
		private static final ClientProbes PROBES = Probes.find(ClientProbes.class, NONE);

		private Found() {
		}
	}
}
