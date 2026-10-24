package dev.ski.platform;

import dev.ski.network.ModNetwork;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** What the client asks of its loader. Only the client installs one, and only client code may ask for it. */
public interface ClientPlatform {
	/** Whether there is a server, and one that listens on this channel. */
	boolean canSend(ModNetwork.Channel<?> channel);

	void send(CustomPacketPayload payload);

	static ClientPlatform get() {
		if (Installed.platform == null) throw new IllegalStateException("No client platform has been installed: the loader's client entry point has not run");
		return Installed.platform;
	}

	static void install(ClientPlatform platform) {
		Installed.platform = platform;
	}

	final class Installed {
		private static ClientPlatform platform;

		private Installed() {
		}
	}
}
