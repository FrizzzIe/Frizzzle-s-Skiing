package dev.ski.neoforge;

import java.util.function.Consumer;

import dev.ski.Ski;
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
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.DirectionalPayloadHandler;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.RegisterEvent;

@Mod(Ski.MOD_ID)
public class NeoForgeEntry {
	/** What is done with a way that the server has planned: nothing, where there is no client. */
	static Consumer<WayPayload> way = payload -> {
	};
	/** And with a map that it has made. */
	static Consumer<MapPayload> map = payload -> {
	};
	static Consumer<PlanTerrainPayload> terrain = payload -> {};
	static Consumer<ProfileWayPayload> profileWay = payload -> {};
	static Consumer<MapPartPayload> part = payload -> {};
	static Consumer<dev.ski.network.WorkshopResultPayload> workshop = payload -> {};

	public NeoForgeEntry(IEventBus modBus) {
		modBus.addListener(NeoForgeEntry::register);
		modBus.addListener(NeoForgeEntry::fillTabs);
		modBus.addListener(NeoForgeEntry::registerPayloads);
		NeoForge.EVENT_BUS.addListener(NeoForgeEntry::serverStarted);
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post event) -> dev.ski.probe.WorkshopProbe.tick(event.getServer()));
	}

	private static void register(RegisterEvent event) {
		if (event.getRegistryKey().equals(Registries.BLOCK)) dev.ski.workshop.Workshop.blocks();
		if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) dev.ski.workshop.Workshop.entities();
		if (event.getRegistryKey().equals(Registries.MENU)) dev.ski.workshop.Workshop.menus(new net.minecraft.world.inventory.MenuType<>(dev.ski.workshop.WorkshopMenu::new, net.minecraft.world.flag.FeatureFlags.VANILLA_SET));
		if (event.getRegistryKey().equals(Registries.ITEM)) {
			ModItems.register();
			dev.ski.workshop.Workshop.items();
		}
	}

	private static void registerPayloads(RegisterPayloadHandlersEvent event) {
		PayloadRegistrar registrar = event.registrar("3");
		registrar.playToServer(dev.ski.network.WorkshopPayload.TYPE, dev.ski.network.WorkshopPayload.CODEC, (payload, context) -> {
			if (context.player().containerMenu instanceof dev.ski.workshop.WorkshopMenu menu)
				menu.receive(context.player(), payload, result -> PacketDistributor.sendToPlayer((ServerPlayer) context.player(), result));
		});
		registrar.playToClient(dev.ski.network.WorkshopResultPayload.TYPE, dev.ski.network.WorkshopResultPayload.CODEC, (payload, context) -> workshop.accept(payload));
		registrar.playToServer(dev.ski.network.ToolPayload.TYPE, dev.ski.network.ToolPayload.CODEC, (payload, context) -> payload.apply(context.player()));
		registrar.playToServer(StowPayload.TYPE, StowPayload.CODEC, (payload, context) -> GearItem.toggle(context.player()));
		registrar.playBidirectional(AttitudePayload.TYPE, AttitudePayload.CODEC, new DirectionalPayloadHandler<>(
				(payload, context) -> payload.seen(context.player().level()),
				(payload, context) -> PacketDistributor.sendToPlayersTrackingEntityAndSelf(context.player(), payload.from(context.player()))));
		registrar.playToServer(WayAskPayload.TYPE, WayAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) {
				payload.answer(player, way -> PacketDistributor.sendToPlayer(player, way));
			}
		});
		// The client has its own word to say about what it is sent of this: see NeoForgeClientEntry.
		registrar.playToClient(WayPayload.TYPE, WayPayload.CODEC, (payload, context) -> way.accept(payload));
		registrar.playToServer(MapAskPayload.TYPE, MapAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) {
				payload.answer(player, map -> PacketDistributor.sendToPlayer(player, map));
			}
		});
		registrar.playToClient(MapPayload.TYPE, MapPayload.CODEC, (payload, context) -> map.accept(payload));
		PayloadRegistrar optional = event.registrar("1").optional();
		optional.playToServer(ProfileAskPayload.TYPE, ProfileAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player && player.connection.hasChannel(ProfileWayPayload.TYPE))
				payload.answer(player, value -> PacketDistributor.sendToPlayer(player, value));
		});
		optional.playToClient(ProfileWayPayload.TYPE, ProfileWayPayload.CODEC, (payload, context) -> profileWay.accept(payload));
		optional.playToServer(MapStreamAskPayload.TYPE, MapStreamAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player && player.connection.hasChannel(MapPartPayload.TYPE))
				payload.answer(player, value -> PacketDistributor.sendToPlayer(player, value));
		});
		optional.playToClient(MapPartPayload.TYPE, MapPartPayload.CODEC, (payload, context) -> part.accept(payload));
		optional.playToServer(PlanTerrainAskPayload.TYPE, PlanTerrainAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) payload.answer(player, value -> PacketDistributor.sendToPlayer(player, value));
		});
		optional.playToClient(PlanTerrainPayload.TYPE, PlanTerrainPayload.CODEC, (payload, context) -> terrain.accept(payload));
	}

	private static void serverStarted(ServerStartedEvent event) {
		RideProbe.onServerStarted(event.getServer());
		dev.ski.probe.WorkshopProbe.start(event.getServer());
	}

	private static void fillTabs(BuildCreativeModeTabContentsEvent event) {
		if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
			event.accept(ModItems.SKIS);
			event.accept(ModItems.SNOWBOARD);
			event.accept(dev.ski.workshop.Workshop.BENCH_ITEM);
			event.accept(dev.ski.workshop.Workshop.RACK_ITEM);
			event.accept(dev.ski.workshop.Workshop.SPRAY);
			event.accept(dev.ski.workshop.Workshop.BRUSH);
			event.accept(dev.ski.workshop.Workshop.PIGMENT);
		}
	}
}
