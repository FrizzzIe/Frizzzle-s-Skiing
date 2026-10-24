package dev.ski.neoforge;

import dev.ski.Ski;
import dev.ski.client.RiderClient;
import dev.ski.client.config.ClientConfig;
import dev.ski.client.config.ConfigScreen;
import dev.ski.client.guide.RouteGuide;
import dev.ski.client.map.MapHud;
import dev.ski.client.render.GearModel;
import dev.ski.client.terrain.LodTerrain;
import dev.ski.network.MapStreamAskPayload;
import dev.ski.network.PlanTerrainAskPayload;
import dev.ski.network.ProfileAskPayload;
import dev.ski.network.StowPayload;
import dev.ski.probe.RideProbe;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.data.event.GatherDataEvent;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@Mod(value = Ski.MOD_ID, dist = Dist.CLIENT)
public class NeoForgeClientEntry {
	public NeoForgeClientEntry(IEventBus modBus, ModContainer container) {
		RiderClient.init();
		dev.ski.client.workshop.WorkshopClient.init();
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientTickEvent.Post event) -> dev.ski.client.workshop.WorkshopPreview.tick(Minecraft.getInstance()));
		dev.ski.client.workshop.WorkshopClient.send = PacketDistributor::sendToServer;
		dev.ski.client.workshop.WorkshopClient.tool = PacketDistributor::sendToServer;
		NeoForgeEntry.workshop = dev.ski.client.workshop.WorkshopClient::result;
		modBus.addListener((net.neoforged.neoforge.client.event.RegisterMenuScreensEvent event) -> event.register(dev.ski.workshop.Workshop.MENU, dev.ski.client.workshop.WorkshopScreen::new));
		modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(dev.ski.workshop.Workshop.ENTITY, dev.ski.client.workshop.WorkshopRenderer::new));
		modBus.addListener((net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) -> event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> dev.ski.client.render.BoardTextures.clear()));
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> dev.ski.client.render.BoardTextures.clear());
		LodTerrain.init(ModList.get()::isLoaded);
		ClientConfig.load(FMLPaths.CONFIGDIR.get());
		container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new ConfigScreen(parent));
		RouteGuide.ask = payload -> {
			PacketDistributor.sendToServer(payload);
			return true;
		};
		NeoForgeEntry.way = RouteGuide::planned;
		NeoForgeEntry.profileWay = RouteGuide::planned;
		RouteGuide.askProfile = payload -> {
			var connection = Minecraft.getInstance().getConnection();
			if (connection == null || !connection.hasChannel(ProfileAskPayload.TYPE)) return false;
			PacketDistributor.sendToServer(payload);
			return true;
		};
		NeoForgeEntry.terrain = RouteGuide::terrain;
		RouteGuide.askTerrain = payload -> {
			var connection = Minecraft.getInstance().getConnection();
			if (connection == null || !connection.hasChannel(PlanTerrainAskPayload.TYPE)) return false;
			PacketDistributor.sendToServer(payload);
			return true;
		};
		MapHud.ask = payload -> {
			PacketDistributor.sendToServer(payload);
			return true;
		};
		NeoForgeEntry.map = MapHud::had;
		MapHud.streamAsk = payload -> {
			var connection = Minecraft.getInstance().getConnection();
			if (connection == null || !connection.hasChannel(MapStreamAskPayload.TYPE)) return false;
			PacketDistributor.sendToServer(payload);
			return true;
		};
		NeoForgeEntry.part = MapHud::part;
		RiderClient.stow = () -> PacketDistributor.sendToServer(StowPayload.INSTANCE);
		RiderClient.tell = PacketDistributor::sendToServer;
		modBus.addListener(NeoForgeClientEntry::registerKeys);
		NeoForge.EVENT_BUS.addListener(NeoForgeClientEntry::renderSkis);
		NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> MapHud.hud(event.getGuiGraphics(), event.getPartialTick().getGameTimeDeltaPartialTick(false)));
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> MapHud.disconnect());
		NeoForge.EVENT_BUS.addListener((GameShuttingDownEvent event) -> MapHud.saveBeforeExit());
		// A data run has the classes of the client and no window: the place to try the mixins for it.
		modBus.addListener((GatherDataEvent event) -> RideProbe.audit());
	}

	private static void registerKeys(RegisterKeyMappingsEvent event) {
		event.register(RiderClient.STOW);
		event.register(RiderClient.LEAN_FORWARD);
		event.register(RiderClient.LEAN_BACK);
		event.register(RiderClient.LEAN_LEFT);
		event.register(RiderClient.LEAN_RIGHT);
		event.register(RiderClient.GRAB);
		event.register(RouteGuide.ROUTE);
		event.register(MapHud.MAP);
	}

	private static void renderSkis(RenderLevelStageEvent event) {
		if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
			float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
			GearModel.renderFirstPerson(event.getCamera(), partialTick);
			RouteGuide.render(event.getCamera(), partialTick);
		}
	}
}
