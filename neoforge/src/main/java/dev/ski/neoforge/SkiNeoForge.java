package dev.ski.neoforge;

import dev.ski.Ski;
import dev.ski.SkiFlipPayload;
import dev.ski.SkiItems;
import dev.ski.SkiProbe;
import dev.ski.SkiStowPayload;
import dev.ski.SkisItem;
import net.minecraft.core.registries.Registries;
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
		PayloadRegistrar registrar = event.registrar("1");
		registrar.playToServer(SkiStowPayload.TYPE, SkiStowPayload.CODEC, (payload, context) -> SkisItem.toggle(context.player()));
		registrar.playBidirectional(SkiFlipPayload.TYPE, SkiFlipPayload.CODEC, new DirectionalPayloadHandler<>(
				(payload, context) -> payload.seen(context.player().level()),
				(payload, context) -> PacketDistributor.sendToPlayersTrackingEntityAndSelf(context.player(), payload.from(context.player()))));
	}

	private static void serverStarted(ServerStartedEvent event) {
		SkiProbe.onServerStarted(event.getServer());
	}

	private static void fillTabs(BuildCreativeModeTabContentsEvent event) {
		if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
			event.accept(SkiItems.SKIS);
		}
	}
}
