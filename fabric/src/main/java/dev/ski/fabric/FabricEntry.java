package dev.ski.fabric;

import dev.ski.network.AttitudePayload;
import dev.ski.network.MapAskPayload;
import dev.ski.network.MapPartPayload;
import dev.ski.network.MapPayload;
import dev.ski.network.MapStreamAskPayload;
import dev.ski.network.PlanTerrainAskPayload;
import dev.ski.network.PlanTerrainPayload;
import dev.ski.network.ProfileAskPayload;
import dev.ski.network.ProfileWayPayload;
import dev.ski.network.StowPayload;
import dev.ski.network.WayAskPayload;
import dev.ski.network.WayPayload;
import dev.ski.probe.RideProbe;
import dev.ski.registry.ModItems;
import dev.ski.rider.GearItem;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;

public class FabricEntry implements ModInitializer {
	@Override
	public void onInitialize() {
		dev.ski.workshop.Workshop.blocks();
		dev.ski.workshop.Workshop.entities();
		dev.ski.workshop.Workshop.menus(new net.minecraft.world.inventory.MenuType<>(dev.ski.workshop.WorkshopMenu::new, net.minecraft.world.flag.FeatureFlags.VANILLA_SET));
		ModItems.register();
		dev.ski.workshop.Workshop.items();
		ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(entries -> {
			entries.accept(ModItems.SKIS);
			entries.accept(ModItems.SNOWBOARD);
			entries.accept(dev.ski.workshop.Workshop.BENCH_ITEM);
			entries.accept(dev.ski.workshop.Workshop.RACK_ITEM);
			entries.accept(dev.ski.workshop.Workshop.SPRAY);
			entries.accept(dev.ski.workshop.Workshop.BRUSH);
			entries.accept(dev.ski.workshop.Workshop.PIGMENT);
		});
		PayloadTypeRegistry.playC2S().register(dev.ski.network.WorkshopPayload.TYPE, dev.ski.network.WorkshopPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(dev.ski.network.WorkshopResultPayload.TYPE, dev.ski.network.WorkshopResultPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(dev.ski.network.WorkshopPayload.TYPE, (payload, context) -> {
			if (context.player().containerMenu instanceof dev.ski.workshop.WorkshopMenu menu)
				menu.receive(context.player(), payload, result -> ServerPlayNetworking.send(context.player(), result));
		});
		PayloadTypeRegistry.playC2S().register(dev.ski.network.ToolPayload.TYPE, dev.ski.network.ToolPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(dev.ski.network.ToolPayload.TYPE, (payload, context) -> payload.apply(context.player()));
		PayloadTypeRegistry.playC2S().register(StowPayload.TYPE, StowPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(StowPayload.TYPE, (payload, context) -> GearItem.toggle(context.player()));
		PayloadTypeRegistry.playC2S().register(AttitudePayload.TYPE, AttitudePayload.CODEC);
		PayloadTypeRegistry.playS2C().register(AttitudePayload.TYPE, AttitudePayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(AttitudePayload.TYPE, (payload, context) -> {
			AttitudePayload told = payload.from(context.player());
			ServerPlayNetworking.send(context.player(), told);
			for (ServerPlayer other : PlayerLookup.tracking(context.player())) {
				if (other != context.player()) {
					ServerPlayNetworking.send(other, told);
				}
			}
		});
		PayloadTypeRegistry.playC2S().register(WayAskPayload.TYPE, WayAskPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(ProfileAskPayload.TYPE, ProfileAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(ProfileWayPayload.TYPE, ProfileWayPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(ProfileAskPayload.TYPE, (payload, context) -> {
			if (ServerPlayNetworking.canSend(context.player(), ProfileWayPayload.TYPE))
				payload.answer(context.player(), way -> ServerPlayNetworking.send(context.player(), way));
		});
		PayloadTypeRegistry.playS2C().register(WayPayload.TYPE, WayPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(PlanTerrainAskPayload.TYPE, PlanTerrainAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(PlanTerrainPayload.TYPE, PlanTerrainPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(PlanTerrainAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), map -> ServerPlayNetworking.send(context.player(), map)));
		ServerPlayNetworking.registerGlobalReceiver(WayAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), way -> ServerPlayNetworking.send(context.player(), way)));
		PayloadTypeRegistry.playC2S().register(MapAskPayload.TYPE, MapAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(MapPayload.TYPE, MapPayload.CODEC);
		PayloadTypeRegistry.playC2S().register(MapStreamAskPayload.TYPE, MapStreamAskPayload.CODEC);
		PayloadTypeRegistry.playS2C().register(MapPartPayload.TYPE, MapPartPayload.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(MapStreamAskPayload.TYPE, (payload, context) -> {
			if (ServerPlayNetworking.canSend(context.player(), MapPartPayload.TYPE))
				payload.answer(context.player(), patch -> ServerPlayNetworking.send(context.player(), patch));
		});
		ServerPlayNetworking.registerGlobalReceiver(MapAskPayload.TYPE, (payload, context) -> payload.answer(context.player(), map -> ServerPlayNetworking.send(context.player(), map)));
		ServerLifecycleEvents.SERVER_STARTED.register(RideProbe::onServerStarted);
		ServerLifecycleEvents.SERVER_STARTED.register(dev.ski.probe.WorkshopProbe::start);
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(dev.ski.probe.WorkshopProbe::tick);
	}
}
