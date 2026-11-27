package dev.ski.client;

import dev.ski.client.guide.RouteGuide;
import dev.ski.client.map.MapHud;
import dev.ski.client.map.RouteSuggestions;
import dev.ski.client.workshop.WorkshopClient;
import dev.ski.network.ModNetwork;
import dev.ski.platform.ClientPlatform;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** What the client sends to the server, and what it does with what it is sent. */
public final class ClientNetwork {
	private ClientNetwork() {
	}

	static void init() {
		ModNetwork.WORKSHOP_RESULT.receive(WorkshopClient::result);
		ModNetwork.ATTITUDE.receive(payload -> {
			if (Minecraft.getInstance().level != null) payload.seen(Minecraft.getInstance().level);
		});
		ModNetwork.WAY.receive(RouteGuide::planned);
		ModNetwork.PROFILE_WAY.receive(RouteGuide::planned);
		ModNetwork.PLAN_TERRAIN.receive(payload -> {
			RouteGuide.terrain(payload);
			RouteSuggestions.terrain(payload);
		});
		ModNetwork.MAP.receive(MapHud::had);
		ModNetwork.MAP_PART.receive(MapHud::part);
	}

	/** Sends to the server, and says whether there was one that listens on the channel to send it to. */
	public static boolean send(CustomPacketPayload payload) {
		ClientPlatform platform = ClientPlatform.get();
		if (!platform.canSend(ModNetwork.channel(payload.type()))) return false;
		platform.send(payload);
		return true;
	}
}
