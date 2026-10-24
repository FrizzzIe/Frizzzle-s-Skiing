package dev.ski.fabric;

import dev.ski.CommonSetup;
import dev.ski.network.ModNetwork;
import dev.ski.platform.Platform;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.CreativeModeTabs;

public class FabricEntry implements ModInitializer {
	@Override
	public void onInitialize() {
		Platform.install(new FabricPlatform());
		CommonSetup.REGISTRIES.forEach(CommonSetup::register);
		ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> CommonSetup.tools().forEach(entries::accept));
		ModNetwork.all().forEach(FabricEntry::register);
		ServerLifecycleEvents.SERVER_STARTED.register(CommonSetup::serverStarted);
		ServerTickEvents.END_SERVER_TICK.register(CommonSetup::serverTick);
	}

	private static <T extends CustomPacketPayload> void register(ModNetwork.Channel<T> channel) {
		if (channel.toServer()) {
			PayloadTypeRegistry.playC2S().register(channel.type, channel.codec);
			ServerPlayNetworking.registerGlobalReceiver(channel.type, (payload, context) -> channel.handleOnServer(payload, context.player()));
		}
		if (channel.toClient()) PayloadTypeRegistry.playS2C().register(channel.type, channel.codec);
	}
}
