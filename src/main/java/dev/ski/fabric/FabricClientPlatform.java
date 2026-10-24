package dev.ski.fabric;

import dev.ski.network.ModNetwork;
import dev.ski.platform.ClientPlatform;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

final class FabricClientPlatform implements ClientPlatform {
	@Override
	public boolean canSend(ModNetwork.Channel<?> channel) {
		return Minecraft.getInstance().getConnection() != null && ClientPlayNetworking.canSend(channel.type);
	}

	@Override
	public void send(CustomPacketPayload payload) {
		ClientPlayNetworking.send(payload);
	}
}
