package dev.ski.neoforge;

import dev.ski.Ski;
import dev.ski.SkiProfileAskPayload;
import dev.ski.SkiProbe;
import dev.ski.SkiStowPayload;
import dev.ski.SkiPlanTerrainAskPayload;
import dev.ski.SkiMapStreamAskPayload;
import dev.ski.client.SkiLodTerrain;
import dev.ski.client.SkiClient;
import dev.ski.client.SkiConfig;
import dev.ski.client.SkiConfigScreen;
import dev.ski.client.SkiGuide;
import dev.ski.client.SkiMap;
import dev.ski.client.SkiModel;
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
public class SkiNeoForgeClient {
	public SkiNeoForgeClient(IEventBus modBus, ModContainer container) {
		SkiClient.init();
		dev.ski.client.WorkshopClient.init();
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientTickEvent.Post event) -> dev.ski.client.WorkshopPreview.tick(Minecraft.getInstance()));
		dev.ski.client.WorkshopClient.send = PacketDistributor::sendToServer;
		dev.ski.client.WorkshopClient.tool = PacketDistributor::sendToServer;
		SkiNeoForge.workshop = dev.ski.client.WorkshopClient::result;
		modBus.addListener((net.neoforged.neoforge.client.event.RegisterMenuScreensEvent event) -> event.register(dev.ski.paint.Workshop.MENU, dev.ski.client.WorkshopScreen::new));
		modBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) -> event.registerBlockEntityRenderer(dev.ski.paint.Workshop.ENTITY, dev.ski.client.WorkshopRenderer::new));
		modBus.addListener((net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) -> event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> dev.ski.client.BoardTextures.clear()));
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> dev.ski.client.BoardTextures.clear());
		SkiLodTerrain.init(ModList.get()::isLoaded);
		SkiConfig.load(FMLPaths.CONFIGDIR.get());
		container.registerExtensionPoint(IConfigScreenFactory.class, (mod, parent) -> new SkiConfigScreen(parent));
		SkiGuide.ask = payload -> {
			PacketDistributor.sendToServer(payload);
			return true;
		};
		SkiNeoForge.way = SkiGuide::planned;
		SkiNeoForge.profileWay = SkiGuide::planned;
		SkiGuide.askProfile = payload -> {
			var connection = Minecraft.getInstance().getConnection();
			if (connection == null || !connection.hasChannel(SkiProfileAskPayload.TYPE)) return false;
			PacketDistributor.sendToServer(payload);
			return true;
		};
		SkiNeoForge.terrain = SkiGuide::terrain;
		SkiGuide.askTerrain = payload -> {
			var connection = Minecraft.getInstance().getConnection();
			if (connection == null || !connection.hasChannel(SkiPlanTerrainAskPayload.TYPE)) return false;
			PacketDistributor.sendToServer(payload);
			return true;
		};
		SkiMap.ask = payload -> {
			PacketDistributor.sendToServer(payload);
			return true;
		};
		SkiNeoForge.map = SkiMap::had;
		SkiMap.streamAsk = payload -> {
			var connection = Minecraft.getInstance().getConnection();
			if (connection == null || !connection.hasChannel(SkiMapStreamAskPayload.TYPE)) return false;
			PacketDistributor.sendToServer(payload);
			return true;
		};
		SkiNeoForge.part = SkiMap::part;
		SkiClient.stow = () -> PacketDistributor.sendToServer(SkiStowPayload.INSTANCE);
		SkiClient.tell = PacketDistributor::sendToServer;
		modBus.addListener(SkiNeoForgeClient::registerKeys);
		NeoForge.EVENT_BUS.addListener(SkiNeoForgeClient::renderSkis);
		NeoForge.EVENT_BUS.addListener((RenderGuiEvent.Post event) -> SkiMap.hud(event.getGuiGraphics(), event.getPartialTick().getGameTimeDeltaPartialTick(false)));
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> SkiMap.disconnect());
		NeoForge.EVENT_BUS.addListener((GameShuttingDownEvent event) -> SkiMap.saveBeforeExit());
		// A data run has the classes of the client and no window: the place to try the mixins for it.
		modBus.addListener((GatherDataEvent event) -> SkiProbe.audit());
	}

	private static void registerKeys(RegisterKeyMappingsEvent event) {
		event.register(SkiClient.STOW);
		event.register(SkiClient.LEAN_FORWARD);
		event.register(SkiClient.LEAN_BACK);
		event.register(SkiClient.LEAN_LEFT);
		event.register(SkiClient.LEAN_RIGHT);
		event.register(SkiClient.GRAB);
		event.register(SkiGuide.ROUTE);
		event.register(SkiMap.MAP);
	}

	private static void renderSkis(RenderLevelStageEvent event) {
		if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
			float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
			SkiModel.renderFirstPerson(event.getCamera(), partialTick);
			SkiGuide.render(event.getCamera(), partialTick);
		}
	}
}
