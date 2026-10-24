package dev.ski.neoforge;

import dev.ski.network.ModNetwork;
import dev.ski.platform.ClientPlatform;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;

final class NeoForgeClientPlatform implements ClientPlatform {
	@Override
	public boolean canSend(ModNetwork.Channel<?> channel) {
		var connection = Minecraft.getInstance().getConnection();
		// A server without one of the required channels is not joined at all.
		return connection != null && (!channel.optional || connection.hasChannel(channel.type));
	}

	@Override
	public void send(CustomPacketPayload payload) {
		PacketDistributor.sendToServer(payload);
	}
}
