package dev.ski.platform;

import java.nio.file.Path;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** What the common code asks of the loader it runs on, on either side. Each loader installs its own as it starts. */
public interface Platform {
	boolean isModLoaded(String id);

	Path configDir();

	/** Whether the client of this player listens on the channel of this type. */
	boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type);

	void send(ServerPlayer player, CustomPacketPayload payload);

	/** Sends to the player and to every player who sees them. */
	void sendToTrackingAndSelf(ServerPlayer player, CustomPacketPayload payload);

	static Platform get() {
		if (Installed.platform == null) throw new IllegalStateException("No platform has been installed: the loader's entry point has not run");
		return Installed.platform;
	}

	static void install(Platform platform) {
		Installed.platform = platform;
	}

	final class Installed {
		private static Platform platform;

		private Installed() {
		}
	}
}
