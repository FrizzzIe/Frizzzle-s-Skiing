package dev.ski.fabric;

import dev.ski.SkiAskPayload;
import dev.ski.SkiProfileAskPayload;
import dev.ski.SkiProfileWayPayload;
import dev.ski.SkiAttitudePayload;
import dev.ski.SkiItems;
import dev.ski.SkiMapAskPayload;
import dev.ski.SkiMapPayload;
import dev.ski.SkiMapPartPayload;
import dev.ski.SkiMapStreamAskPayload;
import dev.ski.SkiPlanTerrainAskPayload;
import dev.ski.SkiPlanTerrainPayload;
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
		ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> {
			entries.accept(SkiItems.SKIS);
			entries.accept(SkiItems.SNOWBOARD);
		});
		PayloadTypeRegistry.playC2S().register(SkiStowPayload.TYPE, SkiStowPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiStowPayload.TYPE, (payload, context) -> SkisItem.toggle(context.player()));
		PayloadTypeRegistry.playC2S().register(SkiAttitudePayload.TYPE, SkiAttitudePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiAttitudePayload.TYPE, SkiAttitudePayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiAttitudePayload.TYPE, (payload, context) -> {
			SkiAttitudePayload told = payload.from(context.player());
			ServerPlayNetworking.send(context.player(), told);
			for (ServerPlayer other : PlayerLookup.tracking(context.player())) {
				if (other != context.player()) {
					ServerPlayNetworking.send(other, told);
				}
			}
		});
		PayloadTypeRegistry.playC2S().register(SkiAskPayload.TYPE, SkiAskPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(SkiProfileAskPayload.TYPE, SkiProfileAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiProfileWayPayload.TYPE, SkiProfileWayPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiProfileAskPayload.TYPE, (payload, context) -> {
			if (ServerPlayNetworking.canSend(context.player(), SkiProfileWayPayload.TYPE))
				payload.answer(context.player(), way -> ServerPlayNetworking.send(context.player(), way));
		});
		PayloadTypeRegistry.playS2C().register(SkiWayPayload.TYPE, SkiWayPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(SkiPlanTerrainAskPayload.TYPE, SkiPlanTerrainAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiPlanTerrainPayload.TYPE, SkiPlanTerrainPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiPlanTerrainAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), map -> ServerPlayNetworking.send(context.player(), map)));
		ServerPlayNetworking.registerGlobalReceiver(SkiAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), way -> ServerPlayNetworking.send(context.player(), way)));
		PayloadTypeRegistry.playC2S().register(SkiMapAskPayload.TYPE, SkiMapAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiMapPayload.TYPE, SkiMapPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(SkiMapStreamAskPayload.TYPE, SkiMapStreamAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(SkiMapPartPayload.TYPE, SkiMapPartPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiMapStreamAskPayload.TYPE, (payload, context) -> {
			if (ServerPlayNetworking.canSend(context.player(), SkiMapPartPayload.TYPE))
				payload.answer(context.player(), patch -> ServerPlayNetworking.send(context.player(), patch));
		});
		ServerPlayNetworking.registerGlobalReceiver(SkiMapAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), map -> ServerPlayNetworking.send(context.player(), map)));
		ServerLifecycleEvents.SERVER_STARTED.register(SkiProbe::onServerStarted);
	}
}
