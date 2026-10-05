package dev.ski.fabric;

import dev.ski.SkiItems;
import dev.ski.SkiProbe;
import dev.ski.SkiStowPayload;
import dev.ski.SkisItem;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.world.item.CreativeModeTabs;

public class SkiFabric implements ModInitializer {
	@Override
	public void onInitialize() {
		SkiItems.register();
		ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> entries.accept(SkiItems.SKIS));
		PayloadTypeRegistry.playC2S().register(SkiStowPayload.TYPE, SkiStowPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(SkiStowPayload.TYPE, (payload, context) -> SkisItem.toggle(context.player()));
		ServerLifecycleEvents.SERVER_STARTED.register(SkiProbe::onServerStarted);
	}
}
