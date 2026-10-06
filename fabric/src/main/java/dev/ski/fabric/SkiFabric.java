package dev.ski.fabric;

import dev.ski.SkiFlipPayload;
import dev.ski.SkiItems;
import dev.ski.SkiProbe;
import dev.ski.SkiStowPayload;
import dev.ski.SkisItem;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;

public class SkiFabric implements ModInitializer {
	@Override
	public void onInitialize() {
		SkiItems.register();
		ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> entries.accept(SkiItems.SKIS));
		PayloadTypeRegistry.playC2S().register(SkiStowPayload.TYPE, SkiStowPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiStowPayload.TYPE, (payload, context) -> SkisItem.toggle(context.player()));
		PayloadTypeRegistry.playC2S().register(SkiFlipPayload.TYPE, SkiFlipPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiFlipPayload.TYPE, SkiFlipPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiFlipPayload.TYPE, (payload, context) -> {
			SkiFlipPayload told = payload.from(context.player());
			ServerPlayNetworking.send(context.player(), told);
			for (ServerPlayer other : PlayerLookup.tracking(context.player())) {
				if (other != context.player()) {
					ServerPlayNetworking.send(other, told);
				}
			}
		});
		ServerLifecycleEvents.SERVER_STARTED.register(SkiProbe::onServerStarted);
	}
}
