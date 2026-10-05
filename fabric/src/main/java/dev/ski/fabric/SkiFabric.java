package dev.ski.fabric;

import dev.ski.SkiItems;
import dev.ski.SkiProbe;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.minecraft.world.item.CreativeModeTabs;

public class SkiFabric implements ModInitializer {
	@Override
	public void onInitialize() {
		SkiItems.register();
		ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> entries.accept(SkiItems.SKIS));
		ServerLifecycleEvents.SERVER_STARTED.register(SkiProbe::onServerStarted);
	}
}
