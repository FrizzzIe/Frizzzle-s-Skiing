package dev.ski.neoforge;

import dev.ski.CommonSetup;
import dev.ski.Ski;
import dev.ski.network.ModNetwork;
import dev.ski.platform.Platform;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.DirectionalPayloadHandler;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.RegisterEvent;

@Mod(Ski.MOD_ID)
public class NeoForgeEntry {
	public NeoForgeEntry(IEventBus modBus) {
		Platform.install(new NeoForgePlatform());
		modBus.addListener((RegisterEvent event) -> CommonSetup.register(event.getRegistryKey()));
		modBus.addListener(NeoForgeEntry::fillTabs);
		modBus.addListener(NeoForgeEntry::registerPayloads);
		NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> CommonSetup.serverStarted(event.getServer()));
		NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> CommonSetup.serverTick(event.getServer()));
	}

	private static void registerPayloads(RegisterPayloadHandlersEvent event) {
		PayloadRegistrar required = event.registrar(ModNetwork.VERSION);
		PayloadRegistrar optional = event.registrar(ModNetwork.OPTIONAL_VERSION).optional();
		for (ModNetwork.Channel<?> channel : ModNetwork.all()) register(channel.optional ? optional : required, channel);
	}

	private static <T extends CustomPacketPayload> void register(PayloadRegistrar registrar, ModNetwork.Channel<T> channel) {
		IPayloadHandler<T> toServer = (payload, context) -> {
			if (context.player() instanceof ServerPlayer player) channel.handleOnServer(payload, player);
		};
		IPayloadHandler<T> toClient = (payload, context) -> channel.handleOnClient(payload);
		if (channel.toServer() && channel.toClient()) {
			registrar.playBidirectional(channel.type, channel.codec, new DirectionalPayloadHandler<>(toClient, toServer));
		} else if (channel.toServer()) {
			registrar.playToServer(channel.type, channel.codec, toServer);
		} else {
			registrar.playToClient(channel.type, channel.codec, toClient);
		}
	}

	private static void fillTabs(BuildCreativeModeTabContentsEvent event) {
		if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) CommonSetup.tools().forEach(event::accept);
	}
}
