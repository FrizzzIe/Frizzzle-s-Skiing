package dev.ski.fabric;

import dev.ski.SkiAskPayload;
import dev.ski.SkiFlipPayload;
import dev.ski.SkiItems;
import dev.ski.SkiMapAskPayload;
import dev.ski.SkiMapPayload;
import dev.ski.SkiProbe;
import dev.ski.SkiStowPayload;
import dev.ski.SkiWayPayload;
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
		PayloadTypeRegistry.playC2S().register(SkiAskPayload.TYPE, SkiAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiWayPayload.TYPE, SkiWayPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), way -> ServerPlayNetworking.send(context.player(), way)));
		PayloadTypeRegistry.playC2S().register(SkiMapAskPayload.TYPE, SkiMapAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiMapPayload.TYPE, SkiMapPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiMapAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), map -> ServerPlayNetworking.send(context.player(), map)));
		ServerLifecycleEvents.SERVER_STARTED.register(SkiProbe::onServerStarted);
	}
}
