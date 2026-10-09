package dev.ski.neoforge;

import java.util.function.Consumer;

import dev.ski.Ski;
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
public class SkiNeoForge {
	/** What is done with a way that the server has planned: nothing, where there is no client. */
	static Consumer<SkiWayPayload> way = payload -> {
	};
	/** And with a map that it has made. */
	static Consumer<SkiMapPayload> map = payload -> {
	};
	static Consumer<SkiPlanTerrainPayload> terrain = payload -> {};
	static Consumer<SkiProfileWayPayload> profileWay = payload -> {};
	static Consumer<SkiMapPartPayload> part = payload -> {};

	public SkiNeoForge(IEventBus modBus) {
		modBus.addListener(SkiNeoForge::register);
		modBus.addListener(SkiNeoForge::fillTabs);
		modBus.addListener(SkiNeoForge::registerPayloads);
		NeoForge.EVENT_BUS.addListener(SkiNeoForge::serverStarted);
	}

	private static void register(RegisterEvent event) {
		if (event.getRegistryKey().equals(Registries.ITEM)) {
			SkiItems.register();
		}
	}

	private static void registerPayloads(RegisterPayloadHandlersEvent event) {
		PayloadRegistrar registrar = event.registrar("3");
		registrar.playToServer(SkiStowPayload.TYPE, SkiStowPayload.CODEC, (payload, context) -> SkisItem.toggle(context.player()));
		registrar.playBidirectional(SkiAttitudePayload.TYPE, SkiAttitudePayload.CODEC, new DirectionalPayloadHandler<>(
				(payload, context) -> payload.seen(context.player().level()),
				(payload, context) -> PacketDistributor.sendToPlayersTrackingEntityAndSelf(context.player(), payload.from(context.player()))));
		registrar.playToServer(SkiAskPayload.TYPE, SkiAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) {
				payload.answer(player, way -> PacketDistributor.sendToPlayer(player, way));
			}
		});
		// The client has its own word to say about what it is sent of this: see SkiNeoForgeClient.
		registrar.playToClient(SkiWayPayload.TYPE, SkiWayPayload.CODEC, (payload, context) -> way.accept(payload));
		registrar.playToServer(SkiMapAskPayload.TYPE, SkiMapAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) {
				payload.answer(player, map -> PacketDistributor.sendToPlayer(player, map));
			}
		});
		registrar.playToClient(SkiMapPayload.TYPE, SkiMapPayload.CODEC, (payload, context) -> map.accept(payload));
		PayloadRegistrar optional = event.registrar("1").optional();
		optional.playToServer(SkiProfileAskPayload.TYPE, SkiProfileAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player && player.connection.hasChannel(SkiProfileWayPayload.TYPE))
				payload.answer(player, value -> PacketDistributor.sendToPlayer(player, value));
		});
		optional.playToClient(SkiProfileWayPayload.TYPE, SkiProfileWayPayload.CODEC, (payload, context) -> profileWay.accept(payload));
		optional.playToServer(SkiMapStreamAskPayload.TYPE, SkiMapStreamAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player && player.connection.hasChannel(SkiMapPartPayload.TYPE))
				payload.answer(player, value -> PacketDistributor.sendToPlayer(player, value));
		});
		optional.playToClient(SkiMapPartPayload.TYPE, SkiMapPartPayload.CODEC, (payload, context) -> part.accept(payload));
		optional.playToServer(SkiPlanTerrainAskPayload.TYPE, SkiPlanTerrainAskPayload.CODEC, (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) payload.answer(player, value -> PacketDistributor.sendToPlayer(player, value));
		});
		optional.playToClient(SkiPlanTerrainPayload.TYPE, SkiPlanTerrainPayload.CODEC, (payload, context) -> terrain.accept(payload));
	}

	private static void serverStarted(ServerStartedEvent event) {
		SkiProbe.onServerStarted(event.getServer());
	}

	private static void fillTabs(BuildCreativeModeTabContentsEvent event) {
		if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
			event.accept(SkiItems.SKIS);
			event.accept(SkiItems.SNOWBOARD);
		}
	}
}
