package dev.ski.neoforge;

import java.nio.file.Path;

import dev.ski.platform.Platform;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;

final class NeoForgePlatform implements Platform {
	@Override
	public boolean isModLoaded(String id) {
		return ModList.get().isLoaded(id);
	}

	@Override
	public Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	@Override
	public boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) {
		return player.connection.hasChannel(type);
	}

	@Override
	public void send(ServerPlayer player, CustomPacketPayload payload) {
		PacketDistributor.sendToPlayer(player, payload);
	}

	@Override
	public void sendToTrackingAndSelf(ServerPlayer player, CustomPacketPayload payload) {
		PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, payload);
	}
}
